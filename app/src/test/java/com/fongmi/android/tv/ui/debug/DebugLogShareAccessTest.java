package com.fongmi.android.tv.ui.debug;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class DebugLogShareAccessTest {
    @After public void tearDown() { DebugLogShareAccess.disable(); }

    @Test
    public void LANAccessRequiresExplicitRandomShortLivedGrantAndSupportsRevocation() {
        DebugLogShareAccess.disable();
        assertFalse(DebugLogShareAccess.isEnabled());
        String token = DebugLogShareAccess.enable();
        assertNotEquals("", token);
        assertTrue(DebugLogShareAccess.tokenValid(token, System.currentTimeMillis()));
        assertFalse(DebugLogShareAccess.tokenValid(token + "x", System.currentTimeMillis()));
        assertFalse(DebugLogShareAccess.tokenValid(token, System.currentTimeMillis() + DebugLogShareAccess.TTL_MS));
        DebugLogShareAccess.disable();
        assertFalse(DebugLogShareAccess.tokenValid(token, System.currentTimeMillis()));
    }

    @Test
    public void cookieIsHttpOnlyShortLivedAndRestrictsLoopbackBypass() {
        String token = DebugLogShareAccess.enable();
        String cookie = DebugLogShareAccess.setCookieHeader();
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("SameSite=Strict"));
        assertTrue(DebugLogShareAccess.hasValidCookie("other=x; " + cookie.split(";", 2)[0]));
        assertFalse(DebugLogShareAccess.hasValidCookie("webhtv_diag=wrong"));
        assertTrue(DebugLogShareAccess.isLoopbackAddress("127.0.0.1"));
        assertTrue(DebugLogShareAccess.isLoopbackAddress("::1"));
        assertFalse(DebugLogShareAccess.isLoopbackAddress("192.168.1.2"));
    }
}
