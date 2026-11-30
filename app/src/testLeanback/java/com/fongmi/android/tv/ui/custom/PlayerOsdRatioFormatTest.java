package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.PlayerManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Method;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdRatioFormatTest {

    private Locale originalLocale;

    @Before
    public void rememberLocale() {
        originalLocale = Locale.getDefault();
    }

    @After
    public void restoreLocale() {
        Locale.setDefault(originalLocale);
    }

    @Test
    public void controllerReusesOneFormatterForLatestNumericValues() throws Exception {
        Locale.setDefault(Locale.US);
        PlayerOsdController controller = controller();
        assertEquals("1.20x", format(controller, 1.2d));
        Object formatter = formatter(controller);
        assertEquals("0.85x", format(controller, 0.85d));
        assertSame("one controller must reuse its ratio formatter", formatter, formatter(controller));
        assertEquals("1.24x", format(controller, 1.235d));
        assertSame(formatter, formatter(controller));
    }

    @Test
    public void formatterRefreshesItsLocaleAndThenReusesTheReplacement() throws Exception {
        Locale.setDefault(Locale.US);
        PlayerOsdController controller = controller();
        assertEquals("1.25x", format(controller, 1.25d));
        Object usFormatter = formatter(controller);

        Locale.setDefault(Locale.GERMANY);
        assertEquals("1,25x", format(controller, 1.25d));
        Object germanFormatter = formatter(controller);
        assertNotSame("a locale change must refresh decimal formatting symbols", usFormatter, germanFormatter);
        assertEquals("0,85x", format(controller, 0.85d));
        assertSame(germanFormatter, formatter(controller));
    }

    private static PlayerOsdController controller() {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
        View root = LayoutInflater.from(context).inflate(R.layout.view_player_osd, null, false);
        return new PlayerOsdController(root, root.findViewById(R.id.osdTopLeft), root.findViewById(R.id.osdTopRight),
                root.findViewById(R.id.osdBottomLeft), root.findViewById(R.id.osdBottomRight),
                root.findViewById(R.id.osdDiagnostics), root.findViewById(R.id.osdMiniProgress),
                new PlayerOsdController.Source() {
                    @Override
                    public PlayerManager getPlayer() { return null; }

                    @Override
                    public String getTitle() { return ""; }
                }, 14f);
    }

    private static String format(PlayerOsdController controller, double speed) throws Exception {
        Method method;
        try {
            method = PlayerOsdController.class.getDeclaredMethod("formatNetworkProtectionRatio", double.class);
        } catch (NoSuchMethodException missing) {
            fail("the diagnostics ratio formatter must be an instance-owned helper");
            throw missing;
        }
        method.setAccessible(true);
        return (String) method.invoke(controller, speed);
    }

    private static Object formatter(PlayerOsdController controller) {
        Object formatter = ReflectionHelpers.getField(controller, "networkProtectionRatioFormat");
        if (formatter == null) fail("formatting a ratio must establish an instance formatter");
        return formatter;
    }
}
