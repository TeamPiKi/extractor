package com.depromeet.piki.extractor.extraction;

import com.depromeet.piki.extractor.domain.BlockedDomains;
import com.depromeet.piki.extractor.domain.DeclaredIdentity;
import com.depromeet.piki.extractor.domain.ProductLink;
import com.depromeet.piki.extractor.domain.ProductSnapshot;
import com.depromeet.piki.extractor.domain.ProductSnapshotException;
import com.depromeet.piki.extractor.extraction.archive.PageTrace;
import com.depromeet.piki.extractor.extraction.headless.HeadlessRenderException;
import com.depromeet.piki.extractor.extraction.headless.HeadlessRenderer;
import com.depromeet.piki.extractor.extraction.headless.RenderedHop;
import com.depromeet.piki.extractor.extraction.http.PageFetchException;
import com.depromeet.piki.extractor.extraction.structured.StructuredExtraction;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 차단 우회 헤드리스 추출 전략. 실제 브라우저를 띄우는 별도 서비스(renderer)가 거쳐 간 홉 전부를 받아,
 * 그중 어느 문서를 파이프라인에 태울지 여기서 정한다 — renderer 는 판단하지 않는다.
 *
 * <p>후보 순서는 모든 홉의 dom 을 마지막 홉부터, 그다음 모든 홉의 body 를 마지막 홉부터다. 상품 페이지가 홈 피드로
 * 튕겨 나간 경우 상품은 앞 홉에 있고, 하이드레이션된 dom 이 어느 홉의 서버 원문보다 알차다(에이블리는 body 가 3KB
 * 셸이고 상품은 dom 에만 있다). 파싱은 후보를 볼 때 하고 구조화 데이터가 잡히면 즉시 끝낸다. 없으면 LLM 에 넘길
 * 것이 있는 첫 후보 한 장으로 기존 파이프라인(셸 게이트 → LLM)을 탄다 — LLM 은 한 번만 부른다.
 *
 * <p>차단 신호는 후보를 거르지 않는다. 403 뒤에 온전한 상품 JSON-LD 가 실려 오기도 하므로(봇 방어의 위장 status)
 * 구조화 데이터는 그대로 쓰고, 차단으로 보이는 문서는 LLM 후보에서만 뺀다. 아무것도 못 뽑았을 때 실패 코드를
 * 차단과 장애로 가르는 데만 쓴다. 상품 경로가 사이트 루트에 착지한 홉도 같은 취급이다 — 홈 피드를 LLM 에 보내면
 * 상품 아님으로 닫혀 버리므로 후보에서 빼고, 그것뿐이면 장애 쪽 code 로 남긴다(HttpPageFetcher 의 redirect 판정과 짝).
 */
@Slf4j
@RequiredArgsConstructor
@Component(LinkExtractionStrategy.HEADLESS)
public class HeadlessProductLinkExtractor implements LinkExtractionStrategy {

    private final HeadlessRenderer headlessRenderer;
    private final HtmlSnapshotPipeline htmlSnapshotPipeline;

    private record Candidate(RenderedHop hop, String html, boolean dom) {
    }

    private record Chosen(Candidate candidate, PageContent page, HtmlSnapshotPipeline.Parsed parsed) {
    }

    @Override
    public ProductSnapshot extract(
        ProductLink link,
        boolean authorized,
        String model,
        DeclaredIdentity identity,
        BlockedDomains blockedDomains
    ) {
        long renderStart = System.nanoTime();
        List<RenderedHop> hops = headlessRenderer.render(link, authorized, identity, blockedDomains);
        long renderMs = (System.nanoTime() - renderStart) / 1_000_000;
        String timing = "render=" + renderMs + "ms hops=" + hops.size();

        boolean blocked = hops.stream().anyMatch(hop -> HeadlessBlockSignal.isBlocked(hop.status(), hop.headers()));
        boolean rootLanded = false;
        Chosen first = null;      // 차단 신호 없는 첫 후보 — 전부 셸이면 이걸로 게이트가 실패를 닫는다
        Chosen fallback = null;   // 그중 LLM 에 넘길 것이 있는 첫 후보
        for (Candidate candidate : candidates(hops)) {
            PageContent page = PageContent.of(link, candidate.html(), candidate.hop().url());
            // 구조화 추출보다 먼저 거른다 — 홈의 대표 상품 JSON-LD 가 등록 상품으로 채택되지 않게.
            if (!link.isSiteRoot() && candidate.hop().url().isSiteRoot()) {
                rootLanded = true;
                blocked |= HeadlessBlockSignal.isChallenge(page.document());
                continue;
            }
            HtmlSnapshotPipeline.Parsed parsed = htmlSnapshotPipeline.parse(page, candidate.dom());
            if (parsed.result() instanceof StructuredExtraction.Extracted) {
                traceRendered(candidate, hops);
                return htmlSnapshotPipeline.extract(page, parsed, timing, model);
            }
            boolean challenge = HeadlessBlockSignal.isChallenge(page.document());
            blocked |= challenge;
            if (challenge || HeadlessBlockSignal.isBlocked(candidate.hop().status(), candidate.hop().headers())) {
                continue;
            }
            if (first == null) {
                first = new Chosen(candidate, page, parsed);
            }
            if (fallback == null && !LlmInputGate.hasNothingForLlm(page.document())) {
                fallback = new Chosen(candidate, page, parsed);
            }
        }
        Chosen chosen = fallback != null ? fallback : first;
        if (chosen != null) {
            return extractChosen(chosen, link, hops, blocked, timing, model);
        }
        if (blocked) {
            log.warn(
                "headless hops unusable blocked=true hops={} signals=[{}] url={}",
                hops.size(),
                hops.stream().map(hop -> describeSignal(link, hop)).collect(Collectors.joining("; ")),
                link.safeLogString()
            );
            throw HeadlessRenderException.blocked();
        }
        if (rootLanded) {
            log.info("headless hops landed on site root hops={} url={}", hops.size(), link.safeLogString());
            throw PageFetchException.redirectedToSiteRoot();
        }
        log.warn("headless hops unusable blocked=false hops={} url={}", hops.size(), link.safeLogString());
        throw HeadlessRenderException.upstream("렌더 HTML 이 없다", null);
    }

