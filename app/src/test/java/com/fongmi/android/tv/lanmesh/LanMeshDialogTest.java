package com.fongmi.android.tv.lanmesh;

import android.app.Application;
import android.content.Intent;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.ui.dialog.LanMeshDialog;
import com.fongmi.android.tv.webdav.WebDavModule;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.EnumSet;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class LanMeshDialogTest {
    private final byte[][] saved = new byte[1][];
    private SecretKey key;

    @Before
    public void setup() throws Exception {
        Init.set(RuntimeEnvironment.getApplication());
        Prefers.getPrefers().edit().clear().commit();
        KeyGenerator gen = KeyGenerator.getInstance("AES");
        gen.init(256);
        key = gen.generateKey();
        saved[0] = null;
        LanMeshSettings.setStoreForTest(new LanMeshCredentialStore(new LanMeshCredentialStore.Storage() {
            @Override public byte[] read() { return saved[0] == null ? null : saved[0].clone(); }
            @Override public void write(byte[] bytes) { saved[0] = bytes.clone(); }
            @Override public void clear() { saved[0] = null; }
        }, () -> key));
    }

    @After
    public void tearDown() {
        LanMeshSettings.setStoreForTest(null);
        Prefers.getPrefers().edit().clear().commit();
    }

    @Test
    public void createGroupJoinQrAndLeavePreserveLocalDataAndTvFocus() throws Exception {
        Prefers.put("local_keep_marker", "untouched");
        org.robolectric.android.controller.ActivityController<FragmentActivity> controller = Robolectric.buildActivity(FragmentActivity.class);
        controller.get().setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
        FragmentActivity activity = controller.create().start().resume().get();
        LanMeshDialog dialog = LanMeshDialog.create();
        dialog.show(activity);
        ShadowLooper.shadowMainLooper().idle();

        View root = dialog.requireView();
        EditText groupName = root.findViewById(R.id.groupName);
        CheckBox enabled = root.findViewById(R.id.enabled);
        CheckBox persistent = root.findViewById(R.id.persistent);
        CheckBox selectAll = root.findViewById(R.id.selectAll);
        Button createBtn = root.findViewById(R.id.createGroup);
        Button copyBtn = root.findViewById(R.id.copyInvite);
        Button leaveBtn = root.findViewById(R.id.leaveGroup);
        Button closeBtn = root.findViewById(R.id.close);
        TextView status = root.findViewById(R.id.status);

        assertTrue(enabled.isFocusable());
        assertTrue(persistent.isFocusable());
        assertTrue(selectAll.isChecked());
        assertTrue(createBtn.isFocusable());
        assertTrue(closeBtn.isFocusable());
        assertEquals(View.GONE, copyBtn.getVisibility());
        assertEquals(View.GONE, leaveBtn.getVisibility());

        groupName.setText("FamilyMesh");
        createBtn.performClick();
        ShadowLooper.shadowMainLooper().idle();

        assertTrue(LanMeshSettings.get().hasGroup());
        assertEquals("FamilyMesh", LanMeshSettings.get().groupName);
        assertEquals(View.VISIBLE, copyBtn.getVisibility());
        assertEquals(View.VISIBLE, leaveBtn.getVisibility());
        assertTrue(status.getText().toString().contains("FamilyMesh"));

        String uri = LanMeshSettings.buildJoinUri(LanMeshSettings.get(), "192.168.50.3:9978");
        leaveBtn.performClick();
        ShadowLooper.shadowMainLooper().idle();

        assertFalse(LanMeshSettings.get().hasGroup());
        assertEquals("untouched", Prefers.getString("local_keep_marker"));
        assertEquals(View.GONE, leaveBtn.getVisibility());

        assertTrue(LanMeshDialog.onScanResult(uri));
        assertFalse("Scanning must not silently replace a group", LanMeshSettings.get().hasGroup());
        assertEquals("FamilyMesh", groupName.getText().toString());
        root.findViewById(R.id.joinInviteKey).performClick();
        ShadowLooper.shadowMainLooper().idle();
        assertTrue(LanMeshSettings.get().hasGroup());
        assertEquals("FamilyMesh", LanMeshSettings.get().groupName);
        assertFalse(LanMeshDialog.onScanResult("https://example.com"));

        dialog.dismiss();
        ShadowLooper.shadowMainLooper().idle();
        LanMeshSettings.leaveGroup();
        assertFalse("Ignore invitations outside the pairing UI", LanMeshDialog.onScanResult(uri));
        assertFalse(LanMeshSettings.get().hasGroup());
        ShadowLooper.shadowMainLooper().idle();
    }

    private void assertFocusedCheckboxUsesOnPrimaryContainer() {
        var controller = Robolectric.buildActivity(FragmentActivity.class);
        controller.get().setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
        var activity = controller.create().start().resume().get();
        var dialog = LanMeshDialog.create();
        dialog.show(activity);
        ShadowLooper.shadowMainLooper().idle();
        CheckBox enabled = dialog.requireView().findViewById(R.id.enabled);
        assertTrue(enabled.requestFocus());
        int expected = androidx.core.content.ContextCompat.getColor(activity, R.color.webhtv_color_on_primary_container);
        int actual = enabled.getTextColors().getColorForState(new int[]{android.R.attr.state_focused}, enabled.getTextColors().getDefaultColor());
        assertEquals(expected, actual);
        dialog.dismiss();
        controller.pause().stop().destroy();
    }

    @Test @Config(sdk = 28, qualifiers = "notnight", application = Application.class)
    public void focusedCheckboxUsesOnPrimaryContainerInDayMode() {
        assertFocusedCheckboxUsesOnPrimaryContainer();
    }

    @Test @Config(sdk = 28, qualifiers = "night", application = Application.class)
    public void focusedCheckboxUsesOnPrimaryContainerInNightMode() {
        assertFocusedCheckboxUsesOnPrimaryContainer();
    }
    @Test public void invitationQrIsReadableOnLightDialogBackground() throws Exception {
        var controller = Robolectric.buildActivity(FragmentActivity.class);
        controller.get().setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
        var activity = controller.create().start().resume().get();
        LanMeshSettings.createGroup("qr-fixture", false, EnumSet.allOf(WebDavModule.class));
        var dialog = LanMeshDialog.create();
        dialog.show(activity);
        ShadowLooper.shadowMainLooper().idle();
        String invite = LanMeshSettings.buildJoinUri(LanMeshSettings.get(), "");
        var method = LanMeshDialog.class.getDeclaredMethod("invitationBitmap", String.class);
        method.setAccessible(true);
        var bitmap = (android.graphics.Bitmap) method.invoke(null, invite);
        int[] pixels = new int[bitmap.getWidth() * bitmap.getHeight()];
        bitmap.getPixels(pixels, 0, bitmap.getWidth(), 0, 0, bitmap.getWidth(), bitmap.getHeight());
        for (int i = 0; i < pixels.length; i++) if ((pixels[i] >>> 24) == 0) pixels[i] = 0xFFFFFFFF;
        var source = new com.google.zxing.RGBLuminanceSource(bitmap.getWidth(), bitmap.getHeight(), pixels);
        var decoded = new com.google.zxing.MultiFormatReader().decode(new com.google.zxing.BinaryBitmap(
                new com.google.zxing.common.HybridBinarizer(source)));
        assertTrue(decoded.getText().startsWith(LanMeshSettings.JOIN_SCHEME + "://join"));
        assertEquals("qr-fixture", LanMeshSettings.parseJoinUri(decoded.getText()).groupName);
        dialog.dismiss();
        controller.pause().stop().destroy();
    }

    @Test public void staleFlightSchedulesPendingCurrentGeneration() throws Exception {
        var constructor = LanMeshSyncManager.class.getDeclaredConstructor(); constructor.setAccessible(true);
        var manager = constructor.newInstance();
        java.util.function.BiConsumer<String,Object> field = (key,value) -> {
            try { var f = LanMeshSyncManager.class.getDeclaredField(key); f.setAccessible(true); f.set(manager,value); }
            catch(Exception e) { throw new AssertionError(e); }
        };
        var endpoint = new LanMeshProcess.Endpoint() {
            public boolean allowed() { return false; }
            public java.util.Set<WebDavModule> modules() { return EnumSet.of(WebDavModule.SEARCH); }
            public LanMeshProtocol.Index index(java.util.Set<WebDavModule> modules) { throw new AssertionError(); }
            public byte[] object(String key,String id,long start,int limit) { throw new AssertionError(); }
            public void notified(String host,int port,String actor,String name,String digest) {}
        };
        try (var process = new LanMeshProcess(java.util.UUID.randomUUID().toString(),"fixture",LanMeshCrypto.generateGroupSecret(),endpoint)) {
            field.accept("generation",2L); field.accept("activeProcess",process); field.accept("listeningPort",9980);
            field.accept("syncing",true);
            var dirtyField=LanMeshSyncManager.class.getDeclaredField("pendingDirty"); dirtyField.setAccessible(true);
            var dirty=(java.util.concurrent.atomic.AtomicBoolean)dirtyField.get(manager); dirty.set(true);
            var finish=LanMeshSyncManager.class.getDeclaredMethod("finishSync",long.class,boolean.class,int.class,int.class,int.class,String.class,LanMeshSyncManager.Callback.class);
            finish.setAccessible(true);
            finish.invoke(manager,1L,true,0,0,0,"old group",null);
            assertFalse("Old flight must drain pending new-group request",dirty.get());
            var h=LanMeshSyncManager.class.getDeclaredField("main"); h.setAccessible(true);
            ((android.os.Handler)h.get(manager)).removeCallbacksAndMessages(null);
        }
    }

    @Test public void permissionDenialDoesNotBlockLightweightModules() throws Exception {
        var method = LanMeshSyncManager.class.getDeclaredMethod("effectiveModules", java.util.Set.class);
        method.setAccessible(true);
        Prefers.put("viewing_record_sync_enabled", true);
        java.util.Set<?> effective = (java.util.Set<?>) method.invoke(null, EnumSet.allOf(WebDavModule.class));
        assertTrue(effective.contains(WebDavModule.KEEP));
        assertTrue(effective.contains(WebDavModule.CONFIG));
        assertFalse(effective.contains(WebDavModule.SPIDER));
        assertFalse(effective.contains(WebDavModule.WEB_HOME));
        assertFalse(effective.contains(WebDavModule.LOGIN_STATE));
    }

    @Test
    public void summaryReflectsGroupStateAndBootReceiverHandlesIntentsSafely() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        assertEquals(app.getString(R.string.lan_mesh_summary_off), LanMeshDialog.summary(app));
        LanMeshSettings.createGroup("LivingRoom", false, EnumSet.allOf(WebDavModule.class));
        String active = LanMeshDialog.summary(app);
        assertTrue(active.contains("0"));
        Prefers.put("incognito", true);
        assertEquals(app.getString(R.string.lan_mesh_summary_paused), LanMeshDialog.summary(app));
        Prefers.put("incognito", false);

        LanMeshBootReceiver receiver = new LanMeshBootReceiver();
        receiver.onReceive(app, null);
        receiver.onReceive(app, new Intent("unrelated.action"));
        receiver.onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));
    }

    @Test
    public void tvDpadFocusNavigatesAcrossEditTextsAndControls() throws Exception {
        var controller = Robolectric.buildActivity(FragmentActivity.class);
        controller.get().setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
        var activity = controller.create().start().resume().get();
        LanMeshDialog dialog = LanMeshDialog.create();
        dialog.show(activity);
        ShadowLooper.shadowMainLooper().idle();

        View root = dialog.requireView();
        assertFalse(root.findViewById(R.id.scrollView).isFocusable());
        EditText groupName = root.findViewById(R.id.groupName);
        EditText passphrase = root.findViewById(R.id.passphrase);
        View createGroup = root.findViewById(R.id.createGroup);
        assertEquals(R.id.passphrase, groupName.getNextFocusDownId());
        assertEquals(R.id.persistent, groupName.getNextFocusUpId());
        assertEquals(R.id.createGroup, passphrase.getNextFocusDownId());
        assertEquals(R.id.groupName, passphrase.getNextFocusUpId());

        groupName.requestFocus();
        assertTrue(groupName.isFocused());
        groupName.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue("DPAD_DOWN from groupName must move focus to passphrase", passphrase.isFocused());
        passphrase.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue("DPAD_DOWN from passphrase must move focus to createGroup", createGroup.isFocused());
        passphrase.requestFocus();
        passphrase.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_UP));
        assertTrue("DPAD_UP from passphrase must return focus to groupName", groupName.isFocused());

        dialog.dismiss();
        controller.pause().stop().destroy();
    }

    @Test
    public void manageLanMeshEndpointsEnforceLanOnlyAndConfigureGroup() throws Exception {
        com.fongmi.android.tv.server.process.Manage manage = new com.fongmi.android.tv.server.process.Manage();
        fi.iki.elonen.NanoHTTPD.Response denied = manage.doResponse(mockSession("8.8.8.8", fi.iki.elonen.NanoHTTPD.Method.GET, java.util.Collections.emptyMap()), "/manage/lan-mesh", java.util.Collections.emptyMap());
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.FORBIDDEN, denied.getStatus());

        java.util.Map<String, String> createParams = new java.util.HashMap<>();
        createParams.put("groupName", "WebGroup");
        createParams.put("persistentService", "1");
        createParams.put("modules", "config,keep,search");
        fi.iki.elonen.NanoHTTPD.Response created = manage.doResponse(mockSession("192.168.1.50", fi.iki.elonen.NanoHTTPD.Method.POST, createParams), "/manage/lan-mesh/create", java.util.Collections.emptyMap());
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.OK, created.getStatus());
        String createdJson = readResponse(created);
        assertTrue(createdJson.contains("\"groupName\":\"WebGroup\""));
        assertFalse("State GET/POST must not include raw inviteKey", createdJson.contains("inviteKey"));

        fi.iki.elonen.NanoHTTPD.Response inviteGet = manage.doResponse(mockSession("192.168.1.50", fi.iki.elonen.NanoHTTPD.Method.GET, java.util.Collections.emptyMap()), "/manage/lan-mesh/invite", java.util.Collections.emptyMap());
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.METHOD_NOT_ALLOWED, inviteGet.getStatus());

        fi.iki.elonen.NanoHTTPD.Response invitePost = manage.doResponse(mockSession("192.168.1.50", fi.iki.elonen.NanoHTTPD.Method.POST, java.util.Collections.emptyMap()), "/manage/lan-mesh/invite", java.util.Collections.emptyMap());
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.OK, invitePost.getStatus());
        String inviteJson = readResponse(invitePost);
        assertTrue(inviteJson.contains("\"inviteKey\":"));
        assertTrue(inviteJson.contains("webhtv-mesh://join"));

        fi.iki.elonen.NanoHTTPD.Response left = manage.doResponse(mockSession("192.168.1.50", fi.iki.elonen.NanoHTTPD.Method.POST, java.util.Collections.emptyMap()), "/manage/lan-mesh/leave", java.util.Collections.emptyMap());
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.OK, left.getStatus());
        assertFalse(LanMeshSettings.get().hasGroup());
    }

    @Test
    public void manageLanMeshRejectsTargetForwardBypassForNonLanAndGet() throws Exception {
        com.fongmi.android.tv.server.process.Manage manage = new com.fongmi.android.tv.server.process.Manage();
        java.util.Map<String, String> targetParams = java.util.Collections.singletonMap("target", "http://127.0.0.1:9978");
        fi.iki.elonen.NanoHTTPD.Response nonLanState = manage.doResponse(mockSession("8.8.8.8", fi.iki.elonen.NanoHTTPD.Method.GET, targetParams), "/manage/lan-mesh", java.util.Collections.emptyMap());
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.FORBIDDEN, nonLanState.getStatus());

        fi.iki.elonen.NanoHTTPD.Response nonLanInvite = manage.doResponse(mockSession("8.8.8.8", fi.iki.elonen.NanoHTTPD.Method.POST, targetParams), "/manage/lan-mesh/invite", java.util.Collections.emptyMap());
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.FORBIDDEN, nonLanInvite.getStatus());

        fi.iki.elonen.NanoHTTPD.Response lanGetInvite = manage.doResponse(mockSession("192.168.1.50", fi.iki.elonen.NanoHTTPD.Method.GET, targetParams), "/manage/lan-mesh/invite", java.util.Collections.emptyMap());
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.METHOD_NOT_ALLOWED, lanGetInvite.getStatus());
    }

    @Test
    public void externalWebManageChangesRefreshOpenDialogWithoutClobberingUnsavedEdits() throws Exception {
        var controller = Robolectric.buildActivity(FragmentActivity.class);
        controller.get().setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
        var activity = controller.create().start().resume().get();
        LanMeshDialog dialog = LanMeshDialog.create();
        dialog.show(activity);
        ShadowLooper.shadowMainLooper().idle();

        View root = dialog.requireView();
        CheckBox enabled = root.findViewById(R.id.enabled);
        CheckBox persistent = root.findViewById(R.id.persistent);
        EditText groupName = root.findViewById(R.id.groupName);
        CheckBox selectAll = root.findViewById(R.id.selectAll);
        CheckBox config = root.findViewById(R.id.config);
        CheckBox history = root.findViewById(R.id.history);
        CheckBox keep = root.findViewById(R.id.keep);
        Button copyBtn = root.findViewById(R.id.copyInvite);
        Button leaveBtn = root.findViewById(R.id.leaveGroup);

        assertFalse(enabled.isChecked());
        assertEquals(View.GONE, copyBtn.getVisibility());
        assertEquals(View.GONE, leaveBtn.getVisibility());

        com.fongmi.android.tv.server.process.Manage manage = new com.fongmi.android.tv.server.process.Manage();
        java.util.Map<String, String> createParams = new java.util.HashMap<>();
        createParams.put("groupName", "WebGroup");
        createParams.put("persistentService", "1");
        createParams.put("modules", "config,keep");
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.OK,
                manage.doResponse(mockSession("192.168.1.50", fi.iki.elonen.NanoHTTPD.Method.POST, createParams), "/manage/lan-mesh/create", java.util.Collections.emptyMap()).getStatus());
        ShadowLooper.shadowMainLooper().idle();

        assertTrue("Web Manage create must check enabled in open dialog", enabled.isChecked());
        assertTrue("Web Manage create must check persistent in open dialog", persistent.isChecked());
        assertEquals("WebGroup", groupName.getText().toString());
        assertTrue(config.isChecked());
        assertTrue(keep.isChecked());
        assertFalse(history.isChecked());
        assertFalse(selectAll.isChecked());
        assertEquals(View.VISIBLE, copyBtn.getVisibility());
        assertEquals(View.VISIBLE, leaveBtn.getVisibility());

        java.util.Map<String, String> saveParams = new java.util.HashMap<>();
        saveParams.put("enabled", "0");
        saveParams.put("persistentService", "0");
        saveParams.put("groupName", "WebGroup2");
        saveParams.put("modules", "config,history");
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.OK,
                manage.doResponse(mockSession("192.168.1.50", fi.iki.elonen.NanoHTTPD.Method.POST, saveParams), "/manage/lan-mesh/save", java.util.Collections.emptyMap()).getStatus());
        ShadowLooper.shadowMainLooper().idle();

        assertFalse("Web Manage save must uncheck enabled in open dialog", enabled.isChecked());
        assertFalse("Web Manage save must uncheck persistent in open dialog", persistent.isChecked());
        assertEquals("WebGroup2", groupName.getText().toString());
        assertTrue(config.isChecked());
        assertTrue(history.isChecked());
        assertFalse(keep.isChecked());
        assertFalse(selectAll.isChecked());

        enabled.setChecked(true);
        keep.setChecked(true);
        groupName.setText("UnsavedDraft");
        LanMeshSyncManager.get().onNetworkChanged(true);
        ShadowLooper.shadowMainLooper().idle();
        assertTrue("Status tick without settings change must preserve unsaved enabled toggle", enabled.isChecked());
        assertTrue("Status tick without settings change must preserve unsaved module toggle", keep.isChecked());
        assertEquals("Status tick without settings change must preserve unsaved groupName", "UnsavedDraft", groupName.getText().toString());

        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.OK,
                manage.doResponse(mockSession("192.168.1.50", fi.iki.elonen.NanoHTTPD.Method.POST, java.util.Collections.emptyMap()), "/manage/lan-mesh/leave", java.util.Collections.emptyMap()).getStatus());
        ShadowLooper.shadowMainLooper().idle();

        assertFalse(enabled.isChecked());
        assertEquals("", groupName.getText().toString());
        assertTrue(selectAll.isChecked());
        assertEquals(View.GONE, copyBtn.getVisibility());
        assertEquals(View.GONE, leaveBtn.getVisibility());

        dialog.dismiss();
        ShadowLooper.shadowMainLooper().idle();
        controller.pause().stop().destroy();
    }

    private static String readResponse(fi.iki.elonen.NanoHTTPD.Response response) throws Exception {
        try (java.io.InputStream in = response.getData()) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static fi.iki.elonen.NanoHTTPD.IHTTPSession mockSession(String ip, fi.iki.elonen.NanoHTTPD.Method method, java.util.Map<String, String> params) {
        return (fi.iki.elonen.NanoHTTPD.IHTTPSession) java.lang.reflect.Proxy.newProxyInstance(
                fi.iki.elonen.NanoHTTPD.IHTTPSession.class.getClassLoader(),
                new Class<?>[]{fi.iki.elonen.NanoHTTPD.IHTTPSession.class},
                (proxy, m, args) -> switch (m.getName()) {
                    case "getRemoteIpAddress" -> ip;
                    case "getMethod" -> method;
                    case "getParms" -> params;
                    case "getHeaders" -> java.util.Collections.emptyMap();
                    default -> null;
                });
    }
}
