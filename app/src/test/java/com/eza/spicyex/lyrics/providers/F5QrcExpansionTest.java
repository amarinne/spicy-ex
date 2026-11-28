package com.eza.spicyex.lyrics.providers;

import com.eza.spicyex.lyrics.LyricResponseReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.DeflaterOutputStream;
import org.junit.Test;
import static org.junit.Assert.*;

public class F5QrcExpansionTest {
    private byte[] compress(int bytes) throws Exception {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DeflaterOutputStream out = new DeflaterOutputStream(compressed)) {
            byte[] block = new byte[4096];
            for (int left = bytes; left > 0; left -= Math.min(left, block.length)) {
                out.write(block, 0, Math.min(left, block.length));
            }
        }
        return compressed.toByteArray();
    }
    @Test public void rejectsCompressedExpansionBeyondBudget() throws Exception {
        try {
            QqQrcCodec.zlibInflate(compress(LyricResponseReader.LYRIC_BYTES + 1));
            fail("decoded QRC exceeded budget");
        } catch (IOException expected) {
            assertNotNull(expected.getMessage());
        }
    }
    @Test public void exactDecodedBoundaryIsComplete() throws Exception {
        assertEquals(LyricResponseReader.LYRIC_BYTES,
                QqQrcCodec.zlibInflate(compress(LyricResponseReader.LYRIC_BYTES)).length);
    }
    @Test public void incompleteCompressedPayloadCannotReturnPartialSuccess() throws Exception {
        byte[] valid = compress(4096);
        try {
            QqQrcCodec.zlibInflate(java.util.Arrays.copyOf(valid, valid.length - 3));
            fail("incomplete compressed stream accepted");
        } catch (IOException expected) {
            assertNotNull(expected.getMessage());
        }
    }
}
