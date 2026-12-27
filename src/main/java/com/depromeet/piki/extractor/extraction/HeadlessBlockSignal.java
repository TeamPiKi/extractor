package com.depromeet.piki.extractor.extraction;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;

/**
 * 렌더된 홉이 차단·챌린지 페이지인가. 실제 브라우저도 챌린지 페이지를 받을 수 있다.
 * 후보를 거르는 게이트가 아니라, 아무것도 못 뽑았을 때 실패 코드를 가르는 분류기다 — 봇 방어는 어떤 status 로도
 * 위장하므로 status 하나로 recall 을 버리지 않는다.
 */
final class HeadlessBlockSignal {

    /** 490 은 네이버 캡차 커스텀 코드. */
    private static final Set<Integer> BLOCK_STATUSES = Set.of(401, 403, 405, 429, 490);
    /**
     * Cloudflare 가 챌린지 응답에만 붙이는 헤더. 없는 403 은 챌린지 없이 거절된 것이다.
     * https://developers.cloudflare.com/cloudflare-challenges/challenge-types/challenge-pages/detect-response/
     */
    private static final String CLOUDFLARE_HEADER = "cf-mitigated";
    private static final String RETRY_AFTER_HEADER = "retry-after";
    /** 초 또는 HTTP 날짜. 상대 서버가 정하는 값이라 이 모양이 아니면 로그에 옮기지 않는다. */
    private static final Pattern RETRY_AFTER = Pattern.compile("[A-Za-z0-9 ,:]{1,40}");
    private static final List<String> CHALLENGE_TITLE_MARKERS = List.of(
        "잠시만 기다", "보안 확인", "access denied", "pardon our", "are you a robot", "잠시 후 다시",
        "캡차", "captcha", "시스템오류", "just a moment", "checking your browser", "attention required"
    );

    private HeadlessBlockSignal() {
    }

    /** 문서 없이도 알 수 있는 신호 — 본문 없는 403·429 도 차단으로 센다. */
    static boolean isBlocked(int status, Map<String, String> headers) {
        return BLOCK_STATUSES.contains(status) || isCloudflareChallenge(headers);
    }

    static boolean isChallenge(Document document) {
        return challengeTitleMarker(document).isPresent();
    }

    /** 실패 로그용 요약. title 은 페이지 본문이라 원문 대신 일치한 문구만 싣는다. */
    static String describe(int status, Map<String, String> headers, Document document) {
        return "status=%d cloudflareChallenge=%s titleMarker=\"%s\" retryAfter=\"%s\"".formatted(
            status,
            isCloudflareChallenge(headers),
            challengeTitleMarker(document).orElse(""),
            retryAfter(headers)
        );
    }

    private static boolean isCloudflareChallenge(Map<String, String> headers) {
        return "challenge".equalsIgnoreCase(headers.get(CLOUDFLARE_HEADER));
    }

    private static Optional<String> challengeTitleMarker(Document document) {
        String title = document.title().toLowerCase(Locale.ROOT);
        return CHALLENGE_TITLE_MARKERS.stream().filter(title::contains).findFirst();
    }

    private static String retryAfter(Map<String, String> headers) {
        String value = headers.getOrDefault(RETRY_AFTER_HEADER, "");
        return RETRY_AFTER.matcher(value).matches() ? value : "";
    }
}
