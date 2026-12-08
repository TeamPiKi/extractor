package com.depromeet.piki.extractor.extraction.archive;

/** 보관소 경계. 실패는 던져도 되고, 부르는 쪽이 로그만 남긴다. */
public interface PageArchiveWriter {

    void put(String bucket, String key, byte[] bytes, String contentType);
}
