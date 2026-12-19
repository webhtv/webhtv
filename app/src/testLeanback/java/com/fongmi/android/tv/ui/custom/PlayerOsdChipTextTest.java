package com.fongmi.android.tv.ui.custom;

import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = PlayerOsdChipTextTest.ChipTextObserver.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdChipTextTest {

    private java.lang.reflect.Field cacheField;
    private String originalChipText;

    @Before
    public void resetChipTextCache() throws Exception {
        try {
            cacheField = PlayerOsdController.class.getDeclaredField("cachedChipText");
            cacheField.setAccessible(true);
            originalChipText = (String) cacheField.get(null);
            cacheField.set(null, null);
        } catch (NoSuchFieldException ignored) {
            cacheField = null;
        }
        ChipTextObserver.joins = 0;
    }

    @After
    public void restoreChipTextCache() throws Exception {
        if (cacheField != null) cacheField.set(null, originalChipText);
        ChipTextObserver.joins = 0;
    }

    @Test
    public void repeatedRefreshesReuseTheSameChipLineWithoutChangingItsText() {
        Fixture fixture = new Fixture();
        String expected = "hardware " + visibleValue(Build.HARDWARE) + " / board " + visibleValue(Build.BOARD);

        for (int i = 0; i < 5; i++) {
            String chipText = ReflectionHelpers.callInstanceMethod(fixture.controller, "getChipText");
            assertEquals(expected, chipText);
        }

        assertEquals("a stable device-information line should be assembled only once", 1, ChipTextObserver.joins);
    }

    private String visibleValue(String value) {
        return value == null || value.isEmpty() ? "-" : value;
    }

    private static final class Fixture {
        final PlayerOsdController controller;

        Fixture() {
            var context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            View root = LayoutInflater.from(context).inflate(R.layout.view_player_osd, null, false);
            TextView diagnostics = root.findViewById(R.id.osdDiagnostics);
            controller = new PlayerOsdController(root, root.findViewById(R.id.osdTopLeft), root.findViewById(R.id.osdTopRight),
                    root.findViewById(R.id.osdBottomLeft), root.findViewById(R.id.osdBottomRight), diagnostics,
                    root.findViewById(R.id.osdMiniProgress), new PlayerOsdController.Source() {
                        @Override
                        public com.fongmi.android.tv.player.PlayerManager getPlayer() { return null; }

                        @Override
                        public String getTitle() { return ""; }
                    }, 14f);
        }
    }

    @Implements(PlayerOsdController.class)
    public static class ChipTextObserver {
        static int joins;
        @RealObject PlayerOsdController real;

        @Implementation
        protected String join(String separator, String... values) {
            joins++;
            return Shadow.directlyOn(real, PlayerOsdController.class, "join",
                    ReflectionHelpers.ClassParameter.from(String.class, separator),
                    ReflectionHelpers.ClassParameter.from(String[].class, values));
        }
    }
}
