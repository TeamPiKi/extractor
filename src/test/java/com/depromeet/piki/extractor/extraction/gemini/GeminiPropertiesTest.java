package com.depromeet.piki.extractor.extraction.gemini;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 기본 Gemini 모델이 "다른 모델로 바뀌는" 회귀를 빌드 단계에서 차단하는 가드.
 *
 * <p>기본값 정책의 정본은 {@link GeminiProperties#DEFAULT_MODEL} 의 Javadoc 이다 — 리터럴이 그 한 곳뿐이라
 * 이 상수만 고정하면 운영·테스트 양쪽의 기본 모델이 함께 고정된다.
 */
class GeminiPropertiesTest {

    @Test
    @DisplayName("기본 모델은 gemini-3.1-flash-lite 로 고정된다")
    void defaultModelIsPinned() {
        assertEquals("gemini-3.1-flash-lite", GeminiProperties.DEFAULT_MODEL);
    }
}
