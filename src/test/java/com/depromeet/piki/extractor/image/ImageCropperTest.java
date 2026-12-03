package com.depromeet.piki.extractor.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.depromeet.piki.extractor.image.domain.BoundingBox;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ImageCropperTest {

    private final ImageCropper cropper = new ImageCropper(new HeifDecoder(HeifPropertiesTest.boundDefaults()));

    private byte[] pngBytes(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @Test
    @DisplayName("정상 bbox 로 크롭하면 normalized 비율만큼의 PNG 를 돌려준다")
    void cropsToNormalizedRatio() throws IOException {
        byte[] bytes = pngBytes(1000, 1000);
        // bbox 는 0~1000 normalized 좌표 — 1000px 원본에서 100~500 은 400px 폭이 된다.
        byte[] cropped = cropper.crop(bytes, new BoundingBox(100, 100, 500, 500));

        assertNotNull(cropped);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(cropped));
        assertEquals(400, image.getWidth());
        assertEquals(400, image.getHeight());
    }

    @Test
    @DisplayName("디코딩 불가한 바이트(미지원 포맷 등)는 null")
    void undecodableBytesReturnNull() {
        assertNull(cropper.crop(new byte[] {1, 2, 3}, new BoundingBox(100, 100, 500, 500)));
    }

    @Test
    @DisplayName("픽셀 수가 상한을 넘는 사진은 풀지 않고 null 을 돌려준다")
    void returnsNullForTooManyPixels() throws IOException {
        byte[] bytes = pngBytes(100, 100);
        // PNG 헤더의 가로·세로 칸만 크게 고친다. 실제로 풀면 검사합이 안 맞아 실패하지만, 그 전에 크기로 걸러야 한다
        ByteBuffer.wrap(bytes).putInt(16, 12_000).putInt(20, 12_000);

        assertTrue(BoundedImageReader.read(new ByteArrayInputStream(bytes)).isEmpty());
        assertNull(cropper.crop(bytes, new BoundingBox(100, 100, 500, 500)));
    }

    @Test
    @DisplayName("작은 사진에서 폭이 0 으로 접히는 bbox 는 1px 로 자른다")
    void keepsAtLeastOnePixel() throws IOException {
        byte[] cropped = cropper.crop(pngBytes(10, 10), new BoundingBox(999, 999, 1000, 1000));

        assertNotNull(cropped);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(cropped));
        assertEquals(1, image.getWidth());
        assertEquals(1, image.getHeight());
    }
}
