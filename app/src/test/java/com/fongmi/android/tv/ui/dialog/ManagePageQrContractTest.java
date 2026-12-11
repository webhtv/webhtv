package com.fongmi.android.tv.ui.dialog;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ManagePageQrContractTest {

    private static Path projectRoot() {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("app/build.gradle"))) dir = dir.getParent();
        if (dir == null) throw new IllegalStateException("project root not found from " + System.getProperty("user.dir"));
        return dir;
    }

    private static String read(String rel) throws Exception {
        return Files.readString(projectRoot().resolve(rel), StandardCharsets.UTF_8);
    }

    @Test
    public void isLanAddressValidatesHostProperly() {
        assertTrue(ManagePageDialog.isLanAddress("http://192.168.1.10:9978/m"));
        assertTrue(ManagePageDialog.isLanAddress("https://10.0.0.5:9979/m"));
        assertTrue(ManagePageDialog.isLanAddress("http://192.168.0.2:9978/m?from=127.0.0.1"));

        assertFalse(ManagePageDialog.isLanAddress(null));
        assertFalse(ManagePageDialog.isLanAddress(""));
        assertFalse(ManagePageDialog.isLanAddress("ftp://192.168.1.10:9978/m"));
        assertFalse(ManagePageDialog.isLanAddress("http://127.0.0.1:9978/m"));
        assertFalse(ManagePageDialog.isLanAddress("http://127.0.1.1:9978/m"));
        assertFalse(ManagePageDialog.isLanAddress("http://localhost:9978/m"));
        assertFalse(ManagePageDialog.isLanAddress("http://0.0.0.0:9978/m"));
        assertFalse(ManagePageDialog.isLanAddress("http://169.254.1.2:9978/m"));
        assertFalse(ManagePageDialog.isLanAddress("http://[::1]:9978/m"));
        assertFalse(ManagePageDialog.isLanAddress("http:///m"));
    }

    @Test
    public void layoutHasQrAreaAndNonFocusableImage() throws Exception {
        String xml = read("app/src/main/res/layout/dialog_manage_page.xml");
        int scroll = xml.indexOf("@+id/contentScroll");
        int qr = xml.indexOf("@+id/qrArea");
        int image = xml.indexOf("@+id/qrImage");
        int footer = xml.indexOf("@+id/footer");
        assertTrue(scroll > 0 && qr > scroll && image > qr && footer > image);
        String qrBlock = xml.substring(qr, footer);
        assertTrue(qrBlock.contains("android:visibility=\"gone\""));
        assertTrue(qrBlock.contains("android:focusable=\"false\""));
        assertTrue(qrBlock.contains("android:focusableInTouchMode=\"false\""));
    }

    @Test
    public void singleSharedDialogCoversBothFlavors() throws Exception {
        for (String flavor : new String[]{"leanback", "mobile"}) {
            String setting = read("app/src/" + flavor + "/java/com/fongmi/android/tv/ui/"
                    + ("leanback".equals(flavor) ? "activity/SettingEnhanceActivity.java" : "fragment/SettingEnhanceFragment.java"));
            assertTrue(flavor + " must call ManagePageDialog.show", setting.contains("ManagePageDialog.show("));
        }
        assertTrue(Files.exists(projectRoot().resolve("app/src/main/java/com/fongmi/android/tv/ui/dialog/ManagePageDialog.java")));
        assertFalse(Files.exists(projectRoot().resolve("app/src/leanback/java/com/fongmi/android/tv/ui/dialog/ManagePageDialog.java")));
        assertFalse(Files.exists(projectRoot().resolve("app/src/mobile/java/com/fongmi/android/tv/ui/dialog/ManagePageDialog.java")));
    }
}
