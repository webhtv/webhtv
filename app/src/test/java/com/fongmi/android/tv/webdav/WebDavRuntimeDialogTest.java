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
        static int syncs, rebuilds, cancels;
        static boolean busy;
        static WebDavSyncManager.Callback pending;
        @org.robolectric.annotation.Implementation protected boolean isRunning() { return busy; }
        @org.robolectric.annotation.Implementation protected void sync(WebDavSyncManager.Callback callback) { syncs++; busy=true; pending=callback; }
        @org.robolectric.annotation.Implementation protected void rebuild(WebDavSyncManager.Callback callback) { rebuilds++; busy=true; pending=callback; }
        @org.robolectric.annotation.Implementation protected void cancel() { cancels++; busy=false; }
        static void finish(String message) {
            WebDavSyncManager.Callback callback=pending; pending=null; busy=false;
            callback.onComplete(WebDavRunResult.failed(message,null));
        }
    }
    @org.robolectric.annotation.Implements(value=com.fongmi.android.tv.setting.Setting.class, isInAndroidSdk=false)
    public static class RecoveryPermissionShadow {
        @org.robolectric.annotation.Implementation protected static boolean hasFileAccess() { return true; }
    }
    private final class RecoveryFixture implements AutoCloseable {
        final java.lang.reflect.Field cached=WebDavSettings.class.getDeclaredField("cached");
        final Object oldOptions;
        final WebDavSettings.Options options=new WebDavSettings.Options("https://example.invalid/", "", "", "",true,false,false,java.util.EnumSet.of(WebDavModule.KEEP));
        final org.robolectric.android.controller.ActivityController<androidx.fragment.app.FragmentActivity> controller;
        final com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        final DialogWebdavSyncBinding view;
        RecoveryFixture() throws Exception {
            com.github.catvod.Init.set(RuntimeEnvironment.getApplication());
            RecoveryManagerShadow.syncs=RecoveryManagerShadow.rebuilds=RecoveryManagerShadow.cancels=0;
            RecoveryManagerShadow.busy=false; RecoveryManagerShadow.pending=null;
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
            assertEquals(android.graphics.Color.WHITE,cancel.getCurrentTextColor());
            assertEquals(android.graphics.Color.rgb(32,33,36),rebuild.getCurrentTextColor());
            assertTrue(rebuild.requestFocus());
            assertEquals(android.graphics.Color.WHITE,rebuild.getCurrentTextColor());
            assertEquals(android.graphics.Color.rgb(32,33,36),cancel.getCurrentTextColor());
            android.graphics.drawable.Drawable background=prompt.getWindow().getDecorView().getBackground();
            while(background instanceof android.graphics.drawable.InsetDrawable) background=((android.graphics.drawable.InsetDrawable)background).getDrawable();
            assertTrue(background instanceof android.graphics.drawable.GradientDrawable);
            assertEquals(android.graphics.Color.WHITE,((android.graphics.drawable.GradientDrawable)background).getColor().getDefaultColor());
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
        Context context=new ContextThemeWrapper(RuntimeEnvironment.getApplication(),com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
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
    @Test public void actionButtonsUseExistingReadableFocusedPalette() {
        DialogWebdavSyncBinding view=inflate();
        int[] enabled={android.R.attr.state_enabled};
        int[] focused={android.R.attr.state_enabled,android.R.attr.state_focused};
        for(com.google.android.material.button.MaterialButton button:new com.google.android.material.button.MaterialButton[]{view.save,view.sync,view.cancel,view.close,view.resolve}) {
            assertEquals(0xff174ea6,button.getTextColors().getColorForState(enabled,0));
            assertEquals(0xffe8f0fe,button.getBackgroundTintList().getColorForState(enabled,0));
            assertEquals(0xff0b57d0,button.getBackgroundTintList().getColorForState(focused,0));
            assertEquals(0xffffffff,button.getTextColors().getColorForState(focused,0));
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
    @Test public void completedResultsRetainConfirmedCounts() throws Exception {
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        DialogWebdavSyncBinding binding=inflate();
        java.lang.reflect.Field view=dialog.getClass().getDeclaredField("binding"); view.setAccessible(true); view.set(dialog,binding);
        java.lang.reflect.Method render=dialog.getClass().getDeclaredMethod("render",WebDavRunResult.class); render.setAccessible(true);
        render.invoke(dialog,new WebDavRunResult(false,7,2,1,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"WebDAV sync completed with warnings"));
        assertTrue(binding.status.getText().toString().contains("Uploaded 7 · Downloaded 2 · Deleted 1"));
    }
    @Test @Config(qualifiers="en") public void englishRecordsAndFileContentTransfersUseSeparateUnits() throws Exception {
        assertRecordAndTransferCounts("Records: Uploaded 606", "File-content transfers this run: Uploads 1 · Downloads 2");
    }
    @Test @Config(qualifiers="zh-rCN") public void chineseRecordsAndFileContentTransfersUseSeparateUnits() throws Exception {
        assertRecordAndTransferCounts("条目：已上传 606 条", "本轮文件内容传输：上传 1 次 · 下载 2 次");
    }
    private void assertRecordAndTransferCounts(String records, String transfers) throws Exception {
        DialogWebdavSyncBinding view=inflate(); Object dialog=dialog(view);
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
        assertTrue(status,status.contains(context.getString(R.string.webdav_result,0,0,0)));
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
}
