package com.depromeet.piki.extractor.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.depromeet.piki.contracts.extraction.v1.ExtractionMethod;
import com.depromeet.piki.contracts.extraction.v1.ExtractionResult;
import com.depromeet.piki.contracts.extraction.v1.ParseResult;
import com.google.protobuf.Descriptors.FieldDescriptor;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ParseRequestProcessorTest {

    @Test
    @DisplayName("모든 필드를 채운 HTTP 성공 응답은 스트림 결과에 같은 이름·같은 타입으로 빠짐없이 옮겨진다")
    void succeededCarriesEveryExtractionResultField() {
        ExtractionResult extracted = ExtractionResult.newBuilder()
            .setName("상품")
            .setImageUrl("https://cdn.example.com/p.png")
            .setCurrentPrice(39_000)
            .setCurrency("KRW")
            .setFinalUrl("https://shop.example.com/p/1")
            .setMethod(ExtractionMethod.STRUCTURED)
            .setOriginalPrice(49_000)
            .setRuleSourceIds("a1 b2")
            .build();

        Map<String, String> result = ParseRequestProcessor.succeeded(42, extracted);

        // HTTP 성공 응답의 필드가 늘었는데 위에서 채우지 않았거나 스트림 결과로 옮기지 않으면 여기서 깨진다.
        // 더 많은 둘은 requestId 와 code
        assertEquals(ExtractionResult.getDescriptor().getFields().size() + 2, result.size());
        for (FieldDescriptor field : ExtractionResult.getDescriptor().getFields()) {
            assertEquals(field.getType(), ParseResult.getDescriptor().findFieldByName(field.getName()).getType(), field.getName());
        }
        assertEquals("a1 b2", result.get("ruleSourceIds"));
    }
}
