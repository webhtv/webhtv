package com.fongmi.android.tv.webdav;

import android.app.Application;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, application=Application.class)
public class WebDavSyncManagerTest {
    @Test public void failureRetainsTypedDiagnosticAndMarksCountsUnknown() throws Exception {
        WebDavDiagnostic diagnostic=new WebDavDiagnostic(WebDavDiagnostic.Stage.PUBLISH_INDEX,WebDavDiagnostic.Reason.HTTP,405,WebDavDiagnostic.Etag.NOT_CHECKED);
        WebDavDiagnostic.Failure failure=new WebDavDiagnostic.Failure(diagnostic);
        Method convert=WebDavSyncManager.class.getDeclaredMethod("failure",Exception.class); convert.setAccessible(true);
        WebDavRunResult result=(WebDavRunResult)convert.invoke(null,failure);
        assertSame(diagnostic,result.diagnostic); assertFalse(result.countsConfirmed);
        assertEquals("http",result.message); assertFalse(failure.getMessage().contains("private"));
    }

    @Test public void cancellationAfterQueuedResultCannotClaimZeroActivity() throws Exception {
        Init.set(RuntimeEnvironment.getApplication());
        Prefers.getPrefers().edit().clear().commit();
        WebDavSyncManager manager=WebDavSyncManager.get(); manager.cancel();
        Field foreground=WebDavSyncManager.class.getDeclaredField("foreground"); foreground.setAccessible(true); foreground.set(manager,true);
        AtomicInteger calls=new AtomicInteger();
        Method complete=WebDavSyncManager.class.getDeclaredMethod("complete",WebDavSyncManager.Callback.class,WebDavRunResult.class); complete.setAccessible(true);
        WebDavRunResult result=new WebDavRunResult(true,7,0,0,Collections.emptyList(),Collections.emptyList(),"safe");
        complete.invoke(manager,(WebDavSyncManager.Callback)terminal->{
            assertEquals("cancelled",terminal.message); assertFalse(terminal.success); assertFalse(terminal.countsConfirmed);
            calls.incrementAndGet();
        },result);
        manager.cancel(); ShadowLooper.shadowMainLooper().idle(); assertEquals(1,calls.get());
    }
}
