package com.depromeet.piki.extractor.support;

import java.io.IOException;

/**
 * libvips 가 있어야 도는 테스트의 조건({@code @EnabledIf}). 로컬에 없으면 건너뛰지만 CI 에서는 건너뛰지 않는다. CI 가
 * 변환을 건너뛴 탓에 한 번도 동작하지 않는 변환이 배포된 적이 있다(#168).
 */
public final class VipsInstalled {

    private VipsInstalled() {}

    public static boolean orRunningInCi() {
        return System.getenv("CI") != null || isInstalled();
    }

    private static boolean isInstalled() {
        try {
            return new ProcessBuilder("vipsthumbnail", "--version")
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
                .waitFor() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
