package com.fongmi.android.tv.webdav;

import org.junit.Test;
import java.lang.reflect.Method;
import java.util.Collections;
import static org.junit.Assert.*;

public class WebDavDiagnosticTest {
    @Test public void statusRangeAndCauseChainAreBounded() {
        for (int invalid : new int[]{-1,0,99,600,999}) {
            assertEquals(0,new WebDavDiagnostic(WebDavDiagnostic.Stage.UNKNOWN,WebDavDiagnostic.Reason.HTTP,invalid,WebDavDiagnostic.Etag.NOT_CHECKED).httpStatus);
        }
        WebDavDiagnostic diagnostic=new WebDavDiagnostic(WebDavDiagnostic.Stage.PUBLISH_INDEX,WebDavDiagnostic.Reason.HTTP,412,WebDavDiagnostic.Etag.STRONG);
        assertSame(diagnostic,WebDavDiagnostic.from(new Exception(new WebDavDiagnostic.Failure(diagnostic))));
        Exception first=new Exception(),second=new Exception(first); first.initCause(second);
        assertNull(WebDavDiagnostic.from(first));
        assertNull(WebDavDiagnostic.from(new Exception("private raw URL")));
    }

    @Test public void interruptedRunDoesNotClaimConfirmedZeroCounts() throws Exception {
        Class<?> diagnostic = Class.forName("com.fongmi.android.tv.webdav.WebDavDiagnostic");
        Method failed = WebDavRunResult.class.getMethod("failed", String.class, diagnostic);
        WebDavRunResult result = (WebDavRunResult) failed.invoke(null, "server", null);
        assertFalse(WebDavRunResult.class.getField("countsConfirmed").getBoolean(result));
        assertFalse(result.success);
        assertEquals("server", result.message);
    }

    @Test public void normalAndPartialResultsKeepConfirmedCounts() throws Exception {
        WebDavRunResult result = new WebDavRunResult(false, 421, 0, 0, Collections.emptyList(),
                Collections.singletonList("spider: absent source; deletion inference disabled"),
                "WebDAV sync completed with warnings");
        assertTrue(WebDavRunResult.class.getField("countsConfirmed").getBoolean(result));
        assertEquals(421, result.uploaded);
    }
}
