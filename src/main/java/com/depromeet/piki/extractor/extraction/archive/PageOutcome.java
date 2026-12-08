package com.depromeet.piki.extractor.extraction.archive;

import com.depromeet.piki.extractor.common.exception.ExtractionErrorCode;
import com.depromeet.piki.extractor.domain.ProductSnapshot;
import java.util.Objects;

/** 호출자에게 돌려준 결과. 응답 경계에서 실패로 닫힌 결과는 값 없이 code 만 남긴다. */
public sealed interface PageOutcome {

    record Ready(ProductSnapshot snapshot) implements PageOutcome {
        public Ready {
            Objects.requireNonNull(snapshot, "snapshot");
        }
    }

    record Failed(ExtractionErrorCode code) implements PageOutcome {
        public Failed {
            Objects.requireNonNull(code, "code");
        }
    }

    static PageOutcome ready(ProductSnapshot snapshot) {
        return new Ready(snapshot);
    }

    static PageOutcome failed(ExtractionErrorCode code) {
        return new Failed(code);
    }
}
