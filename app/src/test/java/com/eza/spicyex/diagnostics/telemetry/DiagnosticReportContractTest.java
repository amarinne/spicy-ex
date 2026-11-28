package com.eza.spicyex.diagnostics.telemetry;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DiagnosticReportContractTest {
    @Test
    public void aiFeaturesIsAFirstClassReportCategory() {
        assertTrue(DiagnosticReportContract.validCategory("ai_features"));
        assertFalse(DiagnosticReportContract.validCategory("ai"));
    }

    @Test
    public void reportIdUsesCrockfordEncodingOf128Bits() {
        byte[] bytes = new byte[16];
        bytes[15] = 1;
        String reportId = DiagnosticReportContract.reportIdFromBytes(bytes);
        assertEquals("R1-00000000000000000000000001", reportId);
        assertTrue(DiagnosticReportContract.validReportId(reportId));
        assertFalse(DiagnosticReportContract.validReportId("R1-0000000000000000000000000I"));
    }

    @Test
    public void utf8DescriptionBoundNeverSplitsCodePoint() {
        String value = "a🙂b";
        assertEquals("a🙂", DiagnosticReportContract.utf8Prefix(value, 5));
        assertEquals(5, DiagnosticReportContract.utf8Prefix(value, 5)
                .getBytes(StandardCharsets.UTF_8).length);
    }
}
