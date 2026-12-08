package com.depromeet.piki.extractor.extraction.archive;

import com.depromeet.piki.extractor.domain.ProductLink;
import java.nio.charset.Charset;
import java.util.function.Supplier;

/**
 * 추출 경로 곳곳에서 {@link PageRecording} 에 적는 입구. 묶이지 않은 호출(dev 요청·시험 추출·단위 테스트)에서는
 * 아무것도 하지 않는다.
 *
 * <p>값을 반환 타입으로 실어 나르지 않는 이유는 경로가 예외로도 갈리기 때문이다(정가 숨김·렌더 지정 규칙).
 */
public final class PageTrace {

    private static final ScopedValue<PageRecording> CURRENT = ScopedValue.newInstance();

    private PageTrace() {
    }

    public static <T> T recordingInto(PageRecording recording, Supplier<T> body) {
        return ScopedValue.where(CURRENT, recording).call(body::get);
    }

    /** 원문을 복사할지 정하는 용도. */
    public static boolean active() {
        return CURRENT.isBound();
    }

    public static void plainPage(ProductLink url, byte[] gzippedHtml, Charset charset, boolean truncated) {
        if (CURRENT.isBound()) {
            CURRENT.get().plain(new PageRecording.PlainPage(url, gzippedHtml, charset, truncated));
        }
    }

    public static void renderedPage(ProductLink url, String html, String hop) {
        if (CURRENT.isBound()) {
            CURRENT.get().rendered(new PageRecording.RenderedPage(url, html, hop));
        }
    }

    /** 최종 정가를 LLM 이 낸 자리에서만 부른다. */
    public static void originalPriceFromLlm() {
        if (CURRENT.isBound()) {
            CURRENT.get().markOriginalPriceFromLlm();
        }
    }

    /** 같은 자리의 로그 줄에서 url 을 뺀 것. */
    public static void event(String event) {
        if (CURRENT.isBound()) {
            CURRENT.get().event(event);
        }
    }
}
