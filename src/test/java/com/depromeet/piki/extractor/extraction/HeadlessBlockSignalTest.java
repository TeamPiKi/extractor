package com.depromeet.piki.extractor.extraction;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HeadlessBlockSignalTest {

    private static final String BLOCK_PAGE = "<title>Attention Required! | Cloudflare</title>";

    @Test
    @DisplayName("같은 403 과 같은 제목이라도 챌린지 헤더 유무로 거절과 챌린지가 갈린다")
    void challengeHeaderSeparatesChallengeFromBlock() {
        assertEquals(
            "status=403 cloudflareChallenge=false titleMarker=\"attention required\" retryAfter=\"\"",
            HeadlessBlockSignal.describe(403, Map.of(), Jsoup.parse(BLOCK_PAGE))
        );
        assertEquals(
            "status=403 cloudflareChallenge=true titleMarker=\"attention required\" retryAfter=\"\"",
            HeadlessBlockSignal.describe(403, Map.of("cf-mitigated", "challenge"), Jsoup.parse(BLOCK_PAGE))
        );
    }

    @Test
    @DisplayName("모르는 제목은 원문을 싣지 않는다")
    void unknownTitleIsNotCopied() {
        assertEquals(
            "status=403 cloudflareChallenge=false titleMarker=\"\" retryAfter=\"\"",
            HeadlessBlockSignal.describe(403, Map.of(), Jsoup.parse("<title>홍길동님의 주문</title>"))
        );
    }

    @Test
    @DisplayName("재시도 시각은 초와 날짜 모양만 싣는다")
    void retryAfterKeepsOnlyKnownShapes() {
        assertEquals("60", retryAfterOf("60"));
        assertEquals("Wed, 21 Oct 2026 07:28:00 GMT", retryAfterOf("Wed, 21 Oct 2026 07:28:00 GMT"));
        assertEquals("", retryAfterOf("60\" url=\"https://evil.example"));
    }

    private static String retryAfterOf(String header) {
        String signal = HeadlessBlockSignal.describe(429, Map.of("retry-after", header), Jsoup.parse(""));
        return signal.substring(signal.indexOf("retryAfter=\"") + "retryAfter=\"".length(), signal.length() - 1);
    }
}
