package com.depromeet.piki.extractor.extraction.archive;

import com.depromeet.piki.extractor.domain.ProductLink;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 추출 한 건이 본 페이지와 거쳐 간 단계. 추출 스레드 하나만 채우고, 보관은 추출이 끝난 뒤 시작한다.
 *
 * <p>정적 페이지는 마지막으로 받은 것만 남는다. 리다이렉트는 본문을 읽지 않아 이것이 최종 페이지다.
 */
public final class PageRecording {

    /** @param charset 원문 바이트를 읽을 문자 집합. 몰마다 UTF-8 이 아닐 수 있다. */
    public record PlainPage(ProductLink url, byte[] gzippedHtml, Charset charset, boolean truncated) {
    }

    /** @param hop 홉 순번과 dom·body 구분. 예시 {@code "2/3 dom"}. */
    public record RenderedPage(ProductLink url, String html, String hop) {
    }

    private PlainPage plain;
    private RenderedPage rendered;
    private boolean originalPriceFromLlm;
    private final List<String> events = new ArrayList<>();

    void plain(PlainPage page) {
        plain = page;
    }

    void rendered(RenderedPage page) {
        rendered = page;
    }

    void markOriginalPriceFromLlm() {
        originalPriceFromLlm = true;
    }

    void event(String event) {
        events.add(event);
    }

    boolean empty() {
        return plain == null && rendered == null;
    }

    public Optional<PlainPage> plain() {
        return Optional.ofNullable(plain);
    }

    public Optional<RenderedPage> rendered() {
        return Optional.ofNullable(rendered);
    }

    public boolean originalPriceFromLlm() {
        return originalPriceFromLlm;
    }

    public List<String> events() {
        return List.copyOf(events);
    }
}
