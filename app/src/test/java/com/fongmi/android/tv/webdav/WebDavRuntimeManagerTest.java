package com.fongmi.android.tv.webdav;
import android.app.Application;
import android.os.Looper;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.annotation.Config;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, application=Application.class)
public class WebDavRuntimeManagerTest {
    private WebDavSyncManager manager;
    private void set(String field,Object value) throws Exception { Field f=WebDavSyncManager.class.getDeclaredField(field); f.setAccessible(true); f.set(manager,value); }
    @Before public void setup() throws Exception {
        Init.set(RuntimeEnvironment.getApplication()); Prefers.getPrefers().edit().clear().commit();
        manager=WebDavSyncManager.get(); manager.cancel(); set("foreground",true); set("running",false);
        ShadowLooper.shadowMainLooper().idle();
    }
    @Test public void incognitoBlocksBeforeSettingsOrNetworkAndCallsMain() {
        Prefers.put("incognito",true); AtomicInteger calls=new AtomicInteger();
        manager.sync(result->{assertSame(Looper.getMainLooper(),Looper.myLooper()); assertFalse(result.success); calls.incrementAndGet();});
        ShadowLooper.shadowMainLooper().idle(); assertEquals(1,calls.get()); assertFalse(manager.isRunning());
    }
    @Test public void concurrentRequestDoesNotStartSecondFlight() throws Exception {
        set("running",true); AtomicInteger calls=new AtomicInteger();
        manager.sync(result->{assertFalse(result.success); calls.incrementAndGet();});
        ShadowLooper.shadowMainLooper().idle(); assertEquals(1,calls.get()); assertTrue(manager.isRunning()); set("running",false);
    }
    @Test public void cancelledGenerationDeliversTerminalWithoutQueuedSuccess() throws Exception {
        AtomicInteger calls=new AtomicInteger();
        Method complete=WebDavSyncManager.class.getDeclaredMethod("complete",WebDavSyncManager.Callback.class,WebDavRunResult.class); complete.setAccessible(true);
        WebDavRunResult result=new WebDavRunResult(true,7,0,0,Collections.emptyList(),Collections.emptyList(),"safe");
        complete.invoke(manager,(WebDavSyncManager.Callback)terminal->{
            assertEquals("cancelled",terminal.message); assertFalse(terminal.success); assertEquals(0,terminal.uploaded);
            calls.incrementAndGet();
        },result);
        manager.cancel(); ShadowLooper.shadowMainLooper().idle(); assertEquals(1,calls.get());
    }
    private Object field(String name) throws Exception {
        Field f=WebDavSyncManager.class.getDeclaredField(name); f.setAccessible(true); return f.get(manager);
    }
    private Object aggregate(boolean history) throws Exception {
        Class<?> type=Class.forName(WebDavSyncManager.class.getName()+"$Aggregate");
        java.lang.reflect.Constructor<?> ctor=type.getDeclaredConstructor(WebDavSyncManager.class,long.class,boolean.class,long.class);
        ctor.setAccessible(true);
        return ctor.newInstance(manager,field("generation"),history,((java.util.concurrent.atomic.AtomicLong)field("historyEpoch")).get());
    }
    private boolean allowed(Object aggregate) throws Exception {
        Method method=aggregate.getClass().getDeclaredMethod("allowed"); method.setAccessible(true); return (boolean)method.invoke(aggregate);
    }
    @Test public void historyGateDeniesImmediatelyAndLatchesWhileOtherModulesContinue() throws Exception {
        Object history=aggregate(true), other=aggregate(false);
        assertTrue(allowed(history)); assertTrue(allowed(other));
        Prefers.getPrefers().edit().putBoolean("viewing_record_sync_enabled",false).commit();
        assertFalse(allowed(history)); assertTrue(allowed(other));
        Prefers.getPrefers().edit().putBoolean("viewing_record_sync_enabled",true).commit();
        assertFalse(allowed(history)); assertTrue(allowed(other));
        assertTrue(allowed(aggregate(true)));
    }
    @Test public void historyRapidToggleInvalidatesEvenWithoutIntermediateGateCheck() throws Exception {
        Object history=aggregate(true), other=aggregate(false);
        android.content.SharedPreferences prefs=Prefers.getPrefers();
        android.content.SharedPreferences.OnSharedPreferenceChangeListener listener=(android.content.SharedPreferences.OnSharedPreferenceChangeListener)field("preferences");
        prefs.registerOnSharedPreferenceChangeListener(listener);
        try {
            prefs.edit().putBoolean("viewing_record_sync_enabled",false).commit();
            prefs.edit().putBoolean("viewing_record_sync_enabled",true).commit();
            assertFalse(allowed(history)); assertTrue(allowed(other));
        } finally { prefs.unregisterOnSharedPreferenceChangeListener(listener); }
    }
    @Test public void foregroundThenBackgroundBeforeLooperIdleCannotResurrectForeground() throws Exception {
        set("foreground",false);
        manager.onForeground();
        manager.onBackground();
        ShadowLooper looper=ShadowLooper.shadowMainLooper(); looper.idle();
        assertFalse((boolean)field("foreground")); assertFalse(manager.isRunning());
        assertEquals(0L,looper.getNextScheduledTaskTime().toMillis());
        assertNull(field("engine"));
    }
    @Test public void rapidIncognitoToggleInvalidatesFlightBeforePostedWorkOrNextGate() throws Exception {
        Object flight=aggregate(false);
        android.content.SharedPreferences prefs=Prefers.getPrefers();
        android.content.SharedPreferences.OnSharedPreferenceChangeListener listener=(android.content.SharedPreferences.OnSharedPreferenceChangeListener)field("preferences");
        prefs.registerOnSharedPreferenceChangeListener(listener);
        long generation=(long)field("generation");
        try {
            prefs.edit().putBoolean("incognito",true).commit();
            prefs.edit().putBoolean("incognito",false).commit();
            assertFalse(com.fongmi.android.tv.setting.Setting.isIncognito());
            assertTrue((long)field("generation")>generation);
            assertFalse(allowed(flight)); assertTrue(allowed(aggregate(false)));
        } finally { prefs.unregisterOnSharedPreferenceChangeListener(listener); }
    }
    @Test public void returningFromHomeCompletesCancelledFlightExactlyOnce() throws Exception {
        long generation=(long)field("generation"); set("running",true);
        manager.onBackground(); set("foreground",true);
        Method finish=WebDavSyncManager.class.getDeclaredMethod("finish",long.class,WebDavSyncManager.Callback.class,WebDavRunResult.class,boolean.class); finish.setAccessible(true);
        AtomicInteger calls=new AtomicInteger();
        WebDavConflict stale=new WebDavConflict("key",WebDavModule.CONFIG,"a","b","hidden");
        finish.invoke(manager,generation,(WebDavSyncManager.Callback)result->{
            assertEquals("cancelled",result.message); assertFalse(result.success); assertTrue(result.conflicts.isEmpty());
            assertFalse(manager.isRunning()); calls.incrementAndGet();
        },new WebDavRunResult(true,7,0,0,Collections.singletonList(stale),Collections.emptyList(),"safe"),false);
        assertEquals(1,calls.get());
    }
    @Test public void dirtyDuringFlightSchedulesOneDebouncedFollowup() throws Exception {
        Field cached=WebDavSettings.class.getDeclaredField("cached"); cached.setAccessible(true);
        Object previous=cached.get(null);
        try {
            cached.set(null,new WebDavSettings.Options("https://example.test/dav/","","","test passphrase",true,true,java.util.EnumSet.of(WebDavModule.CONFIG)));
            long start=android.os.SystemClock.elapsedRealtime(); set("lastRun",start); set("running",true);
            Method changed=WebDavSyncManager.class.getDeclaredMethod("changed"); changed.setAccessible(true); changed.invoke(manager);
            ShadowLooper looper=ShadowLooper.shadowMainLooper(); looper.idle();
            assertTrue(((java.util.concurrent.atomic.AtomicBoolean)field("pendingDirty")).get());
            Method finish=WebDavSyncManager.class.getDeclaredMethod("finish",long.class,WebDavSyncManager.Callback.class,WebDavRunResult.class,boolean.class); finish.setAccessible(true);
            WebDavRunResult result=new WebDavRunResult(true,0,0,0,Collections.emptyList(),Collections.emptyList(),"safe");
            finish.invoke(manager,field("generation"),null,result,false);
            assertFalse(((java.util.concurrent.atomic.AtomicBoolean)field("pendingDirty")).get());
            assertEquals(looper.getNextScheduledTaskTime(),looper.getLastScheduledTaskTime());
            assertEquals(start+60000L,looper.getNextScheduledTaskTime().toMillis());
            manager.cancel();
            finish.invoke(manager,field("generation"),null,result,false);
            assertEquals(0L,looper.getNextScheduledTaskTime().toMillis());
        } finally { manager.cancel(); cached.set(null,previous); }
    }
    @Test public void selfApplySuppressesEchoWhilePrivacyAndOtherChannelsStillTrigger() throws Exception {
        android.content.SharedPreferences prefs = Prefers.getPrefers();
        android.content.SharedPreferences.OnSharedPreferenceChangeListener listener =
                (android.content.SharedPreferences.OnSharedPreferenceChangeListener) field("preferences");
        Method changed = WebDavSyncManager.class.getDeclaredMethod("changed");
        changed.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean dirty = (java.util.concurrent.atomic.AtomicBoolean) field("pendingDirty");
        dirty.set(false);
        prefs.registerOnSharedPreferenceChangeListener(listener);
        try {
            SyncCoordinator.applying(SyncCoordinator.CHANNEL_WEBDAV, () -> {
                changed.invoke(manager);
                prefs.edit().putString("echo_test_key", "from-webdav").commit();
                return null;
            });
            assertFalse(dirty.get());
            SyncCoordinator.applying(SyncCoordinator.CHANNEL_LAN_MESH, () -> {
                changed.invoke(manager);
                return null;
            });
            assertTrue(dirty.get());
            dirty.set(false);
            long genBefore = (long) field("generation");
            SyncCoordinator.applying(SyncCoordinator.CHANNEL_WEBDAV, () -> {
                prefs.edit().putBoolean("incognito", true).commit();
                return null;
            });
            assertTrue((long) field("generation") > genBefore);
        } finally {
            prefs.unregisterOnSharedPreferenceChangeListener(listener);
            prefs.edit().remove("incognito").remove("echo_test_key").commit();
        }
    }
    @Test public void backgroundCancelsAndRejectsLateManualWork() {
        AtomicInteger calls=new AtomicInteger(); manager.onBackground(); manager.sync(result->{assertEquals("cancelled",result.message); calls.incrementAndGet();});
        ShadowLooper.shadowMainLooper().idle(); assertFalse(manager.isRunning()); assertEquals(1,calls.get());
    }
}
