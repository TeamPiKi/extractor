package com.depromeet.piki.extractor.image;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.depromeet.piki.extractor.image.domain.ProductImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 변환 명령을 셸 스크립트로 바꿔 끼워, 악성 사진에 뚫린 변환 프로세스가 할 수 있는 일을 본다. libvips 는 필요 없다. */
class ImageNormalizerIsolationTest {

    private static final ProductImage PHOTO = ProductImage.of(new byte[] {1, 2, 3}, "image/png");

    @TempDir
    private Path tempDir;

    @Test
    @DisplayName("변환 결과를 다른 파일을 가리키는 링크로 바꿔 놓으면 읽지 않는다")
    void doesNotFollowResultLink() throws IOException {
        Path secret = Files.writeString(tempDir.resolve("secret"), "service secret");

        assertEquals(Optional.empty(), normalizerRunning("ln -s " + secret + " $result").normalize(PHOTO));
    }

    @Test
    @DisplayName("변환 프로세스가 쓸 수 있는 곳은 결과 디렉터리뿐이고, 끝나면 작업 디렉터리를 지운다")
    void opensOnlyResultDirectory() throws IOException {
        Path seen = tempDir.resolve("seen");

        Optional<ProductImage> normalized = normalizerRunning(
            "ls -ld $(dirname $input) $(dirname $result) > " + seen + "; printf jpeg > $result").normalize(PHOTO);

        assertArrayEquals("jpeg".getBytes(), normalized.orElseThrow().bytes());
        List<String> directories = Files.readAllLines(seen);
        assertTrue(directories.getFirst().startsWith("drwx--x--x"), directories.getFirst());
        assertTrue(directories.getLast().startsWith("drwxrwxrwx"), directories.getLast());
        assertFalse(Files.exists(Path.of(directories.getFirst().substring(directories.getFirst().indexOf('/')))));
    }

    @Test
    @DisplayName("앞 사진의 변환이 예산 안에 끝나지 않으면 기다리던 사진은 빈 값을 받는다")
    void givesUpWaitingWithinBudget() throws Exception {
        Path started = tempDir.resolve("started");
        ImageNormalizer slow = normalizerRunning(Duration.ofSeconds(2), "touch " + started + "; exec sleep 30");
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Optional<ProductImage>>> results = List.of(
                pool.submit(() -> {
                    go.await();
                    return slow.normalize(PHOTO);
                }),
                pool.submit(() -> {
                    go.await();
                    return slow.normalize(PHOTO);
                }));
            go.countDown();

            for (Future<Optional<ProductImage>> result : results) {
                assertEquals(Optional.empty(), result.get(10, TimeUnit.SECONDS));
            }
        }
        assertTrue(Files.exists(started));
    }

    private ImageNormalizer normalizerRunning(String thumbnail) throws IOException {
        return normalizerRunning(Duration.ofSeconds(10), thumbnail);
    }

    /** vipsheader 는 크기를 돌려주고, vipsthumbnail 자리에서는 주어진 셸 명령을 실행한다. */
    private ImageNormalizer normalizerRunning(Duration budget, String thumbnail) throws IOException {
        Path script = Files.writeString(tempDir.resolve("fake-vips.sh"), """
            input=$2
            if [ "$1" = vipsheader ]; then echo "$input: 100x100 uchar, 3 bands, srgb, pngload"; exit 0; fi
            for last; do :; done
            result=${last%%\\[*}
            %s
            """.formatted(thumbnail));
        VipsProperties properties = new VipsProperties(List.of("sh", script.toString()), budget);
        return new ImageNormalizer(new VipsCommand(properties), properties);
    }
}
