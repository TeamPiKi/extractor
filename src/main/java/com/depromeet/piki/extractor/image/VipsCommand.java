package com.depromeet.piki.extractor.image;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * libvips 명령줄 도구를 격리된 프로세스로 실행한다. 도구는 이미지(Dockerfile)가 설치한다.
 *
 * <p>JVM 안에서 사진을 풀지 않는다. 휴대폰 사진은 풀면 장당 수십에서 백 MB 가 넘어 힙을 상한까지 키우고, 그 힙은 곧바로
 * 돌아오지 않는다. libvips 는 풀면서 줄여 50MP JPEG 도 84MB 로 처리한다(실측). 프로세스로 띄우면 디코더가 깨진 입력에서
 * 죽어도 한 요청의 변환 실패로 끝난다.
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class VipsCommand {

    private static final int LOGGED_OUTPUT_CHARS = 300;

    /** 깨진 사진은 조각마다 경고를 남겨 출력이 입력 크기만큼 길어질 수 있다. */
    private static final int MAX_OUTPUT_BYTES = 4096;

    /** 서비스의 환경 변수는 시크릿이 있어 물려주지 않고 이것만 준다. */
    private static final Map<String, String> ENVIRONMENT = Map.of(
        "PATH", "/usr/local/bin:/usr/bin:/bin:/opt/homebrew/bin",
        // SVG·PDF 처럼 신뢰할 수 없는 입력에 쓰지 말라고 libvips 가 표시한 디코더를 끈다
        "VIPS_BLOCK_UNTRUSTED", "1",
        // glibc 가 스레드마다 메모리 풀을 따로 쥐지 않게 한다
        "MALLOC_ARENA_MAX", "1",
        "VIPS_CONCURRENCY", "1");

    private final VipsProperties properties;

    /** 메모리가 모자라 커널이 죽인 경우도 실패다. 시간 초과만 따로 둔 것은 기다린 시간이 섞였는지 호출자가 따지기 때문이다. */
    sealed interface Outcome {

        /** @param output 명령의 출력 앞부분 */
        record Done(String output) implements Outcome {}

        record Failed(int exitCode) implements Outcome {}

        record TimedOut() implements Outcome {}
    }

    /**
     * @param outputFile 명령의 출력을 받을 파일. root 인 JVM 이 여는 파일이라 변환 프로세스가 바꿔치기할 수 없는 디렉터리에
     *     있어야 한다. 링크로 바뀌면 JVM 이 다른 파일을 덮어쓴다.
     */
    Outcome run(Path outputFile, Duration timeout, String... vipsCommand) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(properties.sandboxCommand());
        command.addAll(List.of(vipsCommand));
        ProcessBuilder builder = new ProcessBuilder(command)
            .redirectErrorStream(true)
            .redirectOutput(outputFile.toFile());
        builder.environment().clear();
        builder.environment().putAll(ENVIRONMENT);
        Process process = builder.start();
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("{} 이 제한 시간을 넘겨 중단했다", vipsCommand[0]);
                return new Outcome.TimedOut();
            }
            String text = head(outputFile);
            if (process.exitValue() != 0) {
                log.warn("{} 이 실패했다 exit={} output={}", vipsCommand[0], process.exitValue(),
                    text.substring(0, Math.min(text.length(), LOGGED_OUTPUT_CHARS)));
                return new Outcome.Failed(process.exitValue());
            }
            return new Outcome.Done(text);
        } finally {
            // 제한 시간 초과·인터럽트로 빠져나올 때 프로세스가 남지 않게 한다. 죽은 뒤에 작업 디렉터리를 지워야 파일이 다시 생기지 않는다
            if (process.isAlive()) {
                process.destroyForcibly().waitFor(1, TimeUnit.SECONDS);
            }
        }
    }

    private String head(Path outputFile) throws IOException {
        try (InputStream in = Files.newInputStream(outputFile)) {
            return new String(in.readNBytes(MAX_OUTPUT_BYTES), StandardCharsets.UTF_8).strip();
        }
    }
}
