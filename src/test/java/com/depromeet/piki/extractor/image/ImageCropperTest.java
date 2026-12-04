package com.depromeet.piki.extractor.image;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.depromeet.piki.extractor.image.domain.BoundingBox;
import com.depromeet.piki.extractor.image.domain.ProductImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ImageCropperTest {

    private final ImageCropper cropper = new ImageCropper();

    @Test
    @DisplayName("bbox 의 0-1000 비율만큼 잘라 JPEG 로 돌려준다")
    void cropsToNormalizedRatio() throws IOException {
        ProductImage cropped = cropper.crop(jpeg(1000, 800), new BoundingBox(100, 200, 500, 500)).orElseThrow();

        assertEquals("image/jpeg", cropped.mimeType());
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(cropped.bytes()));
        assertEquals(300, image.getWidth());
        assertEquals(320, image.getHeight());
    }

    @Test
    @DisplayName("작은 사진에서 폭이 0 으로 접히는 bbox 는 1px 로 자른다")
    void keepsAtLeastOnePixel() throws IOException {
        ProductImage cropped = cropper.crop(jpeg(10, 10), new BoundingBox(999, 999, 1000, 1000)).orElseThrow();

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(cropped.bytes()));
        assertEquals(1, image.getWidth());
        assertEquals(1, image.getHeight());
    }

    @Test
    @DisplayName("풀 수 없는 바이트는 빈 값이다")
    void returnsEmptyForUndecodableBytes() {
        ProductImage broken = ProductImage.of(new byte[] {1, 2, 3}, "image/jpeg");

        assertEquals(Optional.empty(), cropper.crop(broken, new BoundingBox(100, 100, 500, 500)));
    }

    private ProductImage jpeg(int width, int height) throws IOException {
        return JpegEncoder.encode(new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR));
    }
}
