package com.depromeet.piki.extractor.extraction.archive;

import java.time.Clock;
import java.util.concurrent.Semaphore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 추출이 본 페이지를 S3 에 남긴다. ops 루틴이 정가를 못 읽은 건의 실제 페이지를 보고 몰별 규칙 초안을 쓰는 재료다
 * (TeamPiKi/extractor#174). 추출 결과와 무관한 부가 작업이라 실패하거나 밀리면 그 건은 버린다.
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class PageArchive {

    /** S3 가 느려질 때 기다리는 업로드가 페이지를 쥔 채 쌓여 힙을 채우지 않게 한다. */
    private static final int MAX_IN_FLIGHT = 2;

    private final PageArchiveProperties properties;
    private final PageArchiveWriter writer;
    private final ObjectMapper objectMapper;
    private final Clock clock = Clock.systemUTC();
    private final Semaphore inFlight = new Semaphore(MAX_IN_FLIGHT);

    public boolean archives(String streamSource) {
        return properties.archives(streamSource);
    }

    /** 결과 쓰기를 늦추지 않게 별도 스레드에서 올린다. */
    public void store(PageRecording recording, PageOutcome outcome) {
        if (recording.empty()) {
            return;
        }
        if (!inFlight.tryAcquire()) {
            log.info("page archive skipped reason=busy");
            return;
        }
        Thread.ofVirtual().name("page-archive").start(() -> {
            try {
                write(recording, outcome);
            } finally {
                inFlight.release();
            }
        });
    }

    private void write(PageRecording recording, PageOutcome outcome) {
        try {
            ArchivedPage page = ArchivedPage.of(recording, outcome, clock.instant(), objectMapper);
            for (ArchivedPage.StoredObject object : page.objects()) {
                writer.put(properties.bucket(), object.key(), object.bytes(), object.contentType());
            }
            // ops 루틴은 버킷을 훑지 않고 이 줄로 조사할 폴더를 찾는다
            log.info(
                "page archived folder={} outcome={} originalPriceStatus={}",
                page.folder(),
                page.outcome(),
                page.originalPriceStatus()
            );
        } catch (RuntimeException e) {
            log.warn("page archive failed cause={}", e.toString());
        }
    }
}