    private static String describeSignal(ProductLink link, RenderedHop hop) {
        String html = hop.body().isBlank() ? hop.dom() : hop.body();
        return HeadlessBlockSignal.describe(hop.status(), hop.headers(), PageContent.of(link, html, hop.url()).document());
    }

    /** title 은 페이지 본문이라 남기지 않는다. 비상품 홉 착지가 로그인 요구인지 차단 뒤인지는 앞 홉 status 열로 가른다. */
    private ProductSnapshot extractChosen(
        Chosen chosen,
        ProductLink link,
        List<RenderedHop> hops,
        boolean blocked,
        String timing,
        String model
    ) {
        traceRendered(chosen.candidate(), hops);
        try {
            return htmlSnapshotPipeline.extract(chosen.page(), chosen.parsed(), timing, model);
        } catch (ProductSnapshotException e) {
            RenderedHop hop = chosen.candidate().hop();
            log.info(
                "headless chosen hop failed code={} hop={}/{} status={} statuses={} blocked={} "
                    + "source={} html={}chars hopUrl={} url={}",
                e.code(),
                hops.indexOf(hop) + 1,
                hops.size(),
                hop.status(),
                hops.stream().map(RenderedHop::status).toList(),
                blocked,
                chosen.candidate().html().equals(hop.dom()) ? "dom" : "body",
                chosen.page().retainedChars(),
                chosen.page().finalUrl().safeLogString(),
                link.safeLogString()
            );
            throw e;
        }
    }

    /** 시험 추출용 — 채택 판단 없이 렌더된 dom 후보를 {@link #extract} 와 같은 순서로 돌려준다. 사이트 루트 착지는 뺀다. */
    List<PageContent> renderedPages(
        ProductLink link,
        boolean authorized,
        DeclaredIdentity identity,
        BlockedDomains blockedDomains
    ) {
        List<PageContent> pages = candidates(headlessRenderer.render(link, authorized, identity, blockedDomains)).stream()
            .filter(Candidate::dom)
            .map(candidate -> PageContent.of(link, candidate.html(), candidate.hop().url()))
            .filter(page -> link.isSiteRoot() || !page.finalUrl().isSiteRoot())
            .toList();
        if (pages.isEmpty()) {
            throw HeadlessRenderException.upstream("렌더 HTML 이 없다", null);
        }
        return pages;
    }

    private static void traceRendered(Candidate candidate, List<RenderedHop> hops) {
        String hop = "%d/%d %s".formatted(
            hops.indexOf(candidate.hop()) + 1, hops.size(), candidate.dom() ? "dom" : "body");
        PageTrace.renderedPage(candidate.hop().url(), candidate.html(), hop);
    }

    private static List<Candidate> candidates(List<RenderedHop> hops) {
        List<Candidate> candidates = new ArrayList<>();
        for (RenderedHop hop : hops.reversed()) {
            if (!hop.dom().isBlank()) {
                candidates.add(new Candidate(hop, hop.dom(), true));
            }
        }
        for (RenderedHop hop : hops.reversed()) {
            if (!hop.body().isBlank() && !hop.body().equals(hop.dom())) {
                candidates.add(new Candidate(hop, hop.body(), false));
            }
        }
        return candidates;
    }
}
