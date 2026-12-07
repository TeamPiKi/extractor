package com.depromeet.piki.extractor.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.depromeet.piki.extractor.common.exception.ExtractionErrorCode;
import com.depromeet.piki.extractor.image.domain.ProductImage;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 격리 명령은 root 로만 쓸 수 있어 여기서는 뺀다. 격리까지 포함한 실행은 배포 워크플로가 운영 이미지로 확인한다. */
@EnabledIf("com.depromeet.piki.extractor.support.VipsInstalled#orRunningInCi")
class ImageNormalizerTest {

    /** 보이는 방향으로 가로 200, 세로 400 이고 네 칸의 색이 모두 다른 사진. 돌아가거나 뒤집히면 칸이 바뀐다. */
    private static final int WIDTH = 200;
    private static final int HEIGHT = 400;

    private final VipsProperties properties = new VipsProperties(List.of(), Duration.ofSeconds(25));
    private final ImageNormalizer normalizer = new ImageNormalizer(new VipsCommand(properties), properties);

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8})
    @DisplayName("회전 정보가 무엇이든 똑바로 선 JPEG 로 바꾸고 메타데이터를 지운다")
    void turnsUpright(int orientation) throws IOException {
        ProductImage normalized = normalize(withExif(encode(storedFor(orientation), "jpg"), orientation), "image/jpeg");

        BufferedImage image = read(normalized);
        assertEquals(WIDTH, image.getWidth());
        assertEquals(HEIGHT, image.getHeight());
        assertColor(Color.RED, image.getRGB(50, 100));
        assertColor(Color.BLUE, image.getRGB(150, 100));
        assertColor(Color.GREEN, image.getRGB(50, 300));
        assertColor(Color.BLACK, image.getRGB(150, 300));
        assertFalse(new String(normalized.bytes(), StandardCharsets.ISO_8859_1).contains("Exif"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/image-sample-887x404.heic", "/image-sample-887x404.webp"})
    @DisplayName("자바가 풀지 못하는 HEIC·WebP 도 같은 크기의 JPEG 로 바꾼다")
    void convertsFormatsUnknownToJava(String resource) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            BufferedImage image = read(normalize(in.readAllBytes(), "image/heic"));

            assertEquals(887, image.getWidth());
            assertEquals(404, image.getHeight());
        }
    }

    @Test
    @DisplayName("아이폰의 넓은 색 범위(Display P3)로 저장된 색을 sRGB 로 바꾼다")
    void convertsDisplayP3ToSrgb() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/image-display-p3.heic")) {
            // 파일에 저장된 값은 (184, 72, 50) 이고, 화면에 보여야 하는 색은 (200, 60, 40) 이다
            assertColor(new Color(200, 60, 40), read(normalize(in.readAllBytes(), "image/heic")).getRGB(50, 50));
        }
    }

    @Test
    @DisplayName("PNG 의 투명한 부분은 흰색이 된다")
    void fillsTransparencyWithWhite() throws IOException {
        byte[] transparent = encode(new BufferedImage(100, 100, BufferedImage.TYPE_INT_ARGB), "png");

        assertColor(Color.WHITE, read(normalize(transparent, "image/png")).getRGB(50, 50));
    }

    @Test
    @DisplayName("길게 캡처한 화면은 글자를 읽을 수 있는 폭을 남기고 줄인다")
    void keepsLongCaptureReadable() throws IOException {
        BufferedImage capture = read(normalize(blackAndWhitePng(1170, 8000), "image/png"));

        assertEquals(783, capture.getWidth(), 2);
        assertEquals(5354, capture.getHeight(), 2);
    }

    @Test
    @DisplayName("픽셀 수가 상한을 넘는 사진은 풀지 않고 확정 실패로 거절한다")
    void rejectsTooManyPixels() throws IOException {
        ProductImage huge = ProductImage.of(blackAndWhitePng(8000, 8000), "image/png");

        ImageConversionException rejected = assertThrows(ImageConversionException.class, () -> normalizer.normalize(huge));
        assertEquals(ExtractionErrorCode.IMAGE_UNSUPPORTED, rejected.code());
        assertTrue(rejected.permanent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"not an image", "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"/>"})
    @DisplayName("사진이 아닌 입력은 확정 실패로 거절한다 - SVG 처럼 위험한 디코더를 타는 형식도 마찬가지다")
    void rejectsUnsupportedInput(String content) {
        ProductImage disguised = ProductImage.of(content.getBytes(StandardCharsets.UTF_8), "image/png");

        ImageConversionException rejected = assertThrows(ImageConversionException.class, () -> normalizer.normalize(disguised));
        assertEquals(ExtractionErrorCode.IMAGE_UNSUPPORTED, rejected.code());
        assertTrue(rejected.permanent());
    }

    private ProductImage normalize(byte[] bytes, String mimeType) {
        ProductImage normalized = normalizer.normalize(ProductImage.of(bytes, mimeType)).image();
        assertEquals("image/jpeg", normalized.mimeType());
        return normalized;
    }

    /** EXIF 표준의 "보여줄 때 하는 변환" 을 거꾸로 적용해, 카메라가 저장했을 픽셀을 만든다. */
    private BufferedImage storedFor(int orientation) {
        boolean swapped = orientation >= 5;
        BufferedImage stored = new BufferedImage(
            swapped ? HEIGHT : WIDTH, swapped ? WIDTH : HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = stored.createGraphics();
        g.setTransform(switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, WIDTH, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, WIDTH, HEIGHT);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, HEIGHT);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, -1, 1, 0, 0, WIDTH);
            case 7 -> new AffineTransform(0, -1, -1, 0, HEIGHT, WIDTH);
            case 8 -> new AffineTransform(0, 1, -1, 0, HEIGHT, 0);
            default -> new AffineTransform();
        });
        fill(g, Color.RED, 0, 0);
        fill(g, Color.BLUE, WIDTH / 2, 0);
        fill(g, Color.GREEN, 0, HEIGHT / 2);
        fill(g, Color.BLACK, WIDTH / 2, HEIGHT / 2);
        g.dispose();
        return stored;
    }

    private void fill(Graphics2D g, Color color, int x, int y) {
        g.setColor(color);
        g.fillRect(x, y, WIDTH / 2, HEIGHT / 2);
    }

    /** 픽셀당 1비트라 큰 사진도 작은 메모리로 만든다. */
    private byte[] blackAndWhitePng(int width, int height) throws IOException {
        return encode(new BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY), "png");
    }

    private byte[] encode(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    private BufferedImage read(ProductImage image) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(image.bytes()));
    }

    /** 시작 표지(2바이트) 바로 뒤에 Orientation 하나만 든 EXIF 조각을 끼운다. */
    private byte[] withExif(byte[] jpeg, int orientation) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.writeBytes(new byte[] {
            (byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0,
            'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1,
            0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0
        });
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    private void assertColor(Color expected, int rgb) {
        Color actual = new Color(rgb);
        assertEquals(expected.getRed(), actual.getRed(), 12, actual.toString());
        assertEquals(expected.getGreen(), actual.getGreen(), 12, actual.toString());
        assertEquals(expected.getBlue(), actual.getBlue(), 12, actual.toString());
    }
}
