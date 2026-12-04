package com.depromeet.piki.extractor.image;

import com.depromeet.piki.extractor.image.domain.ProductImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 올라온 사진을 똑바로 선 적당한 크기의 JPEG 하나로 바꾼다. 추출·크롭·저장이 모두 이 결과만 쓴다. 저마다 원본을 풀면
 * 회전 정보를 다르게 다뤄, LLM 이 준 좌표로 엉뚱한 자리를 자르게 된다.
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class ImageNormalizer {

    /** 긴 변이 아니라 픽셀 수로 줄인다. 길게 캡처한 상품 화면을 긴 변으로 줄이면 폭이 좁아져 글자를 읽을 수 없다. */
    static final long MAX_PIXELS = 2048L * 2048;

    /** 휴대폰의 고해상도(48MP) JPEG 까지 받는다. 몇 KB 짜리 파일도 크기를 크게 적어 두면 푸는 데 시간과 메모리를 쓴다. */
    static final long MAX_SOURCE_PIXELS = 60_000_000;

    /** HEIC 는 줄이면서 풀지 못해 메모리가 원본 크기를 따른다. 50MP 에 415MB 라 컨테이너 한도에 들어가지 않는다(실측). */
    static final long MAX_HEIF_PIXELS = 30_000_000;

    /**
     * 회전은 {@code vipsthumbnail} 이 기본으로 적용한다. {@code keep=none} 은 공개 주소에 올라갈 결과에서 촬영 위치 같은
     * 메타데이터를 지우는데, 색 프로파일도 함께 지워지므로 그 전에 sRGB 로 바꿔야 아이폰 사진의 색이 탁해지지 않는다.
     * {@code background} 가 없으면 투명한 부분이 검게 나온다.
     */
    private static final String JPEG_OPTIONS = "[Q=92,keep=none,background=255]";

    private static final Pattern HEADER_SIZE = Pattern.compile(": (\\d+)x(\\d+) ");
    private static final String HEIF_LOADER = "heifload";

    /** 한 번에 한 장만 바꾼다. 24MP HEIC 변환이 200MB 를 넘게 써서, 겹치면 컨테이너 한도 안에 들어가지 않는다. */
    private final Semaphore oneAtATime = new Semaphore(1);

    private final VipsCommand vipsCommand;
    private final VipsProperties properties;

    /** 바꿀 수 없는 사진이면 빈 값이다. 호출자는 원본으로 추출하고 크롭을 건너뛴다. */
    public Optional<ProductImage> normalize(ProductImage original) {
        Instant deadline = Instant.now().plus(properties.budget());
        try {
            if (!oneAtATime.tryAcquire(properties.budget().toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("이미지 변환 차례를 제한 시간 안에 얻지 못했다");
                return Optional.empty();
            }
            try {
                return convert(original.bytes(), deadline);
            } finally {
                oneAtATime.release();
            }
        } catch (IOException e) {
            log.warn("이미지 변환 실패: {}", e.toString());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /**
     * 변환 프로세스는 권한 없는 사용자로 돌고 악성 사진에 뚫릴 수 있다고 본다. 그래서 쓸 수 있는 곳은 결과 디렉터리 하나로
     * 좁히고, JVM 이 root 로 여는 나머지 파일은 지나갈 수만 있는 디렉터리에 둔다.
     */
    private Optional<ProductImage> convert(byte[] bytes, Instant deadline) throws IOException, InterruptedException {
        Path workDir = Files.createTempDirectory("image-");
        try {
            // 생성 때 권한을 주면 umask 에 깎여 만든 뒤에 연다
            Files.setPosixFilePermissions(workDir, PosixFilePermissions.fromString("rwx--x--x"));
            Path input = Files.write(workDir.resolve("in"), bytes);
            Files.setPosixFilePermissions(input, PosixFilePermissions.fromString("rw-r--r--"));
            Path commandOutput = workDir.resolve("command.txt");
            Path resultDir = Files.createDirectory(workDir.resolve("result"));
            Files.setPosixFilePermissions(resultDir, PosixFilePermissions.fromString("rwxrwxrwx"));
            Path result = resultDir.resolve("out.jpg");

            Optional<Integer> longestSide = vipsCommand
                .run(commandOutput, until(deadline), "vipsheader", input.toString())
                .flatMap(this::targetLongestSide);
            if (longestSide.isEmpty()) {
                return Optional.empty();
            }
            // 정사각형 틀의 ">" 는 긴 변을 맞추되 키우지 않는다는 뜻이라, 회전으로 가로세로가 바뀌어도 같은 크기가 된다
            String size = longestSide.get() + "x" + longestSide.get() + ">";
            return vipsCommand
                .run(commandOutput, until(deadline),
                    "vipsthumbnail", input.toString(), "--size", size, "--export-profile", "srgb", "-o", result + JPEG_OPTIONS)
                .flatMap(ignored -> read(result));
        } finally {
            deleteQuietly(workDir);
        }
    }

    private Optional<Integer> targetLongestSide(String header) {
        Matcher matcher = HEADER_SIZE.matcher(header);
        if (!matcher.find()) {
            log.warn("이미지 크기를 읽지 못했다 header={}", header);
            return Optional.empty();
        }
        long width = Long.parseLong(matcher.group(1));
        long height = Long.parseLong(matcher.group(2));
        long pixels = width * height;
        if (pixels > (header.contains(HEIF_LOADER) ? MAX_HEIF_PIXELS : MAX_SOURCE_PIXELS)) {
            log.warn("이미지가 너무 커 변환하지 않는다 pixels={}", pixels);
            return Optional.empty();
        }
        double scale = Math.min(1, Math.sqrt((double) MAX_PIXELS / pixels));
        return Optional.of((int) Math.max(1, Math.max(width, height) * scale));
    }

    private Duration until(Instant deadline) {
        Duration left = Duration.between(Instant.now(), deadline);
        return left.isNegative() ? Duration.ZERO : left;
    }

    /** 결과 디렉터리는 변환 프로세스가 쓰는 곳이라, 결과가 다른 파일을 가리키는 링크면 읽지 않는다. */
    private Optional<ProductImage> read(Path result) {
        if (!Files.isRegularFile(result, LinkOption.NOFOLLOW_LINKS)) {
            log.warn("변환 결과가 일반 파일이 아니다");
            return Optional.empty();
        }
        try (InputStream in = Files.newInputStream(result, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.of(ProductImage.of(in.readAllBytes(), "image/jpeg"));
        } catch (IOException e) {
            log.warn("변환 결과를 읽지 못했다: {}", e.toString());
            return Optional.empty();
        }
    }

    private void deleteQuietly(Path dir) {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        } catch (IOException | UncheckedIOException e) {
            log.warn("이미지 변환 임시 디렉터리를 지우지 못했다: {}", e.getMessage());
        }
    }
}
