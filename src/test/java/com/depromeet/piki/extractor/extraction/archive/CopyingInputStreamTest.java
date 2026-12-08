package com.depromeet.piki.extractor.extraction.archive;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CopyingInputStreamTest {

    private static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        new Random(7).nextBytes(bytes);
        return bytes;
    }

    private static byte[] gunzip(byte[] gzipped) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gzipped))) {
            return in.readAllBytes();
        }
    }

    @Test
    @DisplayName("앞부분을 엿보고 되감는 읽기에서도 원문을 한 번씩만 복사한다")
    void peekThenReadCopiesOnce() throws IOException {
        byte[] page = randomBytes(20_000);
        CopyingInputStream copying = new CopyingInputStream(new ByteArrayInputStream(page));
        BufferedInputStream buffered = new BufferedInputStream(copying);

        buffered.mark(4096);
        buffered.readNBytes(4096);
        buffered.reset();
        buffered.readAllBytes();

        assertArrayEquals(page, gunzip(copying.gzipped()));
        assertFalse(copying.truncated());
    }

    @Test
    @DisplayName("상한을 넘는 페이지는 앞부분만 남기고 잘렸다고 표시한다")
    void truncatesAtLimit() throws IOException {
        byte[] page = new byte[CopyingInputStream.LIMIT_BYTES + 10];
        CopyingInputStream copying = new CopyingInputStream(new ByteArrayInputStream(page));

        assertEquals(page.length, copying.readAllBytes().length);
        assertEquals(CopyingInputStream.LIMIT_BYTES, gunzip(copying.gzipped()).length);
        assertTrue(copying.truncated());
    }
}
