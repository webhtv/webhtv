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
@org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
public class WebDavSyncManagerTest {
    @Test public void oldSettingsDatabaseAndPreferenceCallbacksCannotRearmAfterModeSwitch() throws Exception {
        for (int source=0; source<3; source++) {
            try (SchedulingFixture fixture=new SchedulingFixture()) {
                fixture.queue(source);
                fixture.switchToPlain();
                fixture.looper.idle();
                fixture.assertNoImmediateAutomatic();
                fixture.looper.idleFor(61, java.util.concurrent.TimeUnit.SECONDS);
                assertFalse(fixture.manager.isRunning());
                assertEquals(0L,field("lastRun").getLong(fixture.manager));
                fixture.queue(source);
                fixture.looper.idle();
                assertTrue(fixture.looper.getNextScheduledTaskTime().toMillis() <= android.os.SystemClock.uptimeMillis()+60000L);
            }
        }
    }
    @Test public void modeSwitchCancelsAlreadyQueuedAutomatic() throws Exception {
        try (SchedulingFixture fixture=new SchedulingFixture()) {
            fixture.schedule();
            Runnable stale=(Runnable)field("automatic").get(fixture.manager);
            assertTrue(fixture.looper.getNextScheduledTaskTime().toMillis() <= android.os.SystemClock.uptimeMillis()+60000L);
            fixture.switchToPlain();
            stale.run();
            fixture.looper.idle();
            fixture.assertNoImmediateAutomatic();
            fixture.looper.idleFor(61,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(0L,field("lastRun").getLong(fixture.manager));
        }
    }
    @Test public void staleCallbacksDoNotCancelNewValidAutomaticSchedule() throws Exception {
        for (int source=0; source<3; source++) {
            try (SchedulingFixture fixture=new SchedulingFixture()) {
                fixture.queue(source);
                fixture.switchToPlain();
                fixture.schedule();
                Runnable valid=(Runnable)field("automatic").get(fixture.manager);
                fixture.looper.idle();
                assertSame(valid,field("automatic").get(fixture.manager));
                assertTrue(fixture.looper.getNextScheduledTaskTime().toMillis() <= android.os.SystemClock.uptimeMillis()+60000L);
            }
        }
    }
    @Test @Config(shadows={RecoveryEngineShadow.class, RecoverySettingsShadow.class})
    public void recoveryMetadataFailureDoesNotTurnCommittedJournalIntoFailure() throws Exception {
        try (RecoveryFixture fixture=new RecoveryFixture()) {
            RecoverySettingsShadow.failMetadata=true;
            fixture.execute(); fixture.looper.idle();
            assertEquals(1,RecoverySettingsShadow.saves);
            assertTrue(RecoveryEngineShadow.committed);
            assertNotNull(fixture.result); assertTrue(fixture.result.success);
            assertEquals("recovery_metadata",fixture.result.message);
            assertEquals(7,fixture.result.uploaded); assertEquals(1,fixture.result.uploadedFiles);
        }
    }
    @Test @Config(shadows={RecoveryEngineShadow.class, RecoverySettingsShadow.class})
    public void recoveryCancelAfterCommitKeepsTruthfulSuccess() throws Exception {
        try (RecoveryFixture fixture=new RecoveryFixture()) {
            fixture.execute(); assertTrue(RecoveryEngineShadow.committed);
            fixture.manager.cancel(); fixture.looper.idle();
            assertNotNull(fixture.result); assertTrue(fixture.result.success);
        }
    }
    @Test @Config(shadows={RecoveryEngineShadow.class, RecoverySettingsShadow.class})
    public void recoveryCancellationBeforeCommitNeverSavesJournalOrSuccessTime() throws Exception {
        for (boolean background:new boolean[]{false,true}) try (RecoveryFixture fixture=new RecoveryFixture()) {
            RecoveryEngineShadow.beforeCommit=background ? fixture.manager::onBackground : fixture.manager::cancel;
            fixture.execute(); fixture.looper.idle();
            assertFalse(RecoveryEngineShadow.committed); assertEquals(0,RecoverySettingsShadow.saves);
            assertNotNull(fixture.result); assertFalse(fixture.result.success); assertEquals("cancelled",fixture.result.message);
        }
    }
    @Test @Config(shadows={RecoveryEngineShadow.class, RecoverySettingsShadow.class})
    public void recoveryBackgroundImmediatelyAfterCommitKeepsTruthfulSuccess() throws Exception {
        try (RecoveryFixture fixture=new RecoveryFixture()) {
            RecoveryEngineShadow.afterCommit=fixture.manager::onBackground;
            fixture.execute(); fixture.looper.idle();
            assertTrue(RecoveryEngineShadow.committed); assertNotNull(fixture.result); assertTrue(fixture.result.success);
        }
    }
    @org.robolectric.annotation.Implements(value=WebDavEngine.class,isInAndroidSdk=false)
    public static class RecoveryEngineShadow {
        static boolean committed;
        static Runnable beforeCommit, afterCommit;
        @org.robolectric.annotation.Implementation protected WebDavRunResult rebuild(java.util.Set<WebDavModule> modules, WebDavEngine.RecoveryCommit commit) throws Exception {
            if (beforeCommit != null) beforeCommit.run();
            commit.run(() -> committed=true);
            if (afterCommit != null) afterCommit.run();
            return new WebDavRunResult(true,7,0,0,Collections.emptyList(),Collections.emptyList(),"safe").withTransfers(1,2);
        }
    }
    @org.robolectric.annotation.Implements(value=WebDavSettings.class,isInAndroidSdk=false)
    public static class RecoverySettingsShadow {
        static WebDavSettings.Options options;
        static boolean failMetadata;
        static int saves;
        @org.robolectric.annotation.Implementation protected static WebDavSettings.Options get() { return options; }
        @org.robolectric.annotation.Implementation protected static String selectionEpoch() { return "recovery-test"; }
        @org.robolectric.annotation.Implementation protected static void markSuccess(WebDavSettings.Options expected) throws Exception {
            saves++; if (failMetadata) throw new java.io.IOException("synthetic metadata store failure");
        }
    }
    private static final class RecoveryFixture implements AutoCloseable {
        final WebDavSyncManager manager;
        final ShadowLooper looper=ShadowLooper.shadowMainLooper();
        WebDavRunResult result;
        RecoveryFixture() throws Exception {
            Init.set(RuntimeEnvironment.getApplication()); Prefers.getPrefers().edit().clear().commit(); looper.idle();
            java.lang.reflect.Constructor<WebDavSyncManager> constructor=WebDavSyncManager.class.getDeclaredConstructor();
            constructor.setAccessible(true); manager=constructor.newInstance(); field("foreground").setBoolean(manager,true);
            RecoverySettingsShadow.options=new WebDavSettings.Options("https://example.test/","user","","",false,false,false,java.util.EnumSet.of(WebDavModule.SETTINGS));
            RecoverySettingsShadow.failMetadata=false; RecoverySettingsShadow.saves=0; RecoveryEngineShadow.committed=false;
            RecoveryEngineShadow.beforeCommit=null; RecoveryEngineShadow.afterCommit=null;
            Class<?> aggregate=Class.forName(WebDavSyncManager.class.getName()+"$Aggregate");
            java.lang.reflect.Constructor<?> create=aggregate.getDeclaredConstructors()[0]; create.setAccessible(true);
            field("aggregate").set(manager,create.newInstance(manager,0L,false,0L));
            WebDavAdapter unused=new WebDavAdapter() {
                public WebDavSnapshot capture(java.util.Set<WebDavModule> modules) { throw new AssertionError("no real data access"); }
                public WebDavApplyResult apply(java.util.Map<String,WebDavItem> upserts,java.util.Set<String> deletes,WebDavSnapshot expected) { throw new AssertionError("no real data access"); }
            };
            field("engine").set(manager,new WebDavEngine(RuntimeEnvironment.getApplication().getCacheDir(),unused,new WebDavTransport("https://example.test/","","",false),new char[0],"recovery-test"));
            field("engineOptions").set(manager,RecoverySettingsShadow.options); field("engineEpoch").set(manager,"recovery-test");
            field("running").setBoolean(manager,true);
        }
        void execute() throws Exception {
            Method execute=WebDavSyncManager.class.getDeclaredMethod("execute",WebDavSettings.Options.class,java.util.Map.class,WebDavSyncManager.Callback.class,long.class,boolean.class,long.class,boolean.class);
            execute.setAccessible(true); execute.invoke(manager,RecoverySettingsShadow.options,Collections.emptyMap(),(WebDavSyncManager.Callback)value->result=value,0L,false,0L,true);
        }
        @Override public void close() { manager.onBackground(); looper.idle(); }
    }
    private static Field field(String name) throws Exception {
        Field field=WebDavSyncManager.class.getDeclaredField(name); field.setAccessible(true); return field;
    }
    private static final class SchedulingFixture implements AutoCloseable {
        final WebDavSyncManager manager;
        final ShadowLooper looper=ShadowLooper.shadowMainLooper();
        final Field cache=WebDavSettings.class.getDeclaredField("cached");
        final Object previous;
        SchedulingFixture() throws Exception {
            looper.pause(); Init.set(RuntimeEnvironment.getApplication());
            Prefers.getPrefers().edit().clear().commit(); looper.idle();
            java.lang.reflect.Constructor<WebDavSyncManager> constructor=WebDavSyncManager.class.getDeclaredConstructor();
            constructor.setAccessible(true); manager=constructor.newInstance();
            cache.setAccessible(true); previous=cache.get(null);
            cache.set(null,options(true)); field("foreground").setBoolean(manager,true);
        }
        WebDavSettings.Options options(boolean encrypted) {
            return new WebDavSettings.Options("https://example.test/", "user", "", "secret", false, true, encrypted, java.util.EnumSet.of(WebDavModule.CONFIG));
        }
        void queue(int source) throws Exception {
            if (source==0) manager.settingsChanged(false);
            else if (source==1) ((androidx.room.InvalidationTracker.Observer)field("database").get(manager)).onInvalidated(Collections.singleton("Config"));
            else ((android.content.SharedPreferences.OnSharedPreferenceChangeListener)field("preferences").get(manager)).onSharedPreferenceChanged(Prefers.getPrefers(),"synthetic-change");
        }
        void switchToPlain() throws Exception {
            manager.cancel(); cache.set(null,options(false)); manager.settingsChanged(true);
        }
        void schedule() throws Exception {
            Method schedule=WebDavSyncManager.class.getDeclaredMethod("schedule"); schedule.setAccessible(true); schedule.invoke(manager);
        }
        void assertNoImmediateAutomatic() {
            assertTrue(looper.getNextScheduledTaskTime().toMillis() > android.os.SystemClock.uptimeMillis()+60000L);
        }
        @Override public void close() throws Exception {
            manager.onBackground();
            ((android.os.Handler)field("main").get(manager)).removeCallbacksAndMessages(null);
            cache.set(null,previous);
        }
    }
    @Test public void modeChangeClearsPendingAutomaticPublication() throws Exception {
        WebDavSyncManager manager = WebDavSyncManager.get();
        Field dirty = WebDavSyncManager.class.getDeclaredField("pendingDirty"); dirty.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean pending = (java.util.concurrent.atomic.AtomicBoolean) dirty.get(manager);
        pending.set(true);
        manager.settingsChanged(true);
        assertFalse(pending.get());
    }
    @Test public void encryptedAndPlainModesUseDifferentLocalNamespaces() throws Exception {
        WebDavSettings.Options plain = new WebDavSettings.Options("https://example.test/", "user", "", "", false, false, false, java.util.EnumSet.allOf(WebDavModule.class));
        WebDavSettings.Options encrypted = new WebDavSettings.Options("https://example.test/", "user", "", "passphrase", false, false, true, java.util.EnumSet.allOf(WebDavModule.class));
        assertNotEquals(WebDavSyncManager.namespace(plain, "epoch"), WebDavSyncManager.namespace(encrypted, "epoch"));
    }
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
