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
    private DialogWebdavSyncBinding inflate() {
        Context context=new ContextThemeWrapper(RuntimeEnvironment.getApplication(),com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
        return DialogWebdavSyncBinding.inflate(LayoutInflater.from(context));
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
    @Test public void credentialFieldsDisableStateAutofillAndPersonalizedLearning() {
        DialogWebdavSyncBinding view=inflate();
        for(EditText field:new EditText[]{view.endpoint,view.username,view.password,view.passphrase}) {
            assertFalse(field.isSaveEnabled()); assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS,field.getImportantForAutofill());
            assertNotEquals(0,field.getImeOptions() & android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        }
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, view.password.getInputType() & InputType.TYPE_MASK_VARIATION);
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, view.passphrase.getInputType() & InputType.TYPE_MASK_VARIATION);
    }
}
