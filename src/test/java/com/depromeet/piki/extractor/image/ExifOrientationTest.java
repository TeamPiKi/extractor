package com.depromeet.piki.extractor.image;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.depromeet.piki.extractor.image.domain.BoundingBox;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ExifOrientationTest {

    /** 보이는 방향으로 가로 400, 세로 800 인 사진의 왼쪽 위에, 네 칸의 색이 모두 다른 상품이 있다. 돌아가거나 뒤집히면 칸이 바뀐다. */
    private static final int WIDTH = 400;
    private static final int HEIGHT = 800;
    private static final BoundingBox PRODUCT = new BoundingBox(100, 250, 300, 500);

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8})
    @DisplayName("회전 정보가 무엇이든 보이는 방향 좌표로 잘라 똑바로 선 상품을 돌려준다")
    void cropsUprightProduct(int orientation) throws IOException {
        byte[] jpeg = withExif(jpeg(storedFor(orientation)), exif(orientation));

        BufferedImage cropped = crop(jpeg);

        assertEquals(100, cropped.getWidth());
        assertEquals(160, cropped.getHeight());
        assertColor(Color.RED, cropped.getRGB(25, 40));
        assertColor(Color.BLUE, cropped.getRGB(75, 40));
        assertColor(Color.GREEN, cropped.getRGB(25, 120));
        assertColor(Color.BLACK, cropped.getRGB(75, 120));
    }

    @Test
    @DisplayName("회전 정보가 없는 JPEG 는 저장된 방향 그대로 자른다")
    void cropsJpegWithoutExif() throws IOException {
        BufferedImage cropped = crop(jpeg(storedFor(1)));

        assertEquals(100, cropped.getWidth());
        assertColor(Color.RED, cropped.getRGB(25, 40));
    }

    @Test
    @DisplayName("흑백 사진을 돌려도 밝기가 그대로다")
    void keepsGrayLevel() throws IOException {
        BufferedImage gray = new BufferedImage(HEIGHT, WIDTH, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < WIDTH; y++) {
            for (int x = 0; x < HEIGHT; x++) {
                gray.getRaster().setSample(x, y, 0, 100);
            }
        }

        BufferedImage cropped = crop(withExif(jpeg(gray), exif(6)));

        assertEquals(100, cropped.getRaster().getSample(50, 50, 0), 2);
    }

    @Test
    @DisplayName("회전 정보가 깨진 JPEG 도 저장된 방향 그대로 잘라 낸다")
    void cropsJpegWithBrokenExif() throws IOException {
        byte[] directoryOutOfBounds = exif(6);
        directoryOutOfBounds[14] = 0x7F;
        byte[] negativeDirectory = exif(6);
        negativeDirectory[14] = (byte) 0xFF;
        byte[] withoutOrientation = exif(6);
        withoutOrientation[20] = 0x7F;

        for (byte[] broken : List.of(directoryOutOfBounds, negativeDirectory, withoutOrientation)) {
            BufferedImage cropped = crop(withExif(jpeg(storedFor(1)), broken));

            assertEquals(100, cropped.getWidth());
            assertColor(Color.RED, cropped.getRGB(25, 40));
        }
    }

    @Test
    @DisplayName("중간에 끊긴 바이트는 어디서 끊겨도 저장된 방향 그대로 본다")
    void treatsTruncatedBytesAsUpright() throws IOException {
        byte[] whole = withExif(jpeg(storedFor(6)), exif(6));

        for (int length = 0; length < 30; length++) {
            assertEquals(ExifOrientation.ofTagValue(1), ExifOrientation.ofJpeg(Arrays.copyOf(whole, length)));
        }
    }

    @Test
    @DisplayName("표준에 없는 회전 값은 저장된 방향 그대로 본다")
    void treatsUnknownValueAsUpright() {
        assertEquals(ExifOrientation.ofTagValue(1), ExifOrientation.ofTagValue(0));
        assertEquals(ExifOrientation.ofTagValue(1), ExifOrientation.ofTagValue(9));
    }

    private BufferedImage crop(byte[] jpeg) throws IOException {
        byte[] cropped = new ImageCropper(new HeifDecoder(HeifPropertiesTest.boundDefaults())).crop(jpeg, PRODUCT);
        return ImageIO.read(new ByteArrayInputStream(cropped));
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
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, WIDTH, HEIGHT);
        g.setColor(Color.RED);
        g.fillRect(100, 80, 50, 80);
        g.setColor(Color.BLUE);
        g.fillRect(150, 80, 50, 80);
        g.setColor(Color.GREEN);
        g.fillRect(100, 160, 50, 80);
        g.setColor(Color.BLACK);
        g.fillRect(150, 160, 50, 80);
        g.dispose();
        return stored;
    }

    private byte[] jpeg(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", out);
        return out.toByteArray();
    }

    /** Orientation 하나만 든 EXIF 조각. 14번째 바이트부터가 값 목록의 위치, 20번째부터가 값의 번호다. */
    private byte[] exif(int orientation) {
        return new byte[] {
            (byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0,
            'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1,
            0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0
        };
    }

    private byte[] withExif(byte[] jpeg, byte[] exif) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.writeBytes(exif);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    private void assertColor(Color expected, int rgb) {
        Color actual = new Color(rgb);
        assertEquals(expected.getRed(), actual.getRed(), 40, actual.toString());
        assertEquals(expected.getGreen(), actual.getGreen(), 40, actual.toString());
        assertEquals(expected.getBlue(), actual.getBlue(), 40, actual.toString());
    }
}
