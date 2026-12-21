package com.fongmi.android.tv.webdav;
import java.lang.reflect.Method;
import org.junit.Test;
import static org.junit.Assert.*;

public class WebDavRuntimePolicyTest {
    private Object call(String name, Class<?>[] types, Object... args) throws Exception {
        Class<?> policy;
        try { policy = Class.forName("com.fongmi.android.tv.webdav.WebDavRuntimePolicy"); }
        catch (ClassNotFoundException absent) { throw new AssertionError("Foreground privacy policy is missing", absent); }
        Method method = policy.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(null, args);
    }
    @Test public void automaticRunNeedsForegroundOptInAndNoIncognito() throws Exception {
        Class<?>[] types = {boolean.class, boolean.class, boolean.class};
        assertEquals(true, call("automaticAllowed", types, true, true, false));
        assertEquals(false, call("automaticAllowed", types, false, true, false));
        assertEquals(false, call("automaticAllowed", types, true, false, false));
        assertEquals(false, call("automaticAllowed", types, true, true, true));
    }
    @Test public void throttleHasMinimumDebounceAndSixtySecondSpacing() throws Exception {
        Class<?>[] types = {long.class, long.class};
        assertEquals(3000L, call("delay", types, 100000L, 0L));
        assertEquals(59000L, call("delay", types, 101000L, 100000L));
        assertEquals(3000L, call("delay", types, 200000L, 100000L));
    }
    @Test public void failuresUseOnlyKnownSafeCategories() throws Exception {
        Class<?>[] signature={Exception.class};
        assertEquals("credentials",call("errorCode",signature,new java.io.IOException("Unsupported or failed WebDAV response (HTTP 401)")));
        assertEquals("passphrase",call("errorCode",signature,new java.io.IOException("Wrong passphrase or corrupted encrypted sync data")));
        assertEquals("server",call("errorCode",signature,new java.io.IOException("WebDAV requires a strong ETag")));
        assertEquals("network",call("errorCode",signature,new java.net.SocketTimeoutException("sensitive URL")));
        assertEquals("refresh",call("errorCode",signature,new java.io.IOException("Conflict versions changed. Sync again to refresh conflicts.")));
        assertEquals("cancelled",call("errorCode",signature,new java.io.InterruptedIOException("sensitive URL")));
        assertEquals("unknown",call("errorCode",signature,new IllegalArgumentException("sensitive body")));
    }
    @Test public void typedFailureKeepsHttpReasonWithoutDisclosingCause() throws Exception {
        WebDavDiagnostic diagnostic=new WebDavDiagnostic(WebDavDiagnostic.Stage.PUBLISH_INDEX,WebDavDiagnostic.Reason.HTTP,405,WebDavDiagnostic.Etag.NOT_CHECKED);
        WebDavDiagnostic.Failure failure=new WebDavDiagnostic.Failure(diagnostic);
        assertEquals("http",call("errorCode",new Class<?>[]{Exception.class},failure));
        assertFalse(failure.getMessage().contains("example.test"));
        assertFalse(failure.getMessage().contains("private"));
        assertNull(failure.getCause());
    }
    @Test public void missingIndexIsExplicitRecoveryNotNetworkOrGeneric404() {
        WebDavDiagnostic.Failure missing = new WebDavDiagnostic.Failure(new WebDavDiagnostic(
                WebDavDiagnostic.Stage.READ_INDEX, WebDavDiagnostic.Reason.MISSING_INDEX, 404,
                WebDavDiagnostic.Etag.NOT_CHECKED));
        assertEquals("missing_index", WebDavRuntimePolicy.errorCode(missing));
        WebDavDiagnostic.Failure http = new WebDavDiagnostic.Failure(new WebDavDiagnostic(
                WebDavDiagnostic.Stage.READ_INDEX, WebDavDiagnostic.Reason.HTTP, 404,
                WebDavDiagnostic.Etag.NOT_CHECKED));
        assertEquals("http", WebDavRuntimePolicy.errorCode(http));
        assertEquals("network", WebDavRuntimePolicy.errorCode(new java.net.SocketTimeoutException()));
        assertEquals("http", WebDavRuntimePolicy.errorCode(
                new java.io.IOException("Unsupported or failed WebDAV response (HTTP 404)")));
    }
    @Test public void namespaceChangesForAccountAndVaultWithoutDisclosingSecrets() throws Exception {
        Class<?>[] types = {String.class, String.class, String.class};
        String first=(String)call("namespace",types,"https://example.test/dav/","alice","secret one");
        assertEquals(64, first.length());
        assertFalse(first.contains("alice"));
        assertNotEquals(first,call("namespace",types,"https://example.test/dav/","bob","secret one"));
        assertNotEquals(first,call("namespace",types,"https://example.test/dav/","alice","secret two"));
    }

@Test public void unclassifiedIoFailureDoesNotClaimNetworkFailure() throws Exception {
        assertEquals("unknown", call("errorCode", new Class<?>[]{Exception.class},
                new java.io.IOException("private/path credential=secret")));
    }
}
