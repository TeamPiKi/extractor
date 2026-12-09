package com.depromeet.piki.extractor.extraction;

import com.depromeet.piki.extractor.common.exception.ExtractionException;
import com.depromeet.piki.extractor.domain.BlockedDomains;
import com.depromeet.piki.extractor.domain.DeclaredIdentity;
import com.depromeet.piki.extractor.domain.ProductLink;
import com.depromeet.piki.extractor.domain.ProductSnapshot;
import com.depromeet.piki.extractor.extraction.archive.PageTrace;
import com.depromeet.piki.extractor.extraction.gemini.GeminiHttpClient;
import com.depromeet.piki.extractor.extraction.http.PageFetchException;
import com.depromeet.piki.extractor.extraction.rule.MallRule;
import com.depromeet.piki.extractor.extraction.rule.MallRuleSource;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * 상품 URL 추출의 공개 진입점. 두 전략을 "plain 먼저, plain 으로 못 끝내면 headless" 로 엮는다 — headless 는
 * 비싸고 느려 plain 으로 부족한 경우에만 탄다. "못 끝냄"은 두 축이다:
 * <ul>
 *   <li>fetch 가 막힘 — escalatable 차단({@code PageFetchException.escalatable} 이 단일 진실).</li>
 *   <li>fetch 는 성공했지만 결과가 READY 필수 필드를 못 채움 — 부분 SSR SPA(이름·이미지 OG 만 SSR 에 싣고
 *       가격은 JS 렌더 뒤에만 존재, 카카오 톡딜 실측)는 문서에 없는 값이라 LLM 도 못 뽑는다.</li>
 * </ul>
 *
 * <p>plain 이 READY 로 끝냈어도 정가가 렌더 뒤에만 보이는 페이지({@link OriginalPriceHiddenException})는 headless 로
 * 정가만 보탠다. 부가 정보를 위한 승격이라 실패해도 plain 결과는 잃지 않는다. 정가 LLM 은 렌더까지 해 본 뒤의
 * 마지막 수단이다 — 렌더가 같은 판매가로 답을 못 냈을 때만 plain 문서로 묻는다.
 *
 * <p>추출 경로는 요청의 authorized 와 무관하게 항상 같다 — 브라우저로 여는 것 자체는 우리 신원을 밝히고 하는
 * 일이라 허락을 전제하지 않는다. authorized 를 쓰는 곳은 렌더 서비스뿐이고,
 * 이 클래스는 그 값을 판단 없이 전략에 넘기기만 한다(무상태 — 원장은 호출자에 있다).
 *
 * <p>에스컬레이션 축(plain 실패 → headless)은 호출자 파싱 작업 큐의 재시도 축(같은 plain 재시도)과 직교한다.
 * 호출자 재시도는 브라우저를 열지 않으므로, 브라우저가 필요한 건은 한 시도 안에서 여기서 승격한다.
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class FallbackProductLinkExtractor implements ProductLinkExtractor {

    private static final String ESCALATION_METRIC = "product.extract.escalation";
    private static final String TAG_OUTCOME = "outcome";
    private static final String TAG_CATEGORY = "category";
    private static final String OUTCOME_SUCCESS = "success";
    private static final String OUTCOME_FAILED = "failed";
    private static final String CATEGORY_UNKNOWN = "unknown";
    /** 메트릭 category 중 fetch 실패 코드가 아닌 유일한 값 — plain 은 성공했지만 READY 필수 필드를 못 채워 승격된 경우. */
    private static final String CATEGORY_INCOMPLETE_SNAPSHOT = "INCOMPLETE_SNAPSHOT";
    /** 로그 전용 — 이 경로는 escalation 카운터에 세지 않는다({@link #revealOriginalPrice}). */
    private static final String CATEGORY_ORIGINAL_PRICE_HIDDEN = "ORIGINAL_PRICE_HIDDEN";

    /** 필드의 {@code @Qualifier} 는 lombok.config 의 copyableAnnotations 가 생성자 파라미터로 복사한다. */
    @Qualifier(LinkExtractionStrategy.PLAIN)
    private final LinkExtractionStrategy plain;
    @Qualifier(LinkExtractionStrategy.HEADLESS)
    private final LinkExtractionStrategy headless;
    private final MeterRegistry meterRegistry;
    private final HeadlessExtractionProperties headlessProperties;
    private final MallRuleSource mallRuleSource;

    @Override
    public ProductSnapshot extract(
        ProductLink link,
        boolean authorized,
        String model,
        DeclaredIdentity identity,
        BlockedDomains blockedDomains
    ) {
        // 이 서비스의 운영 비상 차단. 꺼져 있으면 승격 자체가 없어 정적 fetch 결과가 그대로 나간다.
        if (!headlessProperties.enabled()) {
            try {
                return plain.extract(link, authorized, model, identity, blockedDomains);
            } catch (OriginalPriceHiddenException e) {
                return e.lastResort();
            } catch (RenderRequiredByRuleException e) {
                return e.withoutRender();
            }
        }

        // 입력 주소만으로 렌더가 필요한 몰임을 알면 버려질 정적 fetch 를 하지 않는다
        Optional<MallRule> renderFirst = mallRuleSource.current().renderFirst(link);
        if (renderFirst.isPresent()) {
            PageTrace.event("rule=" + renderFirst.get().id() + " fetch=render");
            log.info("extract rule={} fetch=render url={}", renderFirst.get().id(), link.safeLogString());
            return headless.extract(link, authorized, model, identity, blockedDomains);
        }

        ProductSnapshot plainSnapshot;
        try {
            plainSnapshot = plain.extract(link, authorized, model, identity, blockedDomains);
        } catch (OriginalPriceHiddenException e) {
            return revealOriginalPrice(e, link, authorized, model, identity, blockedDomains);
        } catch (RenderRequiredByRuleException e) {
            return renderForRule(e, link, authorized, model, identity, blockedDomains);
        } catch (RuntimeException e) {
            if (!shouldEscalate(e)) {
                throw e;
            }
            return escalateToHeadless(link, categoryOf(e), authorized, model, identity, blockedDomains);
        }
        if (plainSnapshot.missingReadyField()) {
            return completeWithRender(plainSnapshot, link, authorized, model, identity, blockedDomains);
        }
        return plainSnapshot;
    }

    /**
     * 부분값도 성공 응답이라(호출자에서 INCOMPLETE, TeamPiKi/core#944) 렌더가 기한 초과나 실패로 끝나면 받아 둔
     * 부분값으로 답한다. 계약 오류만 잡아 불변식 위반은 그대로 500 으로 드러낸다. plain 의 try 바깥에서 부르므로
     * headless 실패가 재승격으로 이어지지 않는다.
     */
    private ProductSnapshot completeWithRender(
        ProductSnapshot partial,
        ProductLink link,
        boolean authorized,
        String model,
        DeclaredIdentity identity,
        BlockedDomains blockedDomains
    ) {
        if (ExtractionDeadline.passed()) {
            PageTrace.event("escalate=headless outcome=skipped_deadline plainCategory=" + CATEGORY_INCOMPLETE_SNAPSHOT);
            log.info("extract escalate=headless outcome=skipped_deadline plainCategory={} url={}",
                CATEGORY_INCOMPLETE_SNAPSHOT, link.safeLogString());
            return partial;
        }
        try {
            return escalateToHeadless(link, CATEGORY_INCOMPLETE_SNAPSHOT, authorized, model, identity, blockedDomains);
        } catch (ExtractionException headlessFailure) {
            return partial;
        }
    }

    /**
     * 정적 문서를 받고서야 렌더 지정 규칙의 대상임을 안 경우다(단축링크, marker 규칙). escalation 카운터에는 세지
     * 않는다 — 그 카운터는 plain 이 못 끝낸 요청의 구제율인데 이 요청은 규칙이 고른 경로다. 렌더가 실패하면 받아 둔
     * 정적 문서로 끝낸다.
     */
    private ProductSnapshot renderForRule(
        RenderRequiredByRuleException required,
        ProductLink link,
        boolean authorized,
        String model,
        DeclaredIdentity identity,
        BlockedDomains blockedDomains
    ) {
        // 필수 승격과 달리 정적 문서로 답할 수 있어, 기한이 지났으면 렌더를 새로 시작하지 않는다
        if (ExtractionDeadline.passed()) {
            return required.withoutRender();
        }
        PageTrace.event("rule=" + required.ruleId() + " fetch=render after=plain");
        log.info("extract rule={} fetch=render after=plain url={}", required.ruleId(), link.safeLogString());
        try {
            return headless.extract(link, authorized, model, identity, blockedDomains);
        } catch (RuntimeException headlessFailure) {
            PageTrace.event("rule=" + required.ruleId() + " fetch=render outcome=failed");
            log.info(
                "extract rule={} fetch=render outcome=failed headlessCause={} url={}",
                required.ruleId(),
                headlessFailure instanceof ExtractionException coded
                    ? coded.code().name()
                    : headlessFailure.getClass().getSimpleName(),
                link.safeLogString()
            );
            return required.withoutRender();
        }
    }

    /**
     * plain 으로 못 끝내(차단 또는 불완전 결과) headless 로 넘긴다. 결과를 outcome 으로 집계하되 "무엇이 escalate
     * 됐나"를 category(fetch 실패 코드명 또는 INCOMPLETE_SNAPSHOT)로 쪼갠다 — 무조건 폴백이라 낭비(특히 일시
     * 오류를 헤드리스로 보냈는데 실패)가 생기므로, 그 비율을 category 별로 봐서 후속 per-host 튜닝의 근거로
     * 삼는다(메트릭=추세, host 로그=원장). headless 예외는 기록 뒤 그대로 던지고, 부분값을 쥔 호출부만 그 부분값으로 답한다.
     *
     * <p>라벨 키 집합 {@code outcome, category} 는 이 카운터의 모든 발행 경로에서 동일해야 한다.
     * outcome=success 는 "요청을 살렸다"(완전한 READY snapshot 확보)다 — 판정 규칙은
     * {@link #outcomeOf(ProductSnapshot)} 참조.
     */
    private ProductSnapshot escalateToHeadless(
        ProductLink link,
        String category,
        boolean authorized,
        String model,
        DeclaredIdentity identity,
        BlockedDomains blockedDomains
    ) {
        Objects.requireNonNull(category, "category");
        ExtractionDeadline.requireNotPassed("headless");
        PageTrace.event("escalate=headless plainCategory=" + category);
        log.info("extract escalate=headless plainCategory={} url={}", category, link.safeLogString());
        try {
            ProductSnapshot snapshot = headless.extract(link, authorized, model, identity, blockedDomains);
            escalationCounter(outcomeOf(snapshot), category).increment();
            PageTrace.event("escalate=headless outcome=" + outcomeOf(snapshot));
            return snapshot;
        } catch (Throwable headlessFailure) {
            // Exception 이 아니라 Throwable 을 잡는다: headless 구현이 미구현 오류나 OOM 등 Error 로 실패해도
            // outcome=failed 집계가 빠지지 않게. 여기선 기록만 하고 그대로 rethrow 하므로(swallow 아님) Error 의미는 보존된다.
            escalationCounter(OUTCOME_FAILED, category).increment();
            PageTrace.event("escalate=headless outcome=failed");
            // info 인 이유: 이 실패는 상위의 파싱 실패 알림이나 부분값(INCOMPLETE)으로 호출자에게 드러나므로, warn 을 더하면 같은 일이 두 번 울린다.
            log.info(
                "extract escalate=headless outcome=failed plainCategory={} headlessCause={} url={}",
                category,
                headlessFailure.getClass().getSimpleName(),
                link.safeLogString()
            );
            throw headlessFailure;
        }
    }

    /**
     * 렌더 결과에서 정가만 가져온다 — 판매가가 plain 과 다르면 다른 옵션의 가격 쌍일 수 있어 버린다. 이름·이미지·
     * 판매가·출처는 이미 성공한 plain 것을 유지한다. 렌더가 같은 판매가로 끝났으면 그쪽 파이프라인이 정가 LLM 까지
     * 물은 것이라 거기서 멈추고, 그 밖에는 plain 문서로 마지막 수단을 쓴다. escalation 카운터에는 세지 않는다:
     * 그 카운터의 outcome 은 "요청을 살렸는가" 인데 이 요청은 이미 살아 있다.
     */
    private ProductSnapshot revealOriginalPrice(
        OriginalPriceHiddenException hidden,
        ProductLink link,
        boolean authorized,
        String model,
        DeclaredIdentity identity,
        BlockedDomains blockedDomains
    ) {
        ProductSnapshot plainSnapshot = hidden.plainSnapshot();
        if (!fitsRemainingBudget()) {
            PageTrace.event("escalate=headless outcome=skipped_deadline plainCategory=" + CATEGORY_ORIGINAL_PRICE_HIDDEN);
            log.info("extract escalate=headless outcome=skipped_deadline plainCategory={} url={}",
                CATEGORY_ORIGINAL_PRICE_HIDDEN, link.safeLogString());
            return hidden.lastResort();
        }
        PageTrace.event("escalate=headless plainCategory=" + CATEGORY_ORIGINAL_PRICE_HIDDEN);
        log.info("extract escalate=headless plainCategory={} url={}", CATEGORY_ORIGINAL_PRICE_HIDDEN, link.safeLogString());
        ProductSnapshot rendered;
        try {
            rendered = headless.extract(link, authorized, model, identity, blockedDomains);
        } catch (RuntimeException headlessFailure) {
            PageTrace.event("escalate=headless outcome=failed plainCategory=" + CATEGORY_ORIGINAL_PRICE_HIDDEN);
            log.info(
                "extract escalate=headless outcome=failed plainCategory={} headlessCause={} url={}",
                CATEGORY_ORIGINAL_PRICE_HIDDEN,
                headlessFailure instanceof ExtractionException coded
                    ? coded.code().name()
                    : headlessFailure.getClass().getSimpleName(),
                link.safeLogString()
            );
            return hidden.lastResort();
        }
        boolean samePrice = Objects.equals(rendered.currentPrice(), plainSnapshot.currentPrice());
        ProductSnapshot revealed = samePrice ? plainSnapshot.withOriginalPrice(rendered.originalPrice()) : plainSnapshot;
        String outcome = revealedOutcome(rendered, samePrice, revealed);
        PageTrace.event("escalate=headless outcome=" + outcome + " plainCategory=" + CATEGORY_ORIGINAL_PRICE_HIDDEN);
        log.info(
            "extract escalate=headless outcome={} plainCategory={} discounted={} url={}",
            outcome,
            CATEGORY_ORIGINAL_PRICE_HIDDEN,
            revealed.originalPrice() != null && revealed.originalPrice() > revealed.currentPrice(),
            link.safeLogString()
        );
        return samePrice ? revealed : hidden.lastResort();
    }

    /**
     * 다른 승격은 기한이 남아 있기만 하면 시작하지만, 이 승격은 완성된 응답을 쥐고 있다. 렌더와 렌더 뒤
     * 정가 LLM 의 최악 합이 남은 시간에 안 들어가면 시작하지 않는다. 넘치면 성공이던 요청이 일시 실패가 된다.
     */
    private boolean fitsRemainingBudget() {
        OptionalLong remaining = ExtractionDeadline.remainingMillis();
        if (remaining.isEmpty()) {
            return true;
        }
        long worstMillis = headlessProperties.connectTimeout().plus(headlessProperties.readTimeout()).toMillis()
            + GeminiHttpClient.READ_TIMEOUT_MS;
        return remaining.getAsLong() >= worstMillis;
    }

    private static String revealedOutcome(ProductSnapshot rendered, boolean samePrice, ProductSnapshot revealed) {
        if (rendered.missingReadyField()) {
            return "rendered_incomplete";
        }
        if (!samePrice) {
            return "price_mismatch";
        }
        return revealed.originalPrice() == null ? "unchanged" : "revealed";
    }

    private Counter escalationCounter(String outcome, String category) {
        return meterRegistry.counter(ESCALATION_METRIC, TAG_OUTCOME, outcome, TAG_CATEGORY, category);
    }

    /**
     * headless 결과의 성공 판정. 예외 없이 반환됐어도 READY 필수 필드가 비면 부분값(호출자에서 INCOMPLETE)이다.
     * 그걸 success 로 세면 구제 성공률(escalation)·직행 성공률(headless_first)이 실제보다 부푼다.
     * outcome 은 예외 여부가 아니라 "요청을 살렸는가"를 센다.
     */
    private String outcomeOf(ProductSnapshot snapshot) {
        return snapshot.missingReadyField() ? OUTCOME_FAILED : OUTCOME_SUCCESS;
    }

    /**
     * plain 실패를 headless 로 넘길지 판정한다. 어떤 실패가 넘길 수 있는지는 {@code PageFetchException.escalatable}
     * 이 단일 진실이다. 우리가 SSRF 로 막은 host 를 헤드리스로 다시 겨누는 것은 recall 문제가 아니라 SSRF
     * 취약점이므로, 그 경로는 escalatable 이 아니어서 절대 여기로 오지 않는다.
     */
    private boolean shouldEscalate(Throwable e) {
        return e instanceof PageFetchException pageFetchException && pageFetchException.escalatable();
    }

    private String categoryOf(Throwable plainFailure) {
        if (plainFailure instanceof PageFetchException pageFetchException) {
            return pageFetchException.code().name();
        }
        return CATEGORY_UNKNOWN;
    }
}
