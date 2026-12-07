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

    private DialogWebdavSyncBinding inflate() {
        Context context=new ContextThemeWrapper(RuntimeEnvironment.getApplication(),R.style.Theme_App);
        return DialogWebdavSyncBinding.inflate(LayoutInflater.from(context));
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
        for(com.google.android.material.button.MaterialButton button:new com.google.android.material.button.MaterialButton[]{view.save,view.sync,view.cancel,view.close,view.resolve}) {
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
        java.lang.reflect.Method navigation=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.class.getDeclaredMethod("configureTvFields",DialogWebdavSyncBinding.class);
        navigation.setAccessible(true); navigation.invoke(null,view);
        assertTrue(view.endpoint.requestFocus());
        view.endpoint.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(view.username.hasFocus());
        view.endpoint.requestFocus(); view.username.setEnabled(false); view.password.setEnabled(false);
        view.endpoint.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(view.passphrase.hasFocus());
        view.passphrase.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(view.anonymous.hasFocus());
        view.passphrase.requestFocus();
        view.passphrase.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_UP));
        assertTrue(view.endpoint.hasFocus());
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

    @Test public void completedResultsRetainConfirmedCounts() throws Exception {
        com.fongmi.android.tv.ui.dialog.WebDavSyncDialog dialog=com.fongmi.android.tv.ui.dialog.WebDavSyncDialog.create();
        DialogWebdavSyncBinding binding=inflate();
        java.lang.reflect.Field view=dialog.getClass().getDeclaredField("binding"); view.setAccessible(true); view.set(dialog,binding);
        java.lang.reflect.Method render=dialog.getClass().getDeclaredMethod("render",WebDavRunResult.class); render.setAccessible(true);
        render.invoke(dialog,new WebDavRunResult(false,7,2,1,java.util.Collections.emptyList(),java.util.Collections.emptyList(),"WebDAV sync completed with warnings"));
        assertTrue(binding.status.getText().toString().contains("Uploaded 7 · Downloaded 2 · Deleted 1"));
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
