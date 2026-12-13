package com.fongmi.android.tv.webdav;
import android.app.Application;
import android.content.Context;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogWebdavSyncBinding;
import com.google.android.material.checkbox.MaterialCheckBox;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, application=Application.class)
public class WebDavRuntimeDialogTest {
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void savingAnUnchangedFormDoesNotCancelOrReplaceSavedOptions() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            RecoveryManagerShadow.busy=true;
            Object result=invoke(f.dialog,"save",new Class<?>[0]);
            assertEquals("unchanged form must save without I/O",Boolean.TRUE,result);
            assertEquals(0,RecoveryManagerShadow.cancels);
            assertTrue(RecoveryManagerShadow.busy);
            assertSame(f.options,f.cached.get(null));
        }
    }

    @org.junit.Before public void initPreferences() {
        com.github.catvod.Init.set(RuntimeEnvironment.getApplication());
        com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(true);
    }
    @org.junit.After public void resetPreferences() {
        com.github.catvod.Init.set(RuntimeEnvironment.getApplication());
        com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(true);
    }
    @Test public void partialLocalReadExplainsModuleWarningsAndSummarySeparately() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        java.lang.reflect.Method details = com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.class.getDeclaredMethod("warningDetails", Context.class, java.util.List.class);
        details.setAccessible(true);
        String text = (String) details.invoke(null, context, java.util.Arrays.asList(
                WebDavDiagnostic.HISTORY_SOURCE_UNAVAILABLE,
                "spider: absent source; deletion inference disabled",
                "Some selected modules were incomplete and were left unchanged"));
        assertTrue(text, text.contains(context.getString(R.string.webdav_history) + ": " + context.getString(R.string.webdav_warning_history_source)));
        assertTrue(text, text.contains(context.getString(R.string.webdav_spider) + ": " + context.getString(R.string.webdav_warning_missing)));
        assertTrue(text, text.contains(context.getString(R.string.webdav_warning_scope) + ": " + context.getString(R.string.webdav_warning_selected_incomplete)));
    }

    @Test public void partialHistoryWarningHasDedicatedLocalizedCopy() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        java.lang.reflect.Method details = com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.class.getDeclaredMethod("warningDetails", Context.class, java.util.List.class);
        details.setAccessible(true);
        String text = (String) details.invoke(null, context, java.util.Collections.singletonList(
                "Some selected modules were incomplete; only verified history items could sync"));
        assertTrue(text, text.contains(context.getString(R.string.webdav_warning_partial_history)));
        assertFalse(text, text.contains(context.getString(R.string.webdav_warning_unknown)));
    }

    @Test @Config(qualifiers="en") public void missingIndex404ExplainsRecoveryNotNetworkFailure() throws Exception {
        assertMissingIndex("cloud index");
    }
    @Test @Config(qualifiers="zh-rCN") public void missingIndex404HasChineseRecoveryDiagnostic() throws Exception {
        assertMissingIndex("云端索引");
    }
    @Test @Config(qualifiers="en",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void recoveryMetadataWarningKeepsSuccessAndExplainsTimestampFailure() throws Exception {
        assertRecoveryMetadataWarning("last-success time");
    }
    @Test @Config(qualifiers="zh-rCN",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void recoveryMetadataWarningHasChineseCopy() throws Exception {
        assertRecoveryMetadataWarning("未能保存上次成功时间");
    }
    @Test @Config(qualifiers="zh-rCN",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void inFlightSyncKeepsRunningCopyInsteadOfStaleCancelledResult() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            RecoveryManagerShadow.busy=true;
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},cancelledResult());
            String status=f.view.status.getText().toString();
            assertTrue(status,status.contains(f.dialog.getString(R.string.webdav_running)));
            assertFalse(status,status.contains(f.dialog.getString(R.string.webdav_cancelled)));
        }
    }

    @Test @Config(qualifiers="zh-rCN",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void resumedDialogRestoresInFlightCopy() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            f.start();
            assertTrue("fixture must hold an in-flight run",RecoveryManagerShadow.busy);
            f.view.status.setText("stale-completion");
            f.dialog.onResume();
            String status=f.view.status.getText().toString();
            assertTrue(status,status.contains(f.dialog.getString(R.string.webdav_running)));
        }
    }

    @Test @Config(qualifiers="zh-rCN",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void backgroundCancelledCompletionDoesNotReplaceLastResult() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            WebDavRunResult committed=new WebDavRunResult(true,7,0,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"WebDAV sync complete");
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},committed.withTransfers(1,2));
            String before=f.view.status.getText().toString();
            WebDavSyncManager.Callback observer=(WebDavSyncManager.Callback)f.dialogField("backgroundObserver").get(f.dialog);
            observer.onComplete(cancelledResult());
            assertEquals(before,f.view.status.getText().toString());
        }
    }

    private static WebDavRunResult cancelledResult() {
        return WebDavRunResult.failed("cancelled",new WebDavDiagnostic(WebDavDiagnostic.Stage.UNKNOWN,
                WebDavDiagnostic.Reason.CANCELLED,0,WebDavDiagnostic.Etag.NOT_CHECKED));
    }

    @Test @Config(qualifiers="zh-rCN",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void zeroChangeSuccessSaysNothingNeededInsteadOfThreeZeros() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            WebDavRunResult idle=new WebDavRunResult(true,0,0,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"WebDAV sync complete");
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},idle.withTransfers(1,4));
            String status=f.view.status.getText().toString();
            assertTrue(status,status.contains(f.dialog.getString(R.string.webdav_result_none)));
            assertFalse("a zero-change run must not read as three zero counters",
                    status.contains(f.dialog.getString(R.string.webdav_result,0,0,0)));
            assertTrue(status,status.contains(f.dialog.getString(R.string.webdav_result_transfers,1,4)));
        }
    }

    @Test @Config(qualifiers="zh-rCN",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void changedRecordsStillReportExactCounts() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            WebDavRunResult changed=new WebDavRunResult(true,2,5,1,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"WebDAV sync complete");
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},changed.withTransfers(3,7));
            String status=f.view.status.getText().toString();
            assertTrue(status,status.contains(f.dialog.getString(R.string.webdav_result,2,5,1)));
            assertFalse(status,status.contains(f.dialog.getString(R.string.webdav_result_none)));
        }
    }

    private void assertRecoveryMetadataWarning(String expected) throws Exception {
        try (RecoveryFixture fixture=new RecoveryFixture()) {
            WebDavRunResult committed=new WebDavRunResult(true,7,0,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"recovery_metadata");
            invoke(fixture.dialog,"render",new Class<?>[]{WebDavRunResult.class},committed.withTransfers(1,2));
            String status=fixture.view.status.getText().toString();
            assertTrue(status,status.contains(fixture.dialog.getString(R.string.webdav_success)));
            assertTrue(status,status.contains(expected));
            assertFalse(status,status.contains(fixture.dialog.getString(R.string.webdav_error_network)));
        }
    }
    private void assertMissingIndex(String expected) throws Exception {
        Context context=inflate().getRoot().getContext();
        WebDavDiagnostic diagnostic=new WebDavDiagnostic(WebDavDiagnostic.Stage.READ_INDEX,
                WebDavDiagnostic.Reason.MISSING_INDEX,404,WebDavDiagnostic.Etag.MISSING);
        java.lang.reflect.Method method=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.class.getDeclaredMethod("diagnosticDetails",Context.class,WebDavDiagnostic.class);
        method.setAccessible(true);
        String text=(String)method.invoke(null,context,diagnostic);
        assertTrue(text,text.contains(expected));
        assertTrue(text,text.contains("HTTP 404"));
        assertFalse(text,text.contains(context.getString(R.string.webdav_error_network)));
    }


    @org.robolectric.annotation.Implements(value=WebDavSyncManager.class, isInAndroidSdk=false)
    public static class RecoveryManagerShadow {
        static int syncs, rebuilds, cancels, pcOnlySyncs;
        static boolean busy;
        static WebDavSyncManager.Callback pending;
        static WebDavSettings.Options pcOptions;
        static String androidReason;
        @org.robolectric.annotation.Implementation protected boolean isRunning() { return busy; }
        @org.robolectric.annotation.Implementation protected void sync(WebDavSyncManager.Callback callback) { syncs++; busy=true; pending=callback; }
        @org.robolectric.annotation.Implementation protected void rebuild(WebDavSyncManager.Callback callback) { rebuilds++; busy=true; pending=callback; }
        @org.robolectric.annotation.Implementation protected void cancel() { cancels++; busy=false; }
        @org.robolectric.annotation.Implementation protected void syncPcWithoutFiles(WebDavSettings.Options expected, String reason, WebDavSyncManager.Callback callback) {
            pcOnlySyncs++; pcOptions=expected; androidReason=reason; busy=true; pending=callback;
        }
        static void finish(String message) { finish(WebDavRunResult.failed(message,null)); }
        static void finish(WebDavRunResult result) {
            WebDavSyncManager.Callback callback=pending; pending=null; busy=false;
            callback.onComplete(result);
        }
    }
    @org.robolectric.annotation.Implements(value=com.fongmi.android.tv.setting.Setting.class, isInAndroidSdk=false)
    public static class RecoveryPermissionShadow {
        static boolean granted;
        @org.robolectric.annotation.Implementation protected static boolean hasFileAccess() { return granted; }
    }
    @org.robolectric.annotation.Implements(value=com.fongmi.android.tv.utils.PermissionUtil.class, isInAndroidSdk=false)
    public static class PendingFilePermissionShadow {
        static java.util.function.Consumer<Boolean> reply;
        @org.robolectric.annotation.Implementation protected static void requestFile(androidx.fragment.app.Fragment fragment, java.util.function.Consumer<Boolean> callback) {
            reply=callback;
        }
    }
    @org.robolectric.annotation.Implements(value=com.fongmi.android.tv.utils.LoginStateSync.class, isInAndroidSdk=false)
    public static class UnavailableLoginPathsShadow {
        @org.robolectric.annotation.Implementation protected static java.util.List<String> learnedPathsStrict() throws java.io.IOException {
            throw new java.io.IOException("Test-only local source error");
        }
    }
    @org.robolectric.annotation.Implements(value=com.fongmi.android.tv.utils.ResUtil.class, isInAndroidSdk=false)
    public static class ResUtilMetricsShadow {
        @org.robolectric.annotation.Implementation protected static android.util.DisplayMetrics getDisplayMetrics() {
            return RuntimeEnvironment.getApplication().getResources().getDisplayMetrics();
        }
    }
    private final class RecoveryFixture implements AutoCloseable {
        final java.lang.reflect.Field cached=WebDavSettings.class.getDeclaredField("cached");
        final Object oldOptions;
        final WebDavSettings.Options options;
        final org.robolectric.android.controller.ActivityController<androidx.fragment.app.FragmentActivity> controller;
        final com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        final DialogWebdavSyncBinding view;
        RecoveryFixture() throws Exception {
            this(new WebDavSettings.Options("https://example.invalid/", "", "", "",true,false,false,java.util.EnumSet.of(WebDavModule.KEEP)));
        }
        RecoveryFixture(WebDavSettings.Options options) throws Exception {
            this.options=options;
            com.github.catvod.Init.set(RuntimeEnvironment.getApplication());
            RecoveryManagerShadow.syncs=RecoveryManagerShadow.rebuilds=RecoveryManagerShadow.cancels=RecoveryManagerShadow.pcOnlySyncs=0;
            RecoveryManagerShadow.busy=false; RecoveryManagerShadow.pending=null;
            RecoveryManagerShadow.pcOptions=null; RecoveryManagerShadow.androidReason=null;
            RecoveryPermissionShadow.granted=true;
            PendingFilePermissionShadow.reply=null;
            cached.setAccessible(true); oldOptions=cached.get(null); cached.set(null,options);
            controller=org.robolectric.Robolectric.buildActivity(androidx.fragment.app.FragmentActivity.class);
            controller.get().setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
            controller.setup();
            dialog.setShowsDialog(false);
            controller.get().getSupportFragmentManager().beginTransaction().add(dialog,"recovery-test").commitNow();
            view=(DialogWebdavSyncBinding)dialogField("binding").get(dialog);
            assertTrue(dialog.isResumed());
        }
        java.lang.reflect.Field dialogField(String name) throws Exception {
            java.lang.reflect.Field field=dialog.getClass().getDeclaredField(name); field.setAccessible(true); return field;
        }
        androidx.appcompat.app.AlertDialog prompt() throws Exception { return (androidx.appcompat.app.AlertDialog)dialogField("rebuildConfirmation").get(dialog); }
        void start() throws Exception { invoke(dialog,"startRun",new Class<?>[]{boolean.class},false); }
        androidx.appcompat.app.AlertDialog missing() throws Exception {
            start(); assertEquals(0,RecoveryManagerShadow.rebuilds);
            RecoveryManagerShadow.finish("missing_index");
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            androidx.appcompat.app.AlertDialog prompt=prompt(); assertNotNull(prompt); assertTrue(prompt.isShowing()); return prompt;
        }
        void assertUnchanged() throws Exception { assertSame(options,cached.get(null)); assertEquals(0,RecoveryManagerShadow.rebuilds); }
        public void close() throws Exception { controller.pause().stop().destroy(); cached.set(null,oldOptions); }
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void recoveryPromptSupportsRemoteFocusWithoutRebuilding() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            androidx.appcompat.app.AlertDialog prompt=f.missing();
            android.widget.Button cancel=prompt.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
            android.widget.Button rebuild=prompt.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
            assertTrue(cancel.isFocusableInTouchMode()); assertTrue(rebuild.isFocusableInTouchMode());
            assertTrue(cancel.hasFocus()); assertSame(rebuild,cancel.focusSearch(View.FOCUS_RIGHT));
            assertTrue(rebuild.requestFocus()); assertTrue(rebuild.hasFocus());
            assertSame(cancel,rebuild.focusSearch(View.FOCUS_LEFT)); assertTrue(cancel.requestFocus());
            f.assertUnchanged();
            prompt.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_BACK));
            prompt.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,android.view.KeyEvent.KEYCODE_BACK));
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            assertFalse(prompt.isShowing()); f.assertUnchanged();
        }
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void recoveryPromptIgnoresOutsideTouchButStillAcceptsBack() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            androidx.appcompat.app.AlertDialog prompt=f.missing();
            android.view.MotionEvent outside=android.view.MotionEvent.obtain(0,0,android.view.MotionEvent.ACTION_OUTSIDE,-1,-1,0);
            try { prompt.onTouchEvent(outside); }
            finally { outside.recycle(); }
            assertTrue("TV remote scrim touch must not cancel recovery confirmation",prompt.isShowing());
            f.assertUnchanged();
            prompt.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_BACK));
            prompt.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,android.view.KeyEvent.KEYCODE_BACK));
            assertFalse(prompt.isShowing());
            f.assertUnchanged();
        }
    }
    @Test @Config(sdk=28,qualifiers="zh-rCN-w1097dp-h617dp-night-280dpi",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void recoveryPromptCaptureNativeRemoteFocusStatesWithoutNetwork() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            androidx.appcompat.app.AlertDialog prompt=f.missing();
            View root=prompt.getWindow().getDecorView();
            root.measure(View.MeasureSpec.makeMeasureSpec(1224,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.AT_MOST));
            root.layout(0,0,root.getMeasuredWidth(),root.getMeasuredHeight());
            android.widget.Button cancel=prompt.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
            android.widget.Button rebuild=prompt.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
            java.io.File directory=new java.io.File("build/reports/webdav-ui");
            assertTrue(directory.isDirectory() || directory.mkdirs());
            for(boolean positive:new boolean[]{false,true,false}) {
                if(positive || rebuild.hasFocus()) {
                    int key=positive?android.view.KeyEvent.KEYCODE_DPAD_RIGHT:android.view.KeyEvent.KEYCODE_DPAD_LEFT;
                    prompt.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,key));
                    prompt.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,key));
                    org.robolectric.shadows.ShadowLooper.idleMainLooper();
                }
                assertTrue(positive?rebuild.hasFocus():cancel.hasFocus());
                android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(root.getWidth(),root.getHeight(),android.graphics.Bitmap.Config.ARGB_8888);
                root.draw(new android.graphics.Canvas(bitmap));
                try(java.io.FileOutputStream output=new java.io.FileOutputStream(new java.io.File(directory,"rebuild-zh-night-"+(positive?"confirm":"cancel")+".png"))) {
                    assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output));
                } finally { bitmap.recycle(); }
                f.assertUnchanged();
            }
        }
    }
    @Test @Config(qualifiers="night",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void recoveryPromptKeepsReadableSurfaceAndFocusedButtonsInDarkTheme() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            androidx.appcompat.app.AlertDialog prompt=f.missing();
            android.widget.TextView title=prompt.findViewById(androidx.appcompat.R.id.alertTitle);
            android.widget.TextView message=prompt.findViewById(android.R.id.message);
            assertEquals(android.graphics.Color.rgb(32,33,36),title.getCurrentTextColor());
            assertEquals(android.graphics.Color.rgb(60,64,67),message.getCurrentTextColor());
            android.widget.Button cancel=prompt.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
            android.widget.Button rebuild=prompt.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
            assertEquals(0xFFFFFFFF,cancel.getCurrentTextColor());
            assertEquals(android.graphics.Color.rgb(32,33,36),rebuild.getCurrentTextColor());
            assertTrue(rebuild.requestFocus());
            assertEquals(0xFFFFFFFF,rebuild.getCurrentTextColor());
            assertEquals(android.graphics.Color.rgb(32,33,36),cancel.getCurrentTextColor());
            android.graphics.drawable.Drawable background=prompt.getWindow().getDecorView().getBackground();
            while(background instanceof android.graphics.drawable.InsetDrawable) background=((android.graphics.drawable.InsetDrawable)background).getDrawable();
            assertTrue(background instanceof android.graphics.drawable.GradientDrawable);
            assertEquals(0xFFFFFFFF,((android.graphics.drawable.GradientDrawable)background).getColor().getDefaultColor());
            f.assertUnchanged();
        }
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void recoveryPromptRequiresManualMissingIndexResultAndExplicitConsent() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            f.start(); assertNull(f.prompt()); assertEquals(1,RecoveryManagerShadow.syncs);
            RecoveryManagerShadow.finish("network"); assertNull(f.prompt()); f.assertUnchanged();
            androidx.appcompat.app.AlertDialog prompt=f.missing();
            assertTrue(prompt.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).hasFocus());
            assertEquals(2,RecoveryManagerShadow.syncs); f.assertUnchanged();
            prompt.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            assertFalse(prompt.isShowing()); assertNull(f.prompt()); f.assertUnchanged();
            prompt=f.missing(); prompt.cancel(); org.robolectric.shadows.ShadowLooper.idleMainLooper();
            assertNull(f.prompt()); f.assertUnchanged();
        }
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void recoveryPositiveRunsExactlyOnceWithoutSavingOrNormalSyncAndRestoresControls() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            androidx.appcompat.app.AlertDialog prompt=f.missing();
            android.widget.Button positive=prompt.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
            assertTrue(positive.requestFocus());
            prompt.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_CENTER));
            prompt.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,android.view.KeyEvent.KEYCODE_DPAD_CENTER));
            assertEquals("remote OK must start recovery before any synthetic click",1,RecoveryManagerShadow.rebuilds);
            positive.performClick();
            assertEquals(f.view.status.getText().toString(),1,RecoveryManagerShadow.rebuilds); assertEquals(1,RecoveryManagerShadow.syncs);
            assertSame(f.options,f.cached.get(null)); assertFalse(f.view.sync.isEnabled()); assertTrue(f.view.cancel.isEnabled());
            RecoveryManagerShadow.finish("missing_index");
            assertNull(f.prompt()); assertTrue(f.view.sync.isEnabled()); assertFalse(f.view.cancel.isEnabled());
        }
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void recoveryPositiveRejectsChangedFormSettingsBusyAndPermissionPending() throws Exception {
        for (int state=0;state<4;state++) try (RecoveryFixture f=new RecoveryFixture()) {
            androidx.appcompat.app.AlertDialog prompt=f.missing();
            if (state==0) f.view.endpoint.setText("https://changed.invalid/");
            if (state==1) f.cached.set(null,new WebDavSettings.Options("https://changed.invalid/","","","",true,false,false,f.options.modules));
            if (state==2) RecoveryManagerShadow.busy=true;
            if (state==3) f.dialogField("permissionPending").setBoolean(f.dialog,true);
            Object saved=f.cached.get(null);
            prompt.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
            assertEquals("state "+state,0,RecoveryManagerShadow.rebuilds); assertSame(saved,f.cached.get(null));
        }
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void recoveryLifecycleInvalidatesOpenPromptAndStalePositive() throws Exception {
        for (int state=0;state<3;state++) try (RecoveryFixture f=new RecoveryFixture()) {
            androidx.appcompat.app.AlertDialog prompt=f.missing();
            android.widget.Button positive=prompt.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
            if (state==0) f.dialog.onPause();
            if (state==1) f.dialog.onDismiss(prompt);
            if (state==2) f.dialog.onDestroyView();
            assertFalse(prompt.isShowing()); assertNull(f.prompt()); positive.performClick(); f.assertUnchanged();
        }
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void recoveryLateManualResultCannotPromptAfterPauseDismissOrDestroy() throws Exception {
        for (int state=0;state<3;state++) try (RecoveryFixture f=new RecoveryFixture()) {
            f.start();
            if (state==0) f.controller.pause();
            if (state==1) f.dialog.onDismiss(new android.app.Dialog(f.controller.get()));
            if (state==2) f.dialog.onDestroyView();
            RecoveryManagerShadow.finish("missing_index"); assertNull(f.prompt()); f.assertUnchanged();
        }
    }

    private DialogWebdavSyncBinding inflate() {
        Context context=new ContextThemeWrapper(RuntimeEnvironment.getApplication(),R.style.Theme_App);
        return DialogWebdavSyncBinding.inflate(LayoutInflater.from(context));
    }
    private com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog(DialogWebdavSyncBinding binding) throws Exception {
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        java.lang.reflect.Field field=dialog.getClass().getDeclaredField("binding");
        field.setAccessible(true); field.set(dialog,binding);
        return dialog;
    }
    private Object invoke(Object target,String name,Class<?>[] types,Object... args) throws Exception {
        java.lang.reflect.Method method=target.getClass().getDeclaredMethod(name,types);
        method.setAccessible(true); return method.invoke(target,args);
    }
    @Test public void encryptionDefaultsOffAndToggleShowsOnlyRequiredPassphraseFields() throws Exception {
        DialogWebdavSyncBinding view=inflate();
        assertFalse(view.encrypted.isChecked());
        assertEquals(View.GONE,view.passphraseLabel.getVisibility());
        assertEquals(View.GONE,view.passphrase.getVisibility());
        assertFalse(view.passphrase.isEnabled());
        assertTrue(view.encrypted.isFocusable());
        assertFalse(view.encrypted.isSaveEnabled());
        Object dialog=dialog(view);
        invoke(dialog,"initEvent",new Class<?>[0]);
        view.encrypted.setChecked(true);
        assertEquals(View.VISIBLE,view.passphraseLabel.getVisibility());
        assertEquals(View.VISIBLE,view.passphrase.getVisibility());
        assertTrue(view.passphrase.isEnabled());
        assertTrue(view.passphrase.requestFocus());
        view.encrypted.setChecked(false);
        assertEquals(View.GONE,view.passphraseLabel.getVisibility());
        assertEquals(View.GONE,view.passphrase.getVisibility());
        assertFalse(view.passphrase.isEnabled());
        assertFalse(view.passphrase.hasFocus());
    }
    @Test public void pcOptionsRequireParentAndAreDisabledRatherThanDowngradingEncryption() throws Exception {
        DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
        invoke(dialog,"initEvent",new Class<?>[0]);
        MaterialCheckBox share=view.pcSharing, history=view.pcHistory;
        MaterialCheckBox subscriptions=view.pcSubscriptions, favorites=view.pcFavorites;
        for (MaterialCheckBox box : new MaterialCheckBox[]{share,history,subscriptions,favorites}) {
            assertFalse(box.isChecked()); assertFalse(box.isSaveEnabled());
        }
        assertTrue(share.isEnabled()); assertFalse(history.isEnabled());
        String[] before=(String[])invoke(dialog,"formState",new Class<?>[0]);
        share.performClick(); history.performClick(); favorites.performClick();
        assertTrue(history.isEnabled()); assertTrue(subscriptions.isEnabled()); assertTrue(favorites.isEnabled());
        assertFalse(java.util.Arrays.equals(before,(String[])invoke(dialog,"formState",new Class<?>[0])));
        share.performClick();
        assertFalse(history.isEnabled()); assertTrue(history.isChecked());
        share.performClick();
        view.encrypted.performClick();
        for (MaterialCheckBox box : new MaterialCheckBox[]{share,history,subscriptions,favorites}) assertFalse(box.isEnabled());
        assertTrue(view.encrypted.isChecked()); assertTrue(view.passphrase.isEnabled());
        assertTrue(share.isChecked()); assertTrue(history.isChecked()); assertFalse(subscriptions.isChecked()); assertTrue(favorites.isChecked());
        assertEquals(View.VISIBLE,view.pcWarning.getVisibility());
        view.encrypted.performClick();
        WebDavSettings.Options draft=(WebDavSettings.Options)invoke(dialog,"readOptions",new Class<?>[0]);
        assertTrue(draft.pcSharing); assertTrue(draft.pcHistory); assertFalse(draft.pcSubscriptions); assertTrue(draft.pcFavorites);
    }
    @Test public void tvArrowsVisitEnabledPcChoicesAndSkipDisabledChoices() throws Exception {
        DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
        invoke(dialog,"initEvent",new Class<?>[0]);
        invoke(dialog,"configureTvFields",new Class<?>[]{DialogWebdavSyncBinding.class},view);
        MaterialCheckBox share=view.pcSharing, history=view.pcHistory, favorites=view.pcFavorites;
        assertTrue(view.automatic.requestFocus());
        assertDpadFocus(view.automatic,android.view.KeyEvent.KEYCODE_DPAD_DOWN,share);
        assertDpadFocus(share,android.view.KeyEvent.KEYCODE_DPAD_DOWN,view.selectAll);
        assertDpadFocus(view.selectAll,android.view.KeyEvent.KEYCODE_DPAD_UP,share);
        share.performClick();
        assertDpadFocus(share,android.view.KeyEvent.KEYCODE_DPAD_DOWN,history);
        assertDpadFocus(view.selectAll,android.view.KeyEvent.KEYCODE_DPAD_UP,favorites);
        view.encrypted.setChecked(true);
        assertTrue(view.automatic.requestFocus());
        assertDpadFocus(view.automatic,android.view.KeyEvent.KEYCODE_DPAD_DOWN,view.selectAll);
    }
    private static void assertDpadFocus(View from,int key,View target) {
        assertTrue(from.requestFocus());
        from.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,key));
        from.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,key));
        assertTrue(target.hasFocus());
    }
    @Test public void loadedModeAndSaveOptionsRoundTripWithoutRequiringPlainPassphrase() throws Exception {
        DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
        invoke(dialog,"initEvent",new Class<?>[0]);
        for(boolean encrypted:new boolean[]{true,false}) {
            WebDavSettings.Options saved=new WebDavSettings.Options("https://example.invalid/", "fixture-user", "fixture-password",
                    encrypted ? "fixture-passphrase" : "", false,false,encrypted,java.util.EnumSet.of(WebDavModule.CONFIG));
            invoke(dialog,"applyOptions",new Class<?>[]{WebDavSettings.Options.class},saved);
            assertEquals(encrypted,view.encrypted.isChecked());
            assertEquals(encrypted ? View.VISIBLE : View.GONE,view.passphrase.getVisibility());
            WebDavSettings.Options draft=(WebDavSettings.Options)invoke(dialog,"readOptions",new Class<?>[0]);
            assertEquals(saved.encrypted,draft.encrypted);
            assertEquals(saved.passphrase,draft.passphrase);
            assertEquals(saved.url,draft.url);
            assertEquals(saved.username,draft.username);
        }
    }
    @Test public void hiddenPassphraseDoesNotEnterPlainOptionsAndTogglePreservesDraft() throws Exception {
        DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
        invoke(dialog,"initEvent",new Class<?>[0]);
        view.encrypted.setChecked(true); view.passphrase.setText("draft-passphrase");
        view.encrypted.setChecked(false);
        WebDavSettings.Options plain=(WebDavSettings.Options)invoke(dialog,"readOptions",new Class<?>[0]);
        assertFalse(plain.encrypted); assertEquals("",plain.passphrase);
        view.encrypted.setChecked(true);
        assertEquals("draft-passphrase",view.passphrase.getText().toString());
    }
    @Test public void encryptionChangesInvalidatePendingPermissionFormFingerprint() throws Exception {
        DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
        String[] before=(String[])invoke(dialog,"formState",new Class<?>[0]);
        view.encrypted.setChecked(true);
        String[] after=(String[])invoke(dialog,"formState",new Class<?>[0]);
        assertFalse(java.util.Arrays.equals(before,after));
        view.encrypted.setChecked(false);
        assertArrayEquals(before,(String[])invoke(dialog,"formState",new Class<?>[0]));
    }
    @Test public void tvArrowsSkipHiddenPassphraseInBothDirections() throws Exception {
        DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
        invoke(dialog,"initEvent",new Class<?>[0]);
        invoke(dialog,"configureTvFields",new Class<?>[]{DialogWebdavSyncBinding.class},view);
        view.encrypted.requestFocus();
        view.encrypted.dispatchKeyEvent(new android.view.KeyEvent(0,android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(view.anonymous.hasFocus());
        view.anonymous.dispatchKeyEvent(new android.view.KeyEvent(0,android.view.KeyEvent.KEYCODE_DPAD_UP));
        assertTrue(view.encrypted.hasFocus());
        view.username.setEnabled(false); view.password.setEnabled(false); view.endpoint.requestFocus();
        view.endpoint.dispatchKeyEvent(new android.view.KeyEvent(0,android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(view.encrypted.hasFocus());
    }
    @Test @Config(sdk=28,qualifiers="w960dp-h1080dp-notnight-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void captureOptionalEncryptionNativeViews() throws Exception {
        for(String locale:new String[]{"en","zh-rCN"}) {
            RuntimeEnvironment.setQualifiers(locale+"-w960dp-h1080dp-notnight-mdpi");
            DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
            invoke(dialog,"initEvent",new Class<?>[0]);
            view.title.setTextSize(20); view.title.setTypeface(null,android.graphics.Typeface.BOLD);
            view.endpoint.setText("https://example.invalid/webdav/");
            view.username.setText("fixture-user");
            for(boolean encrypted:new boolean[]{false,true}) {
                view.encrypted.setChecked(encrypted);
                View root=view.getRoot();
                root.measure(View.MeasureSpec.makeMeasureSpec(960,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));
                root.layout(0,0,960,1080);
                android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(960,1080,android.graphics.Bitmap.Config.ARGB_8888);
                root.draw(new android.graphics.Canvas(bitmap));
                java.io.File directory=new java.io.File("build/reports/webdav-ui");
                assertTrue(directory.isDirectory() || directory.mkdirs());
                java.io.File image=new java.io.File(directory,"after-"+locale+(encrypted ? "-encrypted" : "-plain")+".png");
                try(java.io.FileOutputStream output=new java.io.FileOutputStream(image)) {
                    assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output));
                }
                bitmap.recycle();
            }
        }
    }
    @Test public void editedEncryptionRejectsPlainConflictResolutionWithoutStartingOperation() throws Exception {
        DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
        invoke(dialog,"initEvent",new Class<?>[0]);
        java.lang.reflect.Field cached=WebDavSettings.class.getDeclaredField("cached"); cached.setAccessible(true);
        Object previous=cached.get(null);
        WebDavSettings.Options plain=new WebDavSettings.Options("https://example.invalid/", "fixture-user", "fixture-password", "",false,false,false,java.util.EnumSet.noneOf(WebDavModule.class));
        try {
            cached.set(null,plain);
            invoke(dialog,"applyOptions",new Class<?>[]{WebDavSettings.Options.class},plain);
            java.lang.reflect.Field form=dialog.getClass().getDeclaredField("conflictForm"); form.setAccessible(true);
            java.lang.reflect.Field options=dialog.getClass().getDeclaredField("conflictOptions"); options.setAccessible(true);
            form.set(dialog,invoke(dialog,"formState",new Class<?>[0])); options.set(dialog,plain);
            java.lang.reflect.Field count=dialog.getClass().getDeclaredField("conflicts"); count.setAccessible(true); count.set(dialog,1);
            java.lang.reflect.Field values=dialog.getClass().getDeclaredField("choices"); values.setAccessible(true);
            java.util.Map<String,WebDavConflict.Choice> choices=(java.util.Map<String,WebDavConflict.Choice>)values.get(dialog);
            choices.put("plain-conflict",WebDavConflict.Choice.LOCAL);
            view.resolve.setVisibility(View.VISIBLE);
            view.encrypted.setChecked(true); view.passphrase.setText("new-encrypted-draft");
            invoke(dialog,"run",new Class<?>[]{boolean.class},true);
            assertEquals(view.getRoot().getContext().getString(R.string.webdav_error_refresh),view.status.getText().toString());
            assertEquals(View.GONE,view.resolve.getVisibility()); assertTrue(choices.isEmpty());
            assertTrue(view.encrypted.isChecked()); assertEquals("new-encrypted-draft",view.passphrase.getText().toString());
            assertSame(plain,cached.get(null));
            java.lang.reflect.Field owned=dialog.getClass().getDeclaredField("ownsOperation"); owned.setAccessible(true);
            assertFalse((Boolean)owned.get(dialog)); assertFalse(WebDavSyncManager.get().isRunning());
        } finally { cached.set(null,previous); }
    }
    @Test public void lastSuccessDisplayResetsToNeverAfterModeTimestampIsCleared() throws Exception {
        DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
        java.lang.reflect.Field cached=WebDavSettings.class.getDeclaredField("cached"); cached.setAccessible(true);
        java.lang.reflect.Field success=WebDavSettings.class.getDeclaredField("success"); success.setAccessible(true);
        Object previous=cached.get(null); long timestamp=success.getLong(null);
        try {
            cached.set(null,WebDavSettings.defaults()); success.setLong(null,1700000000000L);
            invoke(dialog,"updateLastSuccess",new Class<?>[0]);
            assertTrue(view.lastSuccess.getText().toString().startsWith("Last complete sync:"));
            success.setLong(null,0L); invoke(dialog,"updateLastSuccess",new Class<?>[0]);
            assertEquals(view.getRoot().getContext().getString(R.string.webdav_never),view.lastSuccess.getText().toString());
        } finally { cached.set(null,previous); success.setLong(null,timestamp); }
    }
    @Test public void allThirteenModulesAndActionsAreFocusable() {
        DialogWebdavSyncBinding view=inflate();
        MaterialCheckBox[] modules={view.config,view.history,view.keep,view.tracks,view.devices,view.search,view.webHome,view.settings,view.spider,view.loginState,view.remoteRelay,view.mpvConfig,view.wallpaper};
        assertEquals(WebDavModule.values().length,modules.length);
        for(MaterialCheckBox box:modules) { assertTrue(box.isFocusable()); assertFalse(box.isSaveEnabled()); }
        for(View button:new View[]{view.save,view.sync,view.cancel,view.close,view.resolve,view.selectAll}) assertTrue(button.isFocusable());
    }
    @Test @Config(qualifiers="notnight") public void allDialogTextUsesReadableDaySurfaceRoles() throws Exception {
        assertReadableSurfaceText();
    }
    @Test @Config(qualifiers="night") public void allDialogTextUsesReadableNightSurfaceRoles() throws Exception {
        assertReadableSurfaceText();
    }
    private void assertReadableSurfaceText() throws Exception {
        Context context=new ContextThemeWrapper(RuntimeEnvironment.getApplication(),R.style.Theme_App);
        DialogWebdavSyncBinding view=DialogWebdavSyncBinding.inflate(LayoutInflater.from(context));
        int foreground=context.getColor(R.color.webhtv_color_on_surface);
        int hint=context.getColor(R.color.webhtv_color_on_surface_variant);
        int surface=context.getColor(R.color.webhtv_color_surface_container_high);
        android.graphics.drawable.GradientDrawable background=(android.graphics.drawable.GradientDrawable)view.getRoot().getBackground();
        assertEquals(surface,background.getColor().getDefaultColor());
        assertTrue("Body text contrast",androidx.core.graphics.ColorUtils.calculateContrast(foreground,surface)>=4.5);
        assertTrue("Hint text contrast",androidx.core.graphics.ColorUtils.calculateContrast(hint,surface)>=4.5);
        assertSurfaceText(view.getRoot(),foreground,hint);
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        java.lang.reflect.Field binding=dialog.getClass().getDeclaredField("binding");
        binding.setAccessible(true); binding.set(dialog,view);
        java.lang.reflect.Method addLabel=dialog.getClass().getDeclaredMethod("addLabel",String.class);
        addLabel.setAccessible(true); addLabel.invoke(dialog,"Connection warning and conflict details");
        assertEquals(foreground,((android.widget.TextView)view.conflicts.getChildAt(0)).getCurrentTextColor());
        java.lang.reflect.Method choice=dialog.getClass().getDeclaredMethod("choice",int.class);
        choice.setAccessible(true);
        android.widget.RadioButton radio=(android.widget.RadioButton)choice.invoke(dialog,R.string.webdav_this_device);
        assertEquals(foreground,radio.getCurrentTextColor());
    }
    private void assertSurfaceText(View view,int foreground,int hint) {
        if(view instanceof android.widget.TextView && !(view instanceof com.google.android.material.button.MaterialButton)) {
            assertEquals("Text color for view "+view.getId(),foreground,((android.widget.TextView)view).getCurrentTextColor());
            if(view instanceof EditText) assertEquals(hint,((EditText)view).getCurrentHintTextColor());
        }
        if(view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group=(android.view.ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++) assertSurfaceText(group.getChildAt(i),foreground,hint);
        }
    }
    @Test public void actionButtonsUseExistingReadableFocusedPalette() {
        DialogWebdavSyncBinding view=inflate();
        int[] enabled={android.R.attr.state_enabled};
        int[] focused={android.R.attr.state_enabled,android.R.attr.state_focused};
        int[] pressed={android.R.attr.state_enabled,android.R.attr.state_pressed};
        int[] disabled={-android.R.attr.state_enabled};
        Context context=view.getRoot().getContext();
        for(com.google.android.material.button.MaterialButton button:new com.google.android.material.button.MaterialButton[]{view.save,view.sync,view.cancel,view.close,view.resolve,view.openViewingRecordSync}) {
            assertEquals(context.getColor(R.color.webhtv_color_on_primary),button.getTextColors().getColorForState(enabled,0));
            assertEquals(context.getColor(R.color.webhtv_color_primary),button.getBackgroundTintList().getColorForState(enabled,0));
            for(int[] active:new int[][]{focused,pressed}) {
                assertEquals(context.getColor(R.color.webhtv_color_primary_container),button.getBackgroundTintList().getColorForState(active,0));
                assertEquals(context.getColor(R.color.webhtv_color_on_primary_container),button.getTextColors().getColorForState(active,0));
            }
            assertEquals(context.getColor(R.color.webhtv_color_surface_container_highest),button.getBackgroundTintList().getColorForState(disabled,0));
            assertEquals(context.getColor(R.color.webhtv_color_on_surface_variant),button.getTextColors().getColorForState(disabled,0));
        }
    }
    @Test public void tvFieldArrowsLeaveEditingAndSkipDisabledCredentials() throws Exception {
        DialogWebdavSyncBinding view=inflate();
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=dialog(view);
        view.encrypted.setChecked(true);
        invoke(dialog,"updateEncryption",new Class<?>[0]);
        java.lang.reflect.Method navigation=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.class.getDeclaredMethod("configureTvFields",DialogWebdavSyncBinding.class);
        navigation.setAccessible(true); navigation.invoke(null,view);
        assertTrue(view.endpoint.requestFocus());
        view.endpoint.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(view.username.hasFocus());
        view.endpoint.requestFocus(); view.username.setEnabled(false); view.password.setEnabled(false);
        view.endpoint.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(view.encrypted.hasFocus());
        view.encrypted.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(view.passphrase.hasFocus());
        view.passphrase.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(view.anonymous.hasFocus());
        view.passphrase.requestFocus();
        view.passphrase.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_UP));
        assertTrue(view.encrypted.hasFocus());
    }
    @Test public void failedResolvePreservesDraftChoicesWithoutRenderingSecrets() throws Exception {
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        DialogWebdavSyncBinding binding=inflate();
        java.lang.reflect.Field view=dialog.getClass().getDeclaredField("binding"); view.setAccessible(true); view.set(dialog,binding);
        java.lang.reflect.Field count=dialog.getClass().getDeclaredField("conflicts"); count.setAccessible(true); count.set(dialog,1);
        java.lang.reflect.Field values=dialog.getClass().getDeclaredField("choices"); values.setAccessible(true);
        java.util.Map<String,WebDavConflict.Choice> choices=(java.util.Map<String,WebDavConflict.Choice>)values.get(dialog); choices.put("opaque-key",WebDavConflict.Choice.LOCAL);
        java.lang.reflect.Method render=dialog.getClass().getDeclaredMethod("render",WebDavRunResult.class); render.setAccessible(true);
        render.invoke(dialog,new WebDavRunResult(false,0,0,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"must-not-display-secret"));
        assertEquals(WebDavConflict.Choice.LOCAL,choices.get("opaque-key")); assertEquals(1,count.get(dialog));
        assertFalse(binding.status.getText().toString().contains("must-not-display-secret"));
    }
    @Test public void knownErrorsMapToLocalizedResourcesAndUnknownTextIsNotRendered() throws Exception {
        java.lang.reflect.Method text=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.class.getDeclaredMethod("errorText",String.class); text.setAccessible(true);
        assertEquals(com.fongmi.android.tv.R.string.webdav_error_credentials,text.invoke(null,"credentials"));
        assertEquals(com.fongmi.android.tv.R.string.webdav_error_passphrase,text.invoke(null,"passphrase"));
        assertEquals(com.fongmi.android.tv.R.string.webdav_error_network,text.invoke(null,"network"));
        assertEquals(com.fongmi.android.tv.R.string.webdav_error_server,text.invoke(null,"server"));
        assertEquals(com.fongmi.android.tv.R.string.webdav_error_refresh,text.invoke(null,"Conflict versions changed. Sync again to refresh conflicts."));
        assertEquals(com.fongmi.android.tv.R.string.webdav_cancelled,text.invoke(null,"cancelled"));
        assertEquals(com.fongmi.android.tv.R.string.webdav_failed,text.invoke(null,"credential=secret"));
    }
    @Test public void interruptedDiagnosticShowsStageStatusAndUnknownCounts() throws Exception {
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        DialogWebdavSyncBinding binding=inflate();
        java.lang.reflect.Field view=dialog.getClass().getDeclaredField("binding"); view.setAccessible(true); view.set(dialog,binding);
        java.lang.reflect.Method render=dialog.getClass().getDeclaredMethod("render",WebDavRunResult.class); render.setAccessible(true);
        WebDavDiagnostic diagnostic=new WebDavDiagnostic(WebDavDiagnostic.Stage.PUBLISH_INDEX,WebDavDiagnostic.Reason.HTTP,405,WebDavDiagnostic.Etag.NOT_CHECKED);
        render.invoke(dialog,WebDavRunResult.failed("http",diagnostic));
        String status=binding.status.getText().toString();
        assertTrue(status.contains("405"));
        assertFalse(status.contains("Uploaded 0"));
        assertTrue(status.contains("—"));
    }
    @Test @Config(qualifiers="zh-rCN") public void chineseFailureShowsStepEtagAndUnknownTotals() throws Exception {
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        DialogWebdavSyncBinding binding=inflate();
        java.lang.reflect.Field view=dialog.getClass().getDeclaredField("binding"); view.setAccessible(true); view.set(dialog,binding);
        java.lang.reflect.Method render=dialog.getClass().getDeclaredMethod("render",WebDavRunResult.class); render.setAccessible(true);
        WebDavDiagnostic diagnostic=new WebDavDiagnostic(WebDavDiagnostic.Stage.VERIFY_TEMP_INDEX,WebDavDiagnostic.Reason.ETAG,200,WebDavDiagnostic.Etag.WEAK);
        render.invoke(dialog,WebDavRunResult.failed("server",diagnostic));
        String status=binding.status.getText().toString();
        assertTrue(status.contains("校验临时同步索引")); assertTrue(status.contains("弱 ETag"));
        assertTrue(status.contains("HTTP 200")); assertTrue(status.contains("数量未确认"));
        assertFalse(status.contains("已上传 0")); assertFalse(status.contains("待处理冲突 0"));
    }
    @Test @Config(qualifiers="zh-rCN") public void localCaptureErrorExplainsStorageAndDoesNotSuggestHttps() throws Exception {
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        DialogWebdavSyncBinding binding=inflate();
        java.lang.reflect.Field view=dialog.getClass().getDeclaredField("binding"); view.setAccessible(true); view.set(dialog,binding);
        java.lang.reflect.Method render=dialog.getClass().getDeclaredMethod("render",WebDavRunResult.class); render.setAccessible(true);
        render.invoke(dialog,WebDavRunResult.failed("unknown", new WebDavDiagnostic(
                WebDavDiagnostic.Stage.CAPTURE_LOCAL, WebDavDiagnostic.Reason.LOCAL_IO, 0, WebDavDiagnostic.Etag.NOT_CHECKED)));
        String status=binding.status.getText().toString();
        assertTrue(status.contains("读取所选模块的本机内容"));
        assertTrue(status.contains("存储权限"));
        assertTrue(status.contains("数量未确认"));
        assertFalse(status.contains("HTTPS"));
    }

    @Test @Config(qualifiers="zh-rCN") public void invalidAddressShowsOnlyAddressHelpAndKeepsFormText() throws Exception {
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        DialogWebdavSyncBinding binding=inflate();
        java.lang.reflect.Field view=dialog.getClass().getDeclaredField("binding"); view.setAccessible(true); view.set(dialog,binding);
        java.lang.reflect.Method save=dialog.getClass().getDeclaredMethod("save"); save.setAccessible(true);
        String invalid="http://private-test.invalid/%xx";
        binding.endpoint.setText(invalid);
        assertEquals(false, save.invoke(dialog));
        String status=binding.status.getText().toString();
        assertTrue(status.contains("http:// 或 https://"));
        assertFalse(status.contains("private-test.invalid"));
        assertEquals(invalid, binding.endpoint.getText().toString());
    }

    @Test @Config(qualifiers="en",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void pcFailureDoesNotHideAndroidSuccessOrClaimCompleteSync() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            WebDavRunResult android=new WebDavRunResult(true,7,2,1,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"");
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},android.withPc(WebDavPcRunResult.failed("pc_read")));
            String status=f.view.status.getText().toString();
            assertTrue(status,status.startsWith("Android v3: "));
            assertTrue(status,status.contains("Uploaded 7 · Downloaded 2 · Deleted 1"));
            assertTrue(status,status.contains("PC sharing did not complete"));
            assertTrue(status,status.contains("could not be read"));
        }
    }
    @Test @Config(qualifiers="en",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void pcOnlyResultNeverClaimsAndroidSuccessAndShowsAllCounts() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            String timestamp=f.view.lastSuccess.getText().toString();
            WebDavRunResult result=WebDavRunResult.androidNotSelected().withPc(WebDavPcRunResult.complete(2,3,4,5,1));
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},result);
            String status=f.view.status.getText().toString();
            assertTrue(status,status.startsWith("Android v3: No modules selected."));
            assertFalse(status,status.contains("Records: Uploaded"));
            assertTrue(status,status.contains("Uploaded 2 · Downloaded 3 · Deleted 4 · Skipped 5 · Conflicts 1"));
            assertEquals(timestamp,f.view.lastSuccess.getText().toString());
        }
    }
    @Test @Config(qualifiers="zh-rCN",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void pcPrivacyFailureShowsLocalizedReasonWithoutV3Success() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},WebDavRunResult.androidNotSelected().withPc(WebDavPcRunResult.failed("pc_privacy")));
            String status=f.view.status.getText().toString();
            assertTrue(status,status.contains("PC 共享未完成"));
            assertTrue(status,status.contains("隐私设置"));
            assertFalse(status,status.contains("同步已完成"));
        }
    }
    @Test @Config(qualifiers="en",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void pcSetupFailureNamesSafeStageWithoutAConnectionString() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture()) {
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},WebDavRunResult.androidNotSelected().withPc(WebDavPcRunResult.failed("pc_settings")));
            String status=f.view.status.getText().toString();
            assertTrue(status,status.contains("PC sharing could not be initialized"));
            assertFalse(status,status.contains(f.options.url));
        }
    }
    @Test public void completedResultsRetainConfirmedCounts() throws Exception {
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        DialogWebdavSyncBinding binding=inflate();
        java.lang.reflect.Field view=dialog.getClass().getDeclaredField("binding"); view.setAccessible(true); view.set(dialog,binding);
        java.lang.reflect.Method render=dialog.getClass().getDeclaredMethod("render",WebDavRunResult.class); render.setAccessible(true);
        render.invoke(dialog,new WebDavRunResult(false,7,2,1,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"WebDAV sync completed with warnings"));
        assertTrue(binding.status.getText().toString().contains("Uploaded 7 · Downloaded 2 · Deleted 1"));
    }
    @Test @Config(qualifiers="en",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class}) public void englishRecordsAndFileContentTransfersUseSeparateUnits() throws Exception {
        android.content.Context ctx=RuntimeEnvironment.getApplication();
        assertRecordAndTransferCounts(ctx.getString(R.string.webdav_result,606,0,0), ctx.getString(R.string.webdav_result_transfers,1,2));
    }
    @Test @Config(qualifiers="zh-rCN",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class}) public void chineseRecordsAndFileContentTransfersUseSeparateUnits() throws Exception {
        android.content.Context ctx=RuntimeEnvironment.getApplication();
        assertRecordAndTransferCounts(ctx.getString(R.string.webdav_result,606,0,0), ctx.getString(R.string.webdav_result_transfers,1,2));
    }
    private void assertRecordAndTransferCounts(String records, String transfers) throws Exception {
        try (RecoveryFixture fixture=new RecoveryFixture()) {
            assertRecordAndTransferCounts(records,transfers,fixture);
        }
    }
    private void assertRecordAndTransferCounts(String records, String transfers, RecoveryFixture fixture) throws Exception {
        DialogWebdavSyncBinding view=fixture.view; Object dialog=fixture.dialog;
        Context context=view.getRoot().getContext();
        WebDavRunResult legacy=new WebDavRunResult(true,606,0,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"");
        assertTrue(legacy.countsConfirmed); assertFalse(legacy.transferCountsConfirmed);
        invoke(dialog,"render",new Class<?>[]{WebDavRunResult.class},legacy.withTransfers(1,2));
        String status=view.status.getText().toString();
        assertTrue(status,status.contains(records)); assertTrue(status,status.contains(transfers));
        assertTrue(status,status.contains(context.getString(R.string.webdav_success)));
        assertTrue(status,status.contains(context.getString(R.string.webdav_pending,0,0)));

        WebDavRunResult zero=new WebDavRunResult(true,0,0,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"").withTransfers(0,0);
        invoke(dialog,"render",new Class<?>[]{WebDavRunResult.class},zero);
        status=view.status.getText().toString();
        assertTrue(status,status.contains(context.getString(R.string.webdav_result_none)));
        assertFalse(status,status.contains(context.getString(R.string.webdav_result,0,0,0)));
        assertTrue(status,status.contains(context.getString(R.string.webdav_result_transfers,0,0)));

        invoke(dialog,"render",new Class<?>[]{WebDavRunResult.class},legacy);
        status=view.status.getText().toString();
        assertTrue(status,status.contains(records));
        assertTrue(status,status.contains(context.getString(R.string.webdav_result_transfers_unknown)));
        assertFalse(status,status.contains(context.getString(R.string.webdav_result_transfers,0,0)));

        WebDavRunResult failed=WebDavRunResult.failed("network",null);
        assertFalse(failed.countsConfirmed); assertFalse(failed.transferCountsConfirmed);
        invoke(dialog,"render",new Class<?>[]{WebDavRunResult.class},failed);
        status=view.status.getText().toString();
        assertTrue(status,status.contains(context.getString(R.string.webdav_error_network)));
        assertTrue(status,status.contains(context.getString(R.string.webdav_result_unknown)));
        assertTrue(status,status.contains(context.getString(R.string.webdav_result_transfers_unknown)));
        assertFalse(status,status.contains(context.getString(R.string.webdav_result,0,0,0)));
        assertFalse(status,status.contains(context.getString(R.string.webdav_result_transfers,0,0)));
        assertFalse(status,status.contains(context.getString(R.string.webdav_pending,0,0)));

        java.lang.reflect.Field count=dialog.getClass().getDeclaredField("conflicts"); count.setAccessible(true); count.set(dialog,1);
        java.lang.reflect.Field values=dialog.getClass().getDeclaredField("choices"); values.setAccessible(true);
        java.util.Map<String,WebDavConflict.Choice> choices=(java.util.Map<String,WebDavConflict.Choice>)values.get(dialog);
        choices.put("opaque-key",WebDavConflict.Choice.LOCAL);
        view.resolve.setVisibility(View.VISIBLE);
        for(WebDavRunResult result:new WebDavRunResult[]{failed,failed.withTransfers(1,2)}) {
            invoke(dialog,"render",new Class<?>[]{WebDavRunResult.class},result);
            status=view.status.getText().toString();
            assertTrue(status,status.contains(context.getString(R.string.webdav_result_unknown)));
            assertTrue(status,status.contains(result.transferCountsConfirmed ? transfers : context.getString(R.string.webdav_result_transfers_unknown)));
            assertEquals(WebDavConflict.Choice.LOCAL,choices.get("opaque-key"));
            assertEquals(1,count.get(dialog)); assertEquals(View.VISIBLE,view.resolve.getVisibility());
        }
    }
    @Test public void noCompleteRecordDoesNotImplyNoEarlierTransfer() {
        String copy=RuntimeEnvironment.getApplication().getString(R.string.webdav_never);
        assertTrue(copy.contains("transfer"));
        assertTrue(copy.contains("complete"));
    }
    @Test public void credentialFieldsDisableStateAutofillAndPersonalizedLearning() {
        DialogWebdavSyncBinding view=inflate();
        for(EditText field:new EditText[]{view.endpoint,view.username,view.password,view.passphrase}) {
            assertFalse(field.isSaveEnabled()); assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS,field.getImportantForAutofill());
            assertNotEquals(0,field.getImeOptions() & android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        }
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, view.password.getInputType() & InputType.TYPE_MASK_VARIATION);
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, view.passphrase.getInputType() & InputType.TYPE_MASK_VARIATION);
    }

    @Test public void completedWarningsAndConflictsAreNotOutrightFailure() throws Exception {
        java.lang.reflect.Method text=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.class.getDeclaredMethod("errorText",String.class); text.setAccessible(true);
        assertNotEquals(R.string.webdav_failed,text.invoke(null,"WebDAV sync completed with warnings"));
        assertNotEquals(R.string.webdav_failed,text.invoke(null,"WebDAV sync has conflicts"));
    }
    @Test public void permissionRequirementUsesSelectedModulesAndLearnedSharedRoots() throws Exception {
        java.lang.reflect.Method method=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.class.getDeclaredMethod("needsFilePermission",java.util.Set.class,java.util.List.class,boolean.class); method.setAccessible(true);
        for(WebDavModule module:WebDavModule.values()) {
            boolean shared=module==WebDavModule.CONFIG || module==WebDavModule.WEB_HOME || module==WebDavModule.SPIDER;
            assertEquals(module.name(),shared,method.invoke(null,java.util.EnumSet.of(module),java.util.Arrays.asList("app/files/login"),false));
            assertEquals(false,method.invoke(null,java.util.EnumSet.of(module),java.util.Arrays.asList("sdcard/login"),true));
        }
        assertEquals(true,method.invoke(null,java.util.EnumSet.of(WebDavModule.LOGIN_STATE),java.util.Arrays.asList("sdcard/login"),false));
    }
    @Test public void detailedWarningsAreSafeLocalizedAndDeduplicated() throws Exception {
        java.lang.reflect.Method method=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.class.getDeclaredMethod("warningDetails",Context.class,java.util.List.class); method.setAccessible(true);
        String text=(String)method.invoke(null,inflate().getRoot().getContext(),java.util.Arrays.asList("spider: absent source; deletion inference disabled","spider: absent source; deletion inference disabled","password=secret /private/path"));
        assertTrue(text,text.contains("missing or unmounted")); assertTrue(text,text.contains("not inferred")); assertTrue(text,text.contains("×2"));
        assertFalse(text,text.contains("secret")); assertFalse(text,text.contains("/private/path")); assertFalse(text,text.contains("permission denied"));
    }
    @Test @Config(qualifiers="zh-rCN") public void warningReasonsAreTranslated() throws Exception {
        java.lang.reflect.Method method=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.class.getDeclaredMethod("warningDetails",Context.class,java.util.List.class); method.setAccessible(true);
        String text=(String)method.invoke(null,inflate().getRoot().getContext(),java.util.Arrays.asList("History capture incomplete; deletion disabled","File/secret apply failed: secret","Some local changes were not acknowledged; retry after reviewing the local data"));
        assertTrue(text,text.contains("读取不完整")); assertTrue(text,text.contains("写入")); assertTrue(text,text.contains("本地数据")); assertFalse(text,text.contains("secret"));
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class,PendingFilePermissionShadow.class})
    public void deniedFilePermissionStillRunsPcAndKeepsBothOutcomes() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture(fileSyncOptions(WebDavModule.CONFIG,true,false,true))) {
            requestFilePermission(f,false);
            PendingFilePermissionShadow.reply.accept(false);
            assertPcOnlyRun(f,"permission_denied");
            assertTrue(f.view.cancel.isEnabled());
            assertFalse(f.view.sync.isEnabled());
            RecoveryManagerShadow.finish(WebDavRunResult.failed("permission_denied",null).withPc(WebDavPcRunResult.complete(0,2,0,0,0)));
            String status=f.view.status.getText().toString();
            assertTrue(status,status.contains(f.dialog.getString(R.string.webdav_permission_denied)));
            assertTrue(status,status.contains(f.dialog.getString(R.string.webdav_pc_success)));
            assertTrue(f.view.sync.isEnabled());
        }
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class,UnavailableLoginPathsShadow.class})
    public void sourcePreflightErrorStillRunsPcWithoutLeakingExceptionText() throws Exception {
        try (RecoveryFixture f=new RecoveryFixture(fileSyncOptions(WebDavModule.LOGIN_STATE,true,false,true))) {
            RecoveryPermissionShadow.granted=false;
            invoke(f.dialog,"run",new Class<?>[]{boolean.class},false);
            assertPcOnlyRun(f,"source_check_failed");
            RecoveryManagerShadow.finish(WebDavRunResult.failed("source_check_failed",null).withPc(WebDavPcRunResult.failed("pc_read")));
            String status=f.view.status.getText().toString();
            assertTrue(status,status.contains(f.dialog.getString(R.string.webdav_source_check_failed)));
            assertTrue(status,status.contains(f.dialog.getString(R.string.webdav_pc_failure)));
            assertFalse(status,status.contains("Test-only local source error"));
        }
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class,PendingFilePermissionShadow.class})
    public void deniedFilesDoNotStartPcWithDisabledEncryptedEmptyOrResolveSelection() throws Exception {
        WebDavSettings.Options[] options={fileSyncOptions(WebDavModule.CONFIG,false,false,true),
                fileSyncOptions(WebDavModule.CONFIG,true,true,true),fileSyncOptions(WebDavModule.CONFIG,true,false,false),
                fileSyncOptions(WebDavModule.CONFIG,true,false,true)};
        for (int index=0;index<options.length;index++) try (RecoveryFixture f=new RecoveryFixture(options[index])) {
            boolean resolve=index==options.length-1;
            if (resolve) {
                f.dialogField("conflictOptions").set(f.dialog,f.options);
                f.dialogField("conflictForm").set(f.dialog,invoke(f.dialog,"formState",new Class<?>[0]));
            }
            requestFilePermission(f,resolve);
            PendingFilePermissionShadow.reply.accept(false);
            assertNoSyncStarted();
            assertEquals(f.dialog.getString(R.string.webdav_permission_denied),f.view.status.getText().toString());
        }
    }
    @Test @Config(shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class,PendingFilePermissionShadow.class})
    public void deniedFilesFromAChangedFormSavedOptionsOrClosedDialogDoNotStartPc() throws Exception {
        for (int scenario=0;scenario<3;scenario++) try (RecoveryFixture f=new RecoveryFixture(fileSyncOptions(WebDavModule.CONFIG,true,false,true))) {
            requestFilePermission(f,false);
            if (scenario==0) f.view.endpoint.setText("");
            if (scenario==1) f.cached.set(null,fileSyncOptions(WebDavModule.CONFIG,true,false,true));
            if (scenario==2) f.dialog.dismissNow();
            PendingFilePermissionShadow.reply.accept(false);
            assertNoSyncStarted();
        }
    }
    private static WebDavSettings.Options fileSyncOptions(WebDavModule module,boolean sharing,boolean encrypted,boolean favorites) {
        return new WebDavSettings.Options("https://example.invalid/","","",encrypted ? "synthetic" : "",
                true,false,encrypted,java.util.EnumSet.of(module),sharing,false,false,favorites);
    }
    private void requestFilePermission(RecoveryFixture f,boolean resolve) throws Exception {
        RecoveryPermissionShadow.granted=false;
        invoke(f.dialog,"run",new Class<?>[]{boolean.class},resolve);
        assertNotNull(PendingFilePermissionShadow.reply);
        assertEquals(f.dialog.getString(R.string.webdav_permission_needed),f.view.status.getText().toString());
    }
    private static void assertNoSyncStarted() {
        assertEquals(0,RecoveryManagerShadow.pcOnlySyncs);
        assertEquals(0,RecoveryManagerShadow.syncs);
        assertEquals(0,RecoveryManagerShadow.rebuilds);
    }
    private static void assertPcOnlyRun(RecoveryFixture f,String reason) {
        assertEquals(1,RecoveryManagerShadow.pcOnlySyncs);
        assertEquals(0,RecoveryManagerShadow.syncs);
        assertEquals(0,RecoveryManagerShadow.rebuilds);
        assertSame(f.options,RecoveryManagerShadow.pcOptions);
        assertEquals(reason,RecoveryManagerShadow.androidReason);
    }
    @Test public void deniedAndStalePermissionCallbacksNeverStartAndPreserveForm() throws Exception {
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        DialogWebdavSyncBinding binding=inflate(); binding.endpoint.setText("draft endpoint");
        java.lang.reflect.Field view=dialog.getClass().getDeclaredField("binding"); view.setAccessible(true); view.set(dialog,binding);
        java.lang.reflect.Field pending=dialog.getClass().getDeclaredField("permissionPending"); pending.setAccessible(true); pending.set(dialog,true);
        java.lang.reflect.Method callback=dialog.getClass().getDeclaredMethod("onFilePermission",int.class,WebDavSettings.Options.class,String[].class,boolean.class,boolean.class); callback.setAccessible(true);
        callback.invoke(dialog,1,null,null,true,false);
        assertTrue((Boolean)pending.get(dialog));
        java.lang.reflect.Field added=androidx.fragment.app.Fragment.class.getDeclaredField("mAdded"); added.setAccessible(true); added.set(dialog,true);
        java.lang.reflect.Field host=androidx.fragment.app.Fragment.class.getDeclaredField("mHost"); host.setAccessible(true);
        host.set(dialog,new androidx.fragment.app.FragmentHostCallback<Object>(binding.getRoot().getContext(),new android.os.Handler(android.os.Looper.getMainLooper()),0) {
            @Override public Object onGetHost() { return this; }
        });
        callback.invoke(dialog,0,null,null,false,false);
        assertFalse((Boolean)pending.get(dialog));
        assertEquals("draft endpoint",binding.endpoint.getText().toString());
        assertEquals(binding.getRoot().getContext().getString(R.string.webdav_permission_denied),binding.status.getText().toString());
        callback.invoke(dialog,0,null,null,true,false);
        assertEquals(binding.getRoot().getContext().getString(R.string.webdav_permission_denied),binding.status.getText().toString());
        java.lang.reflect.Field cached=WebDavSettings.class.getDeclaredField("cached"); cached.setAccessible(true); Object previous=cached.get(null);
        try {
            cached.set(null,WebDavSettings.defaults()); pending.set(dialog,true);
            callback.invoke(dialog,0,null,null,true,false);
            assertEquals(binding.getRoot().getContext().getString(R.string.webdav_selection_changed),binding.status.getText().toString());
        } finally { cached.set(null,previous); }
        java.lang.reflect.Method render=dialog.getClass().getDeclaredMethod("render",WebDavRunResult.class); render.setAccessible(true);
        render.invoke(dialog,new WebDavRunResult(false,421,0,0,java.util.Collections.emptyList(),java.util.Arrays.asList("spider: absent source; deletion inference disabled"),"WebDAV sync completed with warnings"));
        assertTrue(binding.status.getText().toString().contains("Partially completed"));
        assertTrue(((android.widget.TextView)binding.conflicts.getChildAt(0)).getText().toString().contains("missing or unmounted"));
        view.set(dialog,null); pending.set(dialog,true);
        callback.invoke(dialog,0,null,null,true,false);
        assertTrue((Boolean)pending.get(dialog));
    }
    @Test public void masterSettingDescriptionScopesWebDavToViewingHistoryOnly() {
        RuntimeEnvironment.setQualifiers("en");
        String en=RuntimeEnvironment.getApplication().getString(R.string.viewing_record_sync_master_desc);
        assertTrue(en,en.contains("WebDAV viewing history"));
        assertTrue(en,en.contains("PC"));
        assertTrue(en,en.contains("remote sync"));
        assertTrue(en,en.contains("webhook"));
        RuntimeEnvironment.setQualifiers("zh-rCN");
        String cn=RuntimeEnvironment.getApplication().getString(R.string.viewing_record_sync_master_desc);
        assertTrue(cn,cn.contains("WebDAV 观看历史"));
        assertTrue(cn,cn.contains("PC"));
        assertTrue(cn,cn.contains("远端同步"));
        assertTrue(cn,cn.contains("Webhook"));
        RuntimeEnvironment.setQualifiers("zh-rTW");
        String tw=RuntimeEnvironment.getApplication().getString(R.string.viewing_record_sync_master_desc);
        assertTrue(tw,tw.contains("WebDAV 觀看歷史"));
        assertTrue(tw,tw.contains("PC"));
        assertTrue(tw,tw.contains("遠端同步"));
        assertTrue(tw,tw.contains("Webhook"));
    }
    @Test public void globalViewingRecordSyncOffShowsPausedUiAcrossModesAndOnRestoresLabels() throws Exception {
        com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(false);
        DialogWebdavSyncBinding view=inflate();
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=dialog(view);
        invoke(dialog,"initEvent",new Class<?>[0]);
        Context ctx=view.getRoot().getContext();
        // Plain + PC sharing ON + PC history checked
        view.pcSharing.setChecked(true);
        view.pcHistory.setChecked(true);
        invoke(dialog,"refreshHistorySyncState",new Class<?>[0]);
        assertEquals(View.VISIBLE,view.historyWarning.getVisibility());
        assertEquals(View.VISIBLE,view.openViewingRecordSync.getVisibility());
        assertTrue(view.openViewingRecordSync.isEnabled());
        assertTrue(view.openViewingRecordSync.isFocusable());
        assertEquals(ctx.getString(R.string.webdav_pc_history_paused),view.pcHistory.getText().toString());
        assertEquals(ctx.getString(R.string.webdav_history_paused),view.history.getText().toString());
        // Encrypted ON keeps PC sharing blocked while global history notice stays truthful
        view.encrypted.setChecked(true);
        invoke(dialog,"refreshHistorySyncState",new Class<?>[0]);
        assertFalse(view.pcSharing.isEnabled());
        assertFalse(view.pcHistory.isEnabled());
        assertEquals(ctx.getString(R.string.webdav_pc_encryption_blocked),view.pcWarning.getText().toString());
        assertEquals(View.VISIBLE,view.historyWarning.getVisibility());
        assertEquals(View.VISIBLE,view.openViewingRecordSync.getVisibility());
        // Back to plain, sharing OFF, other-categories-only
        view.encrypted.setChecked(false);
        view.pcSharing.setChecked(false);
        invoke(dialog,"refreshHistorySyncState",new Class<?>[0]);
        assertFalse(view.pcHistory.isEnabled());
        assertEquals(View.VISIBLE,view.historyWarning.getVisibility());
        view.pcSharing.setChecked(true);
        view.pcHistory.setChecked(false);
        view.pcFavorites.setChecked(true);
        invoke(dialog,"refreshHistorySyncState",new Class<?>[0]);
        assertEquals(ctx.getString(R.string.webdav_pc_favorites),view.pcFavorites.getText().toString());
        assertEquals(ctx.getString(R.string.webdav_pc_history_paused),view.pcHistory.getText().toString());
        // Turning global ON restores original labels and hides notice/button
        com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(true);
        invoke(dialog,"refreshHistorySyncState",new Class<?>[0]);
        assertEquals(View.GONE,view.historyWarning.getVisibility());
        assertEquals(View.GONE,view.openViewingRecordSync.getVisibility());
        assertFalse(view.openViewingRecordSync.isEnabled());
        assertFalse(view.openViewingRecordSync.isFocusable());
        assertEquals(ctx.getString(R.string.webdav_pc_history),view.pcHistory.getText().toString());
        assertEquals(ctx.getString(R.string.webdav_history),view.history.getText().toString());
    }
    @Test @Config(qualifiers="en",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class,ResUtilMetricsShadow.class})
    public void realViewingRecordSyncDialogToggleUpdatesParentPreservesDraftsAndHandlesLifecycle() throws Exception {
        com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(false);
        java.lang.reflect.Field cached=WebDavSettings.class.getDeclaredField("cached"); cached.setAccessible(true);
        Object oldOptions=cached.get(null);
        WebDavSettings.Options initial=new WebDavSettings.Options("https://example.invalid/webdav/","","","",true,false,false,
                java.util.EnumSet.of(WebDavModule.HISTORY,WebDavModule.KEEP),true,true,false,true);
        RecoveryManagerShadow.syncs=RecoveryManagerShadow.rebuilds=RecoveryManagerShadow.cancels=RecoveryManagerShadow.pcOnlySyncs=0;
        RecoveryManagerShadow.busy=false; RecoveryManagerShadow.pending=null;
        org.robolectric.android.controller.ActivityController<androidx.fragment.app.FragmentActivity> controller=
                org.robolectric.Robolectric.buildActivity(androidx.fragment.app.FragmentActivity.class);
        controller.get().setTheme(R.style.Theme_App);
        try {
            cached.set(null,initial);
            controller.setup();
            com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
            dialog.setShowsDialog(false);
            controller.get().getSupportFragmentManager().beginTransaction().add(dialog,"webdav-nested-test").commitNow();
            java.lang.reflect.Field bindingField=dialog.getClass().getDeclaredField("binding"); bindingField.setAccessible(true);
            DialogWebdavSyncBinding view=(DialogWebdavSyncBinding)bindingField.get(dialog);
            // Populate unsaved form drafts including credentials and checked options
            view.endpoint.setText("https://draft.invalid/dav/");
            view.anonymous.setChecked(false);
            view.username.setText("draft-user");
            view.password.setText("draft-secret-pw");
            view.encrypted.setChecked(true);
            view.passphrase.setText("draft-passphrase");
            view.encrypted.setChecked(false);
            view.pcSharing.setChecked(true);
            view.pcHistory.setChecked(true);
            view.pcFavorites.setChecked(true);
            view.history.setChecked(true);
            assertEquals(View.VISIBLE,view.openViewingRecordSync.getVisibility());
            assertTrue(view.openViewingRecordSync.requestFocus());
            // Open real ViewingRecordSyncDialog; must not silently enable or sync
            view.openViewingRecordSync.performClick();
            controller.get().getSupportFragmentManager().executePendingTransactions();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            assertFalse(com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled());
            assertNoSyncStarted();
            // Duplicate click while open must not open a second instance
            view.openViewingRecordSync.performClick();
            controller.get().getSupportFragmentManager().executePendingTransactions();
            java.util.List<com.fongmi.android.tv.ui.dialog.ViewingRecordSyncDialog> opened=new java.util.ArrayList<>();
            for (androidx.fragment.app.Fragment f : controller.get().getSupportFragmentManager().getFragments()) {
                if (f instanceof com.fongmi.android.tv.ui.dialog.ViewingRecordSyncDialog) opened.add((com.fongmi.android.tv.ui.dialog.ViewingRecordSyncDialog)f);
            }
            assertEquals(1,opened.size());
            // Dismiss without toggling: remains paused, preserves drafts, restores focus, no autosync
            opened.get(0).dismissNow();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            assertFalse(com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled());
            assertEquals(View.VISIBLE,view.historyWarning.getVisibility());
            assertEquals(View.VISIBLE,view.openViewingRecordSync.getVisibility());
            assertTrue(view.openViewingRecordSync.hasFocus());
            assertNoSyncStarted();
            // Re-open, manually toggle master switch ON inside real ViewingRecordSyncDialog, then dismiss
            view.openViewingRecordSync.performClick();
            controller.get().getSupportFragmentManager().executePendingTransactions();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            com.fongmi.android.tv.ui.dialog.ViewingRecordSyncDialog nested=null;
            for (androidx.fragment.app.Fragment f : controller.get().getSupportFragmentManager().getFragments()) {
                if (f instanceof com.fongmi.android.tv.ui.dialog.ViewingRecordSyncDialog) nested=(com.fongmi.android.tv.ui.dialog.ViewingRecordSyncDialog)f;
            }
            assertNotNull(nested);
            android.view.ViewGroup content=nested.getDialog().findViewById(R.id.content);
            assertNotNull(content);
            // Child 0 = section title, child 1 = master switch row -> header (0) -> toggle button (1)
            android.view.ViewGroup masterRow=(android.view.ViewGroup)content.getChildAt(1);
            android.view.ViewGroup header=(android.view.ViewGroup)masterRow.getChildAt(0);
            android.view.View toggle=header.getChildAt(1);
            toggle.performClick();
            assertTrue(com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled());
            nested.dismissNow();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            // Parent updated without autosync or dropping any drafts
            assertEquals(View.GONE,view.historyWarning.getVisibility());
            assertEquals(View.GONE,view.openViewingRecordSync.getVisibility());
            assertFalse(view.openViewingRecordSync.isEnabled());
            assertFalse(view.openViewingRecordSync.isFocusable());
            assertEquals(controller.get().getString(R.string.webdav_pc_history),view.pcHistory.getText().toString());
            assertEquals(controller.get().getString(R.string.webdav_history),view.history.getText().toString());
            assertTrue(view.pcHistory.hasFocus());
            assertEquals("https://draft.invalid/dav/",view.endpoint.getText().toString());
            assertEquals("draft-user",view.username.getText().toString());
            assertEquals("draft-secret-pw",view.password.getText().toString());
            assertEquals("draft-passphrase",view.passphrase.getText().toString());
            assertTrue(view.pcSharing.isChecked());
            assertTrue(view.pcHistory.isChecked());
            assertTrue(view.pcFavorites.isChecked());
            assertTrue(view.history.isChecked());
            assertSame(initial,cached.get(null));
            assertNoSyncStarted();
            // Stale callback after onDestroyView must be a safe no-op
            java.lang.reflect.Field genField=dialog.getClass().getDeclaredField("viewGeneration"); genField.setAccessible(true);
            int oldGen=genField.getInt(dialog);
            dialog.onDestroyView();
            invoke(dialog,"onViewingRecordSyncClosed",new Class<?>[]{int.class},oldGen);
            assertNoSyncStarted();
        } finally {
            controller.pause().stop().destroy();
            cached.set(null,oldOptions);
        }
    }
    @Test @Config(qualifiers="en",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void historyPausedResultsUpdateHeadlinesSuppressTimestampAndFollowRunFactInEnglish() throws Exception {
        assertHistoryPausedResultMatrix();
    }
    @Test @Config(qualifiers="zh-rCN",shadows={RecoveryManagerShadow.class,RecoveryPermissionShadow.class})
    public void historyPausedResultsUpdateHeadlinesSuppressTimestampAndFollowRunFactInChinese() throws Exception {
        assertHistoryPausedResultMatrix();
    }
    private void assertHistoryPausedResultMatrix() throws Exception {
        java.lang.reflect.Field successField=WebDavSettings.class.getDeclaredField("success"); successField.setAccessible(true);
        long prevSuccess=successField.getLong(null);
        try (RecoveryFixture f=new RecoveryFixture()) {
            Context ctx=f.view.getRoot().getContext();
            String never=ctx.getString(R.string.webdav_never);
            successField.setLong(null,0L);
            invoke(f.dialog,"updateLastSuccess",new Class<?>[0]);
            assertEquals(never,f.view.lastSuccess.getText().toString());
            // 1) Android v3 success + historyPaused: headline changes (no generic complete), counts retained, timestamp suppressed
            com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(false);
            successField.setLong(null,1700000000000L);
            WebDavRunResult v3Paused=new WebDavRunResult(true,4,1,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"").withHistoryPaused(true);
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},v3Paused);
            String status=f.view.status.getText().toString();
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_success_history_paused)));
            assertFalse(status,status.contains(ctx.getString(R.string.webdav_success)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_result,4,1,0)));
            assertEquals(never,f.view.lastSuccess.getText().toString());
            // 2) Android v3 NOT paused + PC success + PC historyPaused (even when skipped > 0): PC headline changes, no unproven skip hint, timestamp STILL suppressed!
            WebDavRunResult pcPaused=new WebDavRunResult(true,3,0,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"")
                    .withPc(WebDavPcRunResult.complete(0,1,0,36,0).withHistoryPaused(true));
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},pcPaused);
            status=f.view.status.getText().toString();
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_android_summary,ctx.getString(R.string.webdav_success))));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_success_history_paused)));
            assertFalse(status,status.contains(ctx.getString(R.string.webdav_pc_success)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_counts,0,1,0,36,0)));
            assertFalse(status,status.contains("LAN") || status.contains("内网订阅"));
            assertEquals(never,f.view.lastSuccess.getText().toString());
            // 3) PC history-only privacy failure WITH historyPaused=true vs WITHOUT historyPaused (unavailable epoch while global ON)
            WebDavRunResult pcPrivacyPaused=WebDavRunResult.androidNotSelected().withPc(WebDavPcRunResult.failed("pc_privacy").withHistoryPaused(true));
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},pcPrivacyPaused);
            status=f.view.status.getText().toString();
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_failure)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_privacy_history_paused)));
            com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(true);
            WebDavRunResult pcPrivacyEpoch=WebDavRunResult.androidNotSelected().withPc(WebDavPcRunResult.failed("pc_privacy"));
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},pcPrivacyEpoch);
            status=f.view.status.getText().toString();
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_failure)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_privacy)));
            assertFalse(status,status.contains(ctx.getString(R.string.webdav_pc_privacy_history_paused)));
            // 4) Failure + paused keeps failure priority for both Android and PC
            WebDavRunResult failedBoth=WebDavRunResult.failed("network",null).withHistoryPaused(true)
                    .withPc(WebDavPcRunResult.failed("pc_read").withHistoryPaused(true));
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},failedBoth);
            status=f.view.status.getText().toString();
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_error_network)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_history_paused_run)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_result_unknown)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_failure)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_read)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_history_paused_run)));
            // 5) Conflicts + paused keeps conflict priority for both Android and PC
            WebDavConflict conflict=new WebDavConflict("keep:1",WebDavModule.KEEP,"aaaa1111bbbb","cccc2222dddd","keep:1",true,1700000000000L,1700000001000L,false,false);
            WebDavRunResult conflictPaused=new WebDavRunResult(false,1,0,0,java.util.Collections.singletonList(conflict),java.util.Collections.emptyList(),"WebDAV sync has conflicts")
                    .withHistoryPaused(true).withPc(WebDavPcRunResult.complete(1,2,0,3,2).withHistoryPaused(true));
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},conflictPaused);
            status=f.view.status.getText().toString();
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_conflicts_pending)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_history_paused_run)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_partial)));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_history_paused_run)));
            assertEquals(View.VISIBLE,f.view.resolve.getVisibility());
            // 6) Old run result vs current setting different (both directions)
            com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(true);
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},v3Paused);
            assertEquals(View.GONE,f.view.historyWarning.getVisibility());
            assertTrue(f.view.status.getText().toString().contains(ctx.getString(R.string.webdav_success_history_paused)));
            assertEquals(never,f.view.lastSuccess.getText().toString());
            // Non-paused run (e.g. other-categories-only) while current global is OFF renders complete & updates timestamp
            com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(false);
            WebDavRunResult otherOnly=new WebDavRunResult(true,2,1,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"")
                    .withPc(WebDavPcRunResult.complete(1,2,0,0,0));
            invoke(f.dialog,"render",new Class<?>[]{WebDavRunResult.class},otherOnly);
            assertEquals(View.VISIBLE,f.view.historyWarning.getVisibility());
            status=f.view.status.getText().toString();
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_android_summary,ctx.getString(R.string.webdav_success))));
            assertTrue(status,status.contains(ctx.getString(R.string.webdav_pc_success)));
            assertFalse(status,status.contains(ctx.getString(R.string.webdav_pc_success_history_paused)));
            assertNotEquals(never,f.view.lastSuccess.getText().toString());
        } finally {
            successField.setLong(null,prevSuccess);
        }
    }
    @Test public void tvArrowsVisitOpenViewingRecordSyncWhenOffAndSkipWhenOn() throws Exception {
        com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(false);
        DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
        invoke(dialog,"initEvent",new Class<?>[0]);
        invoke(dialog,"configureTvFields",new Class<?>[]{DialogWebdavSyncBinding.class},view);
        view.pcSharing.performClick();
        invoke(dialog,"refreshHistorySyncState",new Class<?>[0]);
        assertDpadFocus(view.pcFavorites,android.view.KeyEvent.KEYCODE_DPAD_DOWN,view.openViewingRecordSync);
        assertDpadFocus(view.openViewingRecordSync,android.view.KeyEvent.KEYCODE_DPAD_DOWN,view.selectAll);
        assertDpadFocus(view.selectAll,android.view.KeyEvent.KEYCODE_DPAD_UP,view.openViewingRecordSync);
        assertDpadFocus(view.openViewingRecordSync,android.view.KeyEvent.KEYCODE_DPAD_UP,view.pcFavorites);
        com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(true);
        invoke(dialog,"refreshHistorySyncState",new Class<?>[0]);
        assertDpadFocus(view.pcFavorites,android.view.KeyEvent.KEYCODE_DPAD_DOWN,view.selectAll);
        assertDpadFocus(view.selectAll,android.view.KeyEvent.KEYCODE_DPAD_UP,view.pcFavorites);
    }
    @Test @Config(sdk=28,qualifiers="zh-rCN-w360dp-h800dp-notnight-xhdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void captureBlockedHistoryNativeViews() throws Exception {
        com.fongmi.android.tv.playback.ViewingRecordSyncStore.setEnabled(false);
        java.io.File directory=new java.io.File("build/reports/webdav-ui");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        captureBlockedHistorySnapshot(directory,"after-history-paused-phone-zh-day.png","zh-rCN-w360dp-h800dp-notnight-xhdpi",720,1600,false);
        captureBlockedHistorySnapshot(directory,"after-history-paused-tv-zh-night.png","zh-rCN-w960dp-h1080dp-night-mdpi",960,1080,true);
    }
    private static void jumpAllDrawables(View view) {
        view.jumpDrawablesToCurrentState();
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group=(android.view.ViewGroup)view;
            for (int i=0;i<group.getChildCount();i++) jumpAllDrawables(group.getChildAt(i));
        }
    }
    private void captureBlockedHistorySnapshot(java.io.File directory,String fileName,String qualifiers,int widthPx,int heightPx,boolean focusAction) throws Exception {
        RuntimeEnvironment.setQualifiers(qualifiers);
        Context context=new ContextThemeWrapper(RuntimeEnvironment.getApplication(),R.style.Theme_App);
        DialogWebdavSyncBinding view=DialogWebdavSyncBinding.inflate(LayoutInflater.from(context));
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=dialog(view);
        invoke(dialog,"initEvent",new Class<?>[0]);
        view.title.setTextSize(20); view.title.setTypeface(null,android.graphics.Typeface.BOLD);
        view.endpoint.setText("https://example.invalid/webdav/");
        view.username.setText("fixture-user");
        view.pcSharing.setChecked(true);
        view.pcHistory.setChecked(true);
        view.pcSubscriptions.setChecked(true);
        view.pcFavorites.setChecked(true);
        view.history.setChecked(true);
        invoke(dialog,"refreshHistorySyncState",new Class<?>[0]);
        WebDavRunResult blockedRun=new WebDavRunResult(true,5,0,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"")
                .withHistoryPaused(true)
                .withPc(WebDavPcRunResult.complete(0,1,0,36,0).withHistoryPaused(true));
        invoke(dialog,"render",new Class<?>[]{WebDavRunResult.class},blockedRun);
        androidx.core.widget.NestedScrollView root=view.getRoot();
        android.widget.FrameLayout viewport=new android.widget.FrameLayout(context);
        int surface=context.getColor(R.color.webhtv_color_surface_container_high);
        viewport.setBackgroundColor(surface);
        viewport.addView(root,new android.widget.FrameLayout.LayoutParams(widthPx,heightPx));
        if (focusAction) {
            view.openViewingRecordSync.setFocusableInTouchMode(true);
            assertTrue(view.openViewingRecordSync.requestFocus());
        }
        viewport.measure(View.MeasureSpec.makeMeasureSpec(widthPx,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(heightPx,View.MeasureSpec.EXACTLY));
        viewport.layout(0,0,widthPx,heightPx);
        float density=context.getResources().getDisplayMetrics().density;
        int maxScroll=Math.max(0,root.getChildAt(0).getHeight()-heightPx);
        int scrollY=Math.min(maxScroll,Math.max(0,view.pcSharing.getTop()-Math.round(16*density)));
        root.scrollTo(0,scrollY);
        jumpAllDrawables(viewport);
        assertEquals(View.VISIBLE,view.historyWarning.getVisibility());
        assertEquals(View.VISIBLE,view.openViewingRecordSync.getVisibility());
        assertTrue(view.openViewingRecordSync.getHeight()>=view.openViewingRecordSync.getMinimumHeight());
        for (View visible : new View[]{view.pcSharing,view.pcHistory,view.historyWarning,view.openViewingRecordSync,view.history}) {
            int topInViewport=visible.getTop()-scrollY;
            int bottomInViewport=visible.getBottom()-scrollY;
            assertTrue("View out of viewport top: "+visible+" top="+topInViewport,topInViewport>=0);
            assertTrue("View out of viewport bottom: "+visible+" bottom="+bottomInViewport+" height="+heightPx,bottomInViewport<=heightPx);
        }
        for (android.widget.TextView tv : new android.widget.TextView[]{view.pcHistory,view.historyWarning,view.openViewingRecordSync,view.history,view.status}) {
            assertTrue(tv.getHeight()>0);
            android.text.Layout layout=tv.getLayout();
            assertNotNull(layout);
            assertTrue(layout.getLineCount()>=1);
            assertEquals(0,layout.getEllipsisCount(layout.getLineCount()-1));
        }
        android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(widthPx,heightPx,android.graphics.Bitmap.Config.ARGB_8888);
        viewport.draw(new android.graphics.Canvas(bitmap));
        int topBgPixel=bitmap.getPixel(widthPx/2,4);
        assertEquals("Top viewport surface should match dialog surface (no black scroll gap)",surface,topBgPixel);
        System.out.println("CAPTURE_METRICS "+fileName+" size="+widthPx+"x"+heightPx+" scrollY="+scrollY
                +" surface=#"+Integer.toHexString(surface)
                +" pcHistoryLines="+view.pcHistory.getLayout().getLineCount()
                +" warningLines="+view.historyWarning.getLayout().getLineCount()
                +" buttonLines="+view.openViewingRecordSync.getLayout().getLineCount()
                +" pcSharingY=["+(view.pcSharing.getTop()-scrollY)+","+(view.pcSharing.getBottom()-scrollY)+"]"
                +" warningY=["+(view.historyWarning.getTop()-scrollY)+","+(view.historyWarning.getBottom()-scrollY)+"]"
                +" buttonY=["+(view.openViewingRecordSync.getTop()-scrollY)+","+(view.openViewingRecordSync.getBottom()-scrollY)+"]"
                +" historyY=["+(view.history.getTop()-scrollY)+","+(view.history.getBottom()-scrollY)+"]");
        java.io.File image=new java.io.File(directory,fileName);
        try (java.io.FileOutputStream output=new java.io.FileOutputStream(image)) {
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output));
        } finally {
            bitmap.recycle();
        }
        assertTrue(image.isFile() && image.length()>0);
    }
}
