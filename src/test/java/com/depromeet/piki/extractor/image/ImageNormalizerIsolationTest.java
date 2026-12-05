package com.depromeet.piki.extractor.image;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.depromeet.piki.extractor.common.exception.ExtractionErrorCode;
import com.depromeet.piki.extractor.image.domain.ProductImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.ArrayList;
import java.util.concurrent.Callable;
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
    @DisplayName("변환 결과를 다른 파일을 가리키는 링크로 바꿔 놓으면 읽지 않고 확정 실패로 거절한다")
    void doesNotFollowResultLink() throws IOException {
        Path secret = Files.writeString(tempDir.resolve("secret"), "service secret");
        ImageNormalizer linking = normalizerRunning("ln -s " + secret + " $result");

        ImageConversionException rejected = assertThrows(ImageConversionException.class, () -> linking.normalize(PHOTO));
        assertEquals(ExtractionErrorCode.IMAGE_UNSUPPORTED, rejected.code());
    }

    @Test
    @DisplayName("변환 프로세스가 쓸 수 있는 곳은 결과 디렉터리뿐이고, 끝나면 작업 디렉터리를 지운다")
    void opensOnlyResultDirectory() throws IOException {
        Path seen = tempDir.resolve("seen");

        ConvertedImage converted = normalizerRunning(
            "ls -ld $(dirname $input) $(dirname $result) > " + seen + "; printf jpeg > $result").normalize(PHOTO);

        assertArrayEquals("jpeg".getBytes(), converted.image().bytes());
        List<String> directories = Files.readAllLines(seen);
        assertTrue(directories.getFirst().startsWith("drwx--x--x"), directories.getFirst());
        assertTrue(directories.getLast().startsWith("drwxrwxrwx"), directories.getLast());
        assertFalse(Files.exists(Path.of(directories.getFirst().substring(directories.getFirst().indexOf('/')))));
    }

    @Test
    @DisplayName("혼자 변환하다 예산을 넘긴 사진은 확정 실패이고, 그 사진을 기다리던 사진은 일시 실패다")
    void blamesOnlyThePhotoThatRanAlone() throws Exception {
        Path started = tempDir.resolve("started");
        ImageNormalizer slow = normalizerRunning(Duration.ofSeconds(2), "touch " + started + "; exec sleep 30");
        CountDownLatch go = new CountDownLatch(1);
        Callable<ExtractionErrorCode> rejection = () -> {
            go.await();
            return assertThrows(ImageConversionException.class, () -> slow.normalize(PHOTO)).code();
        };
        List<ExtractionErrorCode> codes = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<ExtractionErrorCode>> results = List.of(pool.submit(rejection), pool.submit(rejection));
            go.countDown();
            for (Future<ExtractionErrorCode> result : results) {
                codes.add(result.get(10, TimeUnit.SECONDS));
            }
        }

        assertEquals(Set.of(ExtractionErrorCode.IMAGE_BUSY, ExtractionErrorCode.IMAGE_UNSUPPORTED), Set.copyOf(codes));
        assertTrue(Files.exists(started));
    }

    @Test
    @DisplayName("셸이 변환 명령을 실행하지 못하면 사진 탓으로 거절하지 않는다")
    void doesNotBlameThePhotoWhenCommandCannotRun() throws IOException {
        ImageNormalizer broken = normalizerRunning("exit 127");

        assertThrows(IllegalStateException.class, () -> broken.normalize(PHOTO));
    }

    @Test
    @DisplayName("변환 결과가 빈 파일이면 확정 실패로 거절한다")
    void rejectsEmptyResult() throws IOException {
        ImageNormalizer empty = normalizerRunning(": > $result");

        ImageConversionException rejected = assertThrows(ImageConversionException.class, () -> empty.normalize(PHOTO));
        assertEquals(ExtractionErrorCode.IMAGE_UNSUPPORTED, rejected.code());
    }

    @Test
    @DisplayName("거절한 뒤에도 차례를 돌려줘 다음 사진은 기다리지 않는다")
    void releasesTurnAfterRejection() throws IOException {
        Path count = tempDir.resolve("count");
        ImageNormalizer flaky = normalizerRunning(
            "if [ -f " + count + " ]; then printf jpeg > $result; else touch " + count + "; exit 1; fi");

        assertThrows(ImageConversionException.class, () -> flaky.normalize(PHOTO));
        assertArrayEquals("jpeg".getBytes(), assertTimeoutPreemptively(Duration.ofSeconds(5), () -> flaky.normalize(PHOTO)).image().bytes());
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
