package com.depromeet.piki.extractor.extraction.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.depromeet.piki.extractor.common.exception.ExtractionErrorCode;
import com.depromeet.piki.extractor.domain.ExtractionMethod;
import com.depromeet.piki.extractor.domain.ProductLink;
import com.depromeet.piki.extractor.domain.ProductSnapshot;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ArchivedPageTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();
    private static final Instant STORED_AT = Instant.parse("2026-12-08T03:04:05.678Z");
    private static final ProductLink SHORT = ProductLink.parse("https://short.example.com/x");
    private static final ProductLink PRODUCT = ProductLink.parse("https://Shop.Example.com/p/1?share=abc");

    private static ProductSnapshot snapshot(ProductLink finalUrl, Integer originalPrice) {
        return new ProductSnapshot(finalUrl, "상품", "https://cdn.example.com/p.png", 39000, "KRW")
            .withOrigin(finalUrl, ExtractionMethod.STRUCTURED)
            .withOriginalPrice(originalPrice);
    }

    private static PageRecording.PlainPage plain(ProductLink url, String html) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(html.getBytes(StandardCharsets.UTF_8));
        }
        return new PageRecording.PlainPage(url, out.toByteArray(), StandardCharsets.UTF_8, false);
    }

    private static String gunzip(byte[] gzipped) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gzipped))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("결과의 최종 주소 host 와 해시 아래 시각 폴더에 세 파일을 둔다")
    void foldersByResultUrl() throws IOException {
        PageRecording recording = new PageRecording();
        recording.plain(plain(SHORT, "<html>셸</html>"));
        recording.rendered(new PageRecording.RenderedPage(PRODUCT, "<html>상품</html>", "2/2 dom"));

        ArchivedPage page = ArchivedPage.of(
            recording, PageOutcome.ready(snapshot(PRODUCT, 49000)), STORED_AT, MAPPER);

        assertTrue(page.folder().matches("pages/shop\\.example\\.com/[0-9a-f]{16}/20261208T030405678Z/"), page.folder());
        assertEquals(
            List.of(page.folder() + "plain.html.gz", page.folder() + "rendered.html.gz", page.folder() + "meta.json"),
            page.objects().stream().map(ArchivedPage.StoredObject::key).toList());
        assertEquals("<html>셸</html>", gunzip(page.objects().get(0).bytes()));
        assertEquals("<html>상품</html>", gunzip(page.objects().get(1).bytes()));
    }

    @Test
    @DisplayName("렌더했어도 값이 정적 페이지에서 나왔으면 정적 페이지 주소로 폴더를 가른다")
    void plainValuesWinOverRenderedUrl() throws IOException {
        ProductLink plainUrl = ProductLink.parse("https://plain.example.com/p/1");
        PageRecording recording = new PageRecording();
        recording.plain(plain(plainUrl, "<html>상품</html>"));
        recording.rendered(new PageRecording.RenderedPage(
            ProductLink.parse("https://other.example.com/x"), "<html>다른 옵션</html>", "1/1 dom"));

        ArchivedPage page = ArchivedPage.of(
            recording, PageOutcome.ready(snapshot(plainUrl, null)), STORED_AT, MAPPER);

        assertTrue(page.folder().startsWith("pages/plain.example.com/"), page.folder());
    }

    @Test
    @DisplayName("query 가 달라도 같은 상품 주소는 같은 해시 폴더에 모이고 meta 에 query 를 남기지 않는다")
    void queryIsDropped() throws IOException {
        PageRecording first = new PageRecording();
        first.plain(plain(PRODUCT, "a"));
        PageRecording second = new PageRecording();
        second.plain(plain(ProductLink.parse("https://shop.example.com/p/1?share=xyz"), "b"));

        ArchivedPage a = ArchivedPage.of(
            first, PageOutcome.failed(ExtractionErrorCode.NOT_PRODUCT_PAGE), STORED_AT, MAPPER);
        ArchivedPage b = ArchivedPage.of(
            second, PageOutcome.failed(ExtractionErrorCode.NOT_PRODUCT_PAGE), STORED_AT.plusSeconds(60), MAPPER);
        JsonNode meta = MAPPER.readTree(a.objects().getLast().bytes());

        assertEquals(a.folder().split("/")[2], b.folder().split("/")[2]);
        assertEquals("shop.example.com/p/1", meta.get("finalUrl").asString().toLowerCase());
        assertFalse(meta.toString().contains("share="));
    }

    @Test
    @DisplayName("meta 에 결과와 단계를 싣고 렌더하지 않은 건은 렌더 파일 없이 남긴다")
    void metaWithoutRender() throws IOException {
        PageRecording recording = new PageRecording();
        recording.plain(plain(PRODUCT, "<html></html>"));
        recording.event("via=structured");

        ArchivedPage page = ArchivedPage.of(
            recording, PageOutcome.ready(snapshot(PRODUCT, null)), STORED_AT, MAPPER);
        JsonNode meta = MAPPER.readTree(page.objects().getLast().bytes());

        assertEquals(2, page.objects().size());
        assertEquals("ready", meta.get("outcome").asString());
        assertEquals("STRUCTURED", meta.get("method").asString());
        assertEquals("missing", meta.get("originalPriceStatus").asString());
        assertEquals("UTF-8", meta.get("plainCharset").asString());
        assertTrue(meta.get("renderedUrl").isNull());
        assertEquals("via=structured", meta.get("events").get(0).asString());
        assertFalse(meta.has("requestId"));
    }

    @Test
    @DisplayName("정가 상태는 실패면 none, 정가가 없으면 missing, LLM 이 냈으면 llm, 그 밖은 found")
    void originalPriceStatus() {
        PageRecording deterministic = new PageRecording();
        PageRecording llm = new PageRecording();
        llm.markOriginalPriceFromLlm();

        assertEquals("none", ArchivedPage.originalPriceStatus(
            deterministic, PageOutcome.failed(ExtractionErrorCode.NOT_PRODUCT_PAGE)));
        assertEquals("missing", ArchivedPage.originalPriceStatus(llm, PageOutcome.ready(snapshot(PRODUCT, null))));
        assertEquals("llm", ArchivedPage.originalPriceStatus(llm, PageOutcome.ready(snapshot(PRODUCT, 49000))));
        assertEquals("found", ArchivedPage.originalPriceStatus(
            deterministic, PageOutcome.ready(snapshot(PRODUCT, 49000))));
    }
}
