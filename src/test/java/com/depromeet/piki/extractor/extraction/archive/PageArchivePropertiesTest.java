package com.depromeet.piki.extractor.extraction.archive;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PageArchivePropertiesTest {

    @Test
    @DisplayName("버킷이 있을 때 지정한 스트림의 요청만 보관한다")
    void archivesOnlyConfiguredSource() {
        PageArchiveProperties properties = new PageArchiveProperties("pages-bucket", "prod");

        assertTrue(properties.archives("prod"));
        assertFalse(properties.archives("dev"));
    }

    @Test
    @DisplayName("버킷이 비면 어떤 요청도 보관하지 않는다")
    void blankBucketTurnsOff() {
        assertFalse(new PageArchiveProperties("", "prod").archives("prod"));
    }
}
