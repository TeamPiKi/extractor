package com.depromeet.piki.extractor.image;

import com.depromeet.piki.extractor.image.domain.BoundingBox;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * PNG·JPEG 는 ImageIO 로, HEIC·HEIF 는 {@link HeifDecoder} 로 풀어 크롭한다. WebP 처럼 풀 수 없는 포맷과
 * 디코딩 실패는 null 을 돌려 호출자가 크롭을 건너뛰게 한다.
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class ImageCropper {

    private static final Duration MAX_WAIT = Duration.ofSeconds(20);

    /** 한 번에 한 장만 자른다. 풀어 놓은 사진이 장당 수십 MB 라, 여러 장이 동시에 오면 장수만큼 곱해져 힙을 넘는다. */
    private final Semaphore oneAtATime = new Semaphore(1);

    private final HeifDecoder heifDecoder;

    /** @param uprightBox 회전 정보를 적용해 똑바로 세운 사진 기준의 좌표. Gemini 가 그 방향으로 보고 답한다. */
    public byte[] crop(byte[] bytes, BoundingBox uprightBox) {
        try {
            if (!oneAtATime.tryAcquire(MAX_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("크롭 차례를 제한 시간 안에 얻지 못했다");
                return null;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        try {
            Optional<BufferedImage> cropped = cropUpright(bytes, uprightBox);
            return cropped.isEmpty() ? null : encodePng(cropped.get());
        } catch (Exception e) {
            log.warn("이미지 크롭 실패: {}", e.toString());
            return null;
        } finally {
            oneAtATime.release();
        }
    }

    /** 인코딩과 나눈 것은 돌린 조각만 남기고 원본 픽셀을 놓아주기 위해서다. 인코딩 결과도 사진만큼 클 수 있다. */
    private Optional<BufferedImage> cropUpright(byte[] bytes, BoundingBox uprightBox) throws IOException {
        Optional<BufferedImage> decoded = decode(bytes);
        if (decoded.isEmpty()) {
            return Optional.empty();
        }
        BufferedImage source = decoded.get();
        ExifOrientation orientation = ExifOrientation.ofJpeg(bytes);
        BoundingBox boundingBox = orientation.toStored(uprightBox);

        int cropX = scale(boundingBox.xMin(), source.getWidth());
        int cropY = scale(boundingBox.yMin(), source.getHeight());
        int cropWidth = Math.min(
            Math.max(scale(boundingBox.xMax(), source.getWidth()) - cropX, 1),
            source.getWidth() - cropX);
        int cropHeight = Math.min(
            Math.max(scale(boundingBox.yMax(), source.getHeight()) - cropY, 1),
            source.getHeight() - cropY);

        return Optional.of(orientation.toUpright(source.getSubimage(cropX, cropY, cropWidth, cropHeight)));
    }

    private Optional<BufferedImage> decode(byte[] bytes) throws IOException {
        Optional<BufferedImage> decoded = BoundedImageReader.read(new ByteArrayInputStream(bytes));
        return decoded.isPresent() ? decoded : heifDecoder.decode(bytes);
    }

    private byte[] encodePng(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // write 가 false 면 해당 포맷 인코더가 없어 빈 바이트가 나온다 — 빈 이미지를 올리지 않도록 막는다.
        if (!ImageIO.write(image, "png", out)) {
            throw new IllegalStateException("PNG 인코더를 찾지 못했다");
        }
        return out.toByteArray();
    }

    private int scale(int normalized, int dimension) {
        long scaled = (long) normalized * dimension / BoundingBox.NORMALIZED_MAX;
        long clamped = Math.min(Math.max(scaled, 0), dimension - 1L);
        return (int) clamped;
    }
}
