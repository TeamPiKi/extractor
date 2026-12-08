package com.depromeet.piki.extractor.extraction.archive;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param bucket 비면 보관하지 않는다. 배포가 계정번호로 이름을 만들어 넣는다(버킷 정본은 infra/extractor/pages.tf).
 * @param source 보관할 스트림 이름. 규칙 초안의 재료라 시험 등록이 섞인 dev 는 넣지 않는다.
 */
@ConfigurationProperties(prefix = "product.extract.page-archive")
public record PageArchiveProperties(
    @DefaultValue("") String bucket,
    @DefaultValue("prod") String source
) {

    boolean archives(String streamSource) {
        return !bucket.isBlank() && source.equals(streamSource);
    }
}
