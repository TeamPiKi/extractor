package com.depromeet.piki.extractor.image;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import lombok.extern.slf4j.Slf4j;

/**
 * 픽셀 수를 먼저 보고 푸는 {@link ImageIO} 읽기. 업로드 상한은 파일 크기만 막는다. 몇 KB 짜리 파일도 크기를 크게 적어
 * 두면 푸는 순간 힙을 다 쓰고, OOM 이면 JVM 이 종료돼 처리 중이던 다른 요청까지 죽는다.
 */
@Slf4j
final class BoundedImageReader {

    /** 휴대폰의 24MP 사진까지 받는다. 이 크기를 풀고 돌리고 다시 인코딩하는 것이 운영 힙 안에 든다. */
    static final long MAX_PIXELS = 25_000_000;

    private BoundedImageReader() {}

    /** @param source {@link ImageIO#createImageInputStream} 이 받는 입력. 풀 수 없는 포맷이거나 너무 크면 빈 값이다. */
    static Optional<BufferedImage> read(Object source) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(source)) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return Optional.empty();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels > MAX_PIXELS) {
                    log.warn("이미지가 너무 커 크롭을 건너뛴다 pixels={}", pixels);
                    return Optional.empty();
                }
                return Optional.of(reader.read(0));
            } finally {
                reader.dispose();
            }
        }
    }
}
