package com.depromeet.piki.extractor.extraction.archive;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.zip.GZIPOutputStream;

/**
 * 정적 fetch 는 본문을 문자열로 뜨지 않고 가지치며 파싱해서(PruningHtmlParser) 원문이 어디에도 남지 않는다. 파서에
 * 흘려보내는 바이트를 옆에서 압축해 둔다. 압축 전 원문을 쥐지 않아 보관이 쓰는 메모리가 페이지 크기보다 작다.
 */
public final class CopyingInputStream extends FilterInputStream {

    /** 상한을 넘긴 페이지는 앞부분만 남긴다. 규칙 초안에 필요한 상품 영역은 보통 앞에 있다. */
    static final int LIMIT_BYTES = 8 * 1024 * 1024;

    private final ByteArrayOutputStream compressed = new ByteArrayOutputStream();
    private final GZIPOutputStream gzip;
    private long copied;
    private boolean truncated;

    public CopyingInputStream(InputStream in) {
        super(in);
        try {
            gzip = new GZIPOutputStream(compressed);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public int read() throws IOException {
        int b = super.read();
        if (b >= 0) {
            keep(new byte[] {(byte) b}, 0, 1);
        }
        return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int n = super.read(buffer, offset, length);
        if (n > 0) {
            keep(buffer, offset, n);
        }
        return n;
    }

    /** 되감으면 같은 바이트를 두 번 복사한다. 되감기는 앞에 감는 BufferedInputStream 이 자기 버퍼로 한다. */
    @Override
    public boolean markSupported() {
        return false;
    }

    @Override
    public synchronized void mark(int readLimit) {
    }

    @Override
    public synchronized void reset() throws IOException {
        throw new IOException("mark/reset not supported");
    }

    /** 읽기를 마친 뒤 한 번만 부른다. */
    public byte[] gzipped() {
        try {
            gzip.finish();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return compressed.toByteArray();
    }

    public boolean truncated() {
        return truncated;
    }

    private void keep(byte[] buffer, int offset, int length) throws IOException {
        long room = LIMIT_BYTES - copied;
        int kept = (int) Math.max(0, Math.min(room, length));
        if (kept < length) {
            truncated = true;
        }
        gzip.write(buffer, offset, kept);
        copied += kept;
    }
}
