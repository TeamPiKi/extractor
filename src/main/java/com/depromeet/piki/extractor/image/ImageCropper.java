package com.depromeet.piki.extractor.image;

import com.depromeet.piki.extractor.image.domain.BoundingBox;
import com.depromeet.piki.extractor.image.domain.ProductImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Optional;
import javax.imageio.ImageIO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class ImageCropper {

    /** @param normalized {@link ImageNormalizer} 의 결과. 크기와 방향이 정해져 있어 그대로 풀어도 안전하고 좌표가 맞는다. */
    public Optional<ProductImage> crop(ProductImage normalized, BoundingBox boundingBox) {
        try {
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(normalized.bytes()));
            int cropX = scale(boundingBox.xMin(), source.getWidth());
            int cropY = scale(boundingBox.yMin(), source.getHeight());
            int cropWidth = Math.min(
                Math.max(scale(boundingBox.xMax(), source.getWidth()) - cropX, 1),
                source.getWidth() - cropX);
            int cropHeight = Math.min(
                Math.max(scale(boundingBox.yMax(), source.getHeight()) - cropY, 1),
                source.getHeight() - cropY);
            return Optional.of(JpegEncoder.encode(source.getSubimage(cropX, cropY, cropWidth, cropHeight)));
        } catch (IOException | RuntimeException e) {
            log.warn("이미지 크롭 실패: {}", e.toString());
            return Optional.empty();
        }
    }

    private int scale(int normalized, int dimension) {
        long scaled = (long) normalized * dimension / BoundingBox.NORMALIZED_MAX;
        long clamped = Math.min(Math.max(scaled, 0), dimension - 1L);
        return (int) clamped;
    }
}
