package com.depromeet.piki.extractor.image;

import com.depromeet.piki.extractor.image.domain.ProductImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

final class JpegEncoder {

    /** 변환과 크롭에서 두 번 압축되므로 기본값(0.75)보다 높게 둔다. 기본값은 작은 글자 주변이 뭉개진다. */
    private static final float QUALITY = 0.92f;

    private JpegEncoder() {}

    static ProductImage encode(BufferedImage rgb) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            writer.write(null, new IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
        }
        return ProductImage.of(out.toByteArray(), "image/jpeg");
    }
}
