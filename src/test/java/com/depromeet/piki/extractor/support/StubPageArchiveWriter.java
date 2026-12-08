package com.depromeet.piki.extractor.support;

import com.depromeet.piki.extractor.extraction.archive.PageArchiveWriter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 보관은 별도 스레드에서 올라가서 받은 기록을 스레드 안전하게 모은다. */
public class StubPageArchiveWriter implements PageArchiveWriter {

    public record Put(String bucket, String key, byte[] bytes, String contentType) {
    }

    private final List<Put> puts = new CopyOnWriteArrayList<>();

    @Override
    public void put(String bucket, String key, byte[] bytes, String contentType) {
        puts.add(new Put(bucket, key, bytes, contentType));
    }

    public void reset() {
        puts.clear();
    }

    public List<Put> puts() {
        return List.copyOf(puts);
    }
}
