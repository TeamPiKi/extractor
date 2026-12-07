package com.depromeet.piki.extractor.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

class VipsCommandTest {

    @TempDir
    private Path workDir;

    /** 프로세스 인자는 낱말마다 한 원소여야 한다. 한 원소로 뭉치면 그 문자열 전체를 실행 파일 이름으로 찾는다(#168). */
    @Test
    @DisplayName("설정을 주지 않으면 격리 명령이 낱말별로 나뉜다")
    void bindsDefaultCommandAsSeparateArguments() {
        VipsProperties bound = Binder.get(new MockEnvironment()).bindOrCreate("vips", VipsProperties.class);

        assertEquals(
            List.of(
                "choom", "-n", "1000", "--",
                "setpriv", "--reuid=nobody", "--regid=nogroup", "--clear-groups", "--no-new-privs"),
            bound.sandboxCommand());
    }

    @Test
    @DisplayName("성공한 명령의 출력을 돌려준다")
    void returnsOutput() throws Exception {
        assertEquals(new VipsCommand.Outcome.Done("hello"), run(Duration.ofSeconds(5), "echo", "hello"));
    }

    @Test
    @DisplayName("실패로 끝난 명령은 실패다")
    void reportsFailureWithExitCode() throws Exception {
        assertEquals(new VipsCommand.Outcome.Failed(1), run(Duration.ofSeconds(5), "false"));
    }

    @Test
    @DisplayName("제한 시간 안에 끝나지 않는 명령은 죽이고 시간 초과를 돌려준다")
    void killsCommandOnTimeout() throws Exception {
        Path pidFile = workDir.resolve("pid");

        assertEquals(new VipsCommand.Outcome.TimedOut(), run(Duration.ofSeconds(1), "sh", "-c", "echo $$ > " + pidFile + "; exec sleep 30"));

        long pid = Long.parseLong(Files.readString(pidFile).strip());
        assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }

    @Test
    @DisplayName("서비스의 환경 변수를 물려주지 않는다")
    void doesNotInheritEnvironment() throws Exception {
        String environment = ((VipsCommand.Outcome.Done) run(Duration.ofSeconds(5), "env")).output();

        assertEquals(
            List.of("MALLOC_ARENA_MAX", "PATH", "VIPS_BLOCK_UNTRUSTED", "VIPS_CONCURRENCY"),
            environment.lines().map(line -> line.substring(0, line.indexOf('='))).filter(name -> !name.startsWith("__")).sorted().toList());
    }

    @Test
    @DisplayName("명령이 설치되지 않은 환경이면 IOException 이다")
    void throwsWhenCommandIsMissing() {
        assertThrows(IOException.class, () -> run(Duration.ofSeconds(5), "no-such-command"));
    }

    private VipsCommand.Outcome run(Duration timeout, String... command) throws Exception {
        return new VipsCommand(new VipsProperties(List.of(), timeout)).run(workDir.resolve("command.txt"), timeout, command);
    }
}
