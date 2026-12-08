package com.depromeet.piki.extractor.extraction.archive;

import com.depromeet.piki.extractor.domain.ProductLink;
import com.depromeet.piki.extractor.domain.ProductSnapshot;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import tools.jackson.databind.ObjectMapper;

/**
 * 보관할 객체들. 폴더는 {@code pages/<최종 host>/<최종 주소 해시>/<저장 시각>/} 이고, 같은 상품을 여러 번 담으면 한 해시
 * 아래 시각별로 쌓인다. 사용자·위시와 묶는 값(요청 번호)은 넣지 않는다. 주소는 로그와 같은 이유로 query 를 뺀
 * {@link ProductLink#safeLogString()} 만 쓴다.
 *
 * @param folder 세 객체가 공유하는 접두사. 끝이 {@code /} 다.
 */
record ArchivedPage(String folder, String outcome, String originalPriceStatus, List<StoredObject> objects) {

    static final String PLAIN = "plain.html.gz";
    static final String RENDERED = "rendered.html.gz";
    static final String META = "meta.json";

    private static final String GZIP = "application/gzip";
    private static final String JSON = "application/json";
    private static final int HASH_HEX_CHARS = 16;
    private static final DateTimeFormatter STAMP =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS'Z'").withZone(ZoneOffset.UTC);

    record StoredObject(String key, byte[] bytes, String contentType) {
    }

    static ArchivedPage of(PageRecording recording, PageOutcome outcome, Instant storedAt, ObjectMapper objectMapper) {
        ProductLink finalUrl = finalUrlOf(recording, outcome);
        String folder = folderOf(finalUrl, storedAt);
        List<StoredObject> objects = new ArrayList<>();
        recording.plain().ifPresent(plain -> objects.add(new StoredObject(folder + PLAIN, plain.gzippedHtml(), GZIP)));
        recording.rendered().ifPresent(rendered ->
            objects.add(new StoredObject(folder + RENDERED, gzip(rendered.html()), GZIP)));
        String outcomeName = switch (outcome) {
            case PageOutcome.Ready ready -> "ready";
            case PageOutcome.Failed failed -> failed.code().name();
        };
        String status = originalPriceStatus(recording, outcome);
        Map<String, Object> meta = meta(recording, outcome, finalUrl, storedAt, outcomeName, status);
        objects.add(new StoredObject(folder + META, objectMapper.writeValueAsBytes(meta), JSON));
        return new ArchivedPage(folder, outcomeName, status, List.copyOf(objects));
    }

    /** 결과가 있으면 값을 읽은 페이지가 그 결과의 finalUrl 이다. 렌더했어도 값은 정적 페이지에서 나왔을 수 있다. */
    private static ProductLink finalUrlOf(PageRecording recording, PageOutcome outcome) {
        if (outcome instanceof PageOutcome.Ready ready && ready.snapshot().finalUrl() != null) {
            return ready.snapshot().finalUrl();
        }
        return recording.rendered().map(PageRecording.RenderedPage::url)
            .or(() -> recording.plain().map(PageRecording.PlainPage::url))
            .orElseThrow(() -> new IllegalStateException("빈 기록은 보관하지 않는다"));
    }

    private static String folderOf(ProductLink finalUrl, Instant storedAt) {
        String host = finalUrl.value().getHost() == null ? "unknown" : finalUrl.value().getHost().toLowerCase(Locale.ROOT);
        String path = finalUrl.value().getRawPath() == null ? "" : finalUrl.value().getRawPath();
        return "pages/%s/%s/%s/".formatted(
            host, sha256(host + path).substring(0, HASH_HEX_CHARS), STAMP.format(storedAt));
    }

    private static Map<String, Object> meta(
        PageRecording recording,
        PageOutcome outcome,
        ProductLink finalUrl,
        Instant storedAt,
        String outcomeName,
        String status
    ) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("storedAt", storedAt.toString());
        meta.put("finalUrl", finalUrl.safeLogString());
        meta.put("plainUrl", recording.plain().map(plain -> plain.url().safeLogString()).orElse(null));
        meta.put("plainCharset", recording.plain().map(plain -> plain.charset().name()).orElse(null));
        meta.put("plainTruncated", recording.plain().map(PageRecording.PlainPage::truncated).orElse(false));
        meta.put("renderedUrl", recording.rendered().map(rendered -> rendered.url().safeLogString()).orElse(null));
        meta.put("renderedHop", recording.rendered().map(PageRecording.RenderedPage::hop).orElse(null));
        meta.put("outcome", outcomeName);
        ProductSnapshot snapshot = outcome instanceof PageOutcome.Ready ready ? ready.snapshot() : null;
        meta.put("method", snapshot == null || snapshot.method() == null ? null : snapshot.method().name());
        meta.put("currentPrice", snapshot == null ? null : snapshot.currentPrice());
        meta.put("originalPrice", snapshot == null ? null : snapshot.originalPrice());
        meta.put("originalPriceStatus", status);
        meta.put("events", recording.events());
        return meta;
    }

    /** missing 과 llm 이 몰별 규칙으로 메울 대상이다. */
    static String originalPriceStatus(PageRecording recording, PageOutcome outcome) {
        return switch (outcome) {
            case PageOutcome.Failed failed -> "none";
            case PageOutcome.Ready ready when ready.snapshot().originalPrice() == null -> "missing";
            case PageOutcome.Ready ready -> recording.originalPriceFromLlm() ? "llm" : "found";
        };
    }

    private static byte[] gzip(String html) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(new GZIPOutputStream(out), StandardCharsets.UTF_8)) {
            writer.write(html);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 은 모든 JVM 이 갖춘다", e);
        }
    }
}
