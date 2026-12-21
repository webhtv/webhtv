package com.fongmi.android.tv.server;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LanClientHeadersTest {

    @Test
    public void identityAndCredentialAreBothSentWhenPaired() {
        Map<String, String> headers = LanClientHeaders.of("phone-a", "credential-a");
        assertEquals("phone-a", headers.get(LanActionGate.HEADER_DEVICE));
        assertEquals("credential-a", headers.get(LanActionGate.HEADER_CREDENTIAL));
        assertEquals(2, headers.size());
    }

    @Test
    public void anUnpairedDeviceStillIdentifiesItselfSoTheTargetCanRefuseClearly() {
        Map<String, String> headers = LanClientHeaders.of("phone-a", "");
        assertEquals("phone-a", headers.get(LanActionGate.HEADER_DEVICE));
        assertFalse(headers.containsKey(LanActionGate.HEADER_CREDENTIAL));
    }

    @Test
    public void withoutADeviceIdNothingIsSent() {
        assertTrue(LanClientHeaders.of("", "credential-a").isEmpty());
        assertTrue(LanClientHeaders.of(null, "credential-a").isEmpty());
        assertTrue(LanClientHeaders.of("   ", "credential-a").isEmpty());
    }

    @Test
    public void valuesAreTrimmed() {
        Map<String, String> headers = LanClientHeaders.of(" phone-a ", " credential-a ");
        assertEquals("phone-a", headers.get(LanActionGate.HEADER_DEVICE));
        assertEquals("credential-a", headers.get(LanActionGate.HEADER_CREDENTIAL));
    }

    @Test
    public void deviceNameStaysAsciiAndDecodesBackOnTheReceiver() {
        String encoded = LanClientHeaders.encodeName("小米电视 4A");
        assertFalse(encoded.isEmpty());
        for (char c : encoded.toCharArray()) assertTrue("header values must stay ASCII: " + c, c < 0x80);
        assertEquals("小米电视 4A", LanActionGate.deviceName(Map.of(LanActionGate.HEADER_DEVICE_NAME, encoded)));
    }

    @Test
    public void aMissingOrBrokenNameReadsAsEmptyInsteadOfBreakingAuthorization() {
        assertEquals("", LanActionGate.deviceName(Map.of()));
        assertEquals("", LanActionGate.deviceName(Map.of(LanActionGate.HEADER_DEVICE_NAME, "%zz")));
    }
}
