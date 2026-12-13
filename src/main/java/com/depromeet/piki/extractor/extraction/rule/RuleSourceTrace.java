package com.depromeet.piki.extractor.extraction.rule;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 요청 하나에서 추출에 쓴 문서의 규칙이 값을 읽은 자리 id 를 모은다(TeamPiKi/infra contracts/extraction-api.md 7절).
 * 묶이지 않은 호출(시험 추출·단위 테스트)에서는 아무것도 하지 않는다.
 *
 * <p>값을 반환 타입으로 실어 나르지 않는 이유는 {@code PageTrace} 와 같다.
 */
public final class RuleSourceTrace {

    private static final ScopedValue<Set<String>> CURRENT = ScopedValue.newInstance();

    private RuleSourceTrace() {
    }

    /** @param ruleSourceIds 계약의 rule_source_ids 표기. 없으면 빈 문자열. */
    public record Traced<T>(T value, String ruleSourceIds) {
    }

    public static <T> Traced<T> collecting(Supplier<T> body) {
        Set<String> ids = new LinkedHashSet<>();
        T value = ScopedValue.where(CURRENT, ids).call(body::get);
        return new Traced<>(value, String.join(" ", ids));
    }

    /**
     * 추출에 쓴 문서마다 부른다. 정적 문서와 렌더한 문서를 둘 다 읽은 요청은 두 문서의 자리를 합친다. 결과의 값이
     * 어느 문서에서 왔는지는 경로마다 다르지만, 기록이 답하려는 것은 "이 자리가 아직 실제 페이지에서 값을 찾는가" 다.
     */
    public static void documentUsed(List<String> sourceIds) {
        if (CURRENT.isBound()) {
            CURRENT.get().addAll(sourceIds);
        }
    }
}
