package com.fongmi.android.tv.metadata;

import org.junit.Test;
import org.w3c.dom.Element;
import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import static org.junit.Assert.*;

/** Source/layout contracts; physical input and persisted preference tests run on device. */
public class MetadataFieldRulesUiTest {
    private Path root() { return Files.isDirectory(Path.of("app/src")) ? Path.of("app/src") : Path.of("src"); }
    private String source(String path) throws Exception {
        Path file = root().resolve(path);
        assertTrue("Missing field rules UI: " + path, Files.exists(file));
        return Files.readString(file);
    }
    @Test public void bothSettingsOpenSharedEditorWithoutMasterGuard() throws Exception {
        for (String path : List.of("mobile/java/com/fongmi/android/tv/ui/fragment/SettingTmdbFragment.java",
                "leanback/java/com/fongmi/android/tv/ui/activity/SettingTmdbActivity.java")) {
            String text = source(path);
            assertTrue(text.contains("mBinding.metadataFieldRules.setOnClickListener"));
            assertTrue(text.contains("MetadataFieldRulesDialog.show("));
            assertFalse(text.contains("metadataFieldRules.setVisibility"));
            assertFalse(text.contains("metadataFieldRules.setEnabled"));
        }
        String tv = source("leanback/java/com/fongmi/android/tv/ui/activity/SettingTmdbActivity.java");
        assertTrue(tv.contains("enabled ? R.id.metadataDouban : R.id.metadataFieldRules"));
        assertTrue(tv.contains("mBinding.metadataFieldRules.setNextFocusUpId(enabled ? R.id.metadataBangumi : R.id.metadataEnabled)"));
        assertTrue(tv.contains("mBinding.tmdbSource.setNextFocusUpId(R.id.metadataFieldRules)"));
    }
    @Test public void editorOnlyWritesFieldPolicyAndPreservesGlobalPreferences() throws Exception {
        String text = source("main/java/com/fongmi/android/tv/ui/dialog/MetadataFieldRulesDialog.java");
        assertTrue(text.contains("MetadataPreferences.setFieldRules("));
        assertTrue(text.contains("MetadataPreferences.fieldRules().withRule(field,"));
        assertTrue(text.contains("MetadataPreferences.resetFieldRules()"));
        for (String forbidden : List.of("setSourceEnabled(", "setEnabled(", "repository.clear(", "Prefers.", "Setting.put"))
            assertFalse(forbidden, text.contains(forbidden));
        assertTrue(text.contains("MetadataFieldRules.supports(field, origin)"));
        assertTrue(text.contains("field == Field.RATING"));
        assertTrue(text.contains("Collections.swap(order,"));
        assertTrue(text.contains("order.remove(origin)"));
        assertTrue(text.contains("order.add(origin)"));
    }
    @Test public void fixedFooterAndTouchSafeDpadControlsRemainOutsideScrollableContent() throws Exception {
        Path path = root().resolve("main/res/layout/dialog_metadata_field_rules.xml");
        assertTrue("Missing bounded editor layout", Files.exists(path));
        var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(path.toFile());
        var nodes = doc.getElementsByTagName("com.google.android.material.button.MaterialButton");
        assertEquals(8, nodes.getLength());
        for (int i = 0; i < nodes.getLength(); i++) {
            Element button = (Element) nodes.item(i);
            assertEquals("true", button.getAttribute("android:focusable"));
            assertEquals("false", button.getAttribute("android:focusableInTouchMode"));
            if (List.of("@+id/reset", "@+id/cancel").contains(button.getAttribute("android:id")))
                assertEquals(doc.getDocumentElement(), button.getParentNode().getParentNode());
        }
        String text = source("main/java/com/fongmi/android/tv/ui/dialog/MetadataFieldRulesDialog.java");
        assertTrue(text.contains("getWindowVisibleDisplayFrame"));
        assertTrue(text.contains("SOFT_INPUT_ADJUST_RESIZE"));
        assertTrue(text.contains("setNextFocusDownId(R.id.reset)"));
        assertTrue(text.contains("setFocusableInTouchMode(false)"));
        assertTrue(text.contains("if (value == dialog) LightDialog.apply(value)"));
        assertTrue(text.contains("focused.requestFocus()"));
    }
    @Test public void orderedEmptyAndRatingRulesRoundTripWithoutChangingOtherFields() {
        var defaults = MetadataFieldRules.defaults();
        var changed = defaults.withRule(MetadataFieldRules.Field.TITLE, new MetadataFieldRules.Rule(
                MetadataFieldRules.Mode.PRIORITY, List.of(MetadataFieldRules.Origin.SOURCE, MetadataFieldRules.Origin.TMDB)));
        changed = changed.withRule(MetadataFieldRules.Field.RATING, new MetadataFieldRules.Rule(MetadataFieldRules.Mode.PRIORITY, List.of()));
        var restored = MetadataFieldRules.fromJson(changed.toJson());
        assertEquals(changed, restored);
        assertEquals(defaults.rule(MetadataFieldRules.Field.OVERVIEW), restored.rule(MetadataFieldRules.Field.OVERVIEW));
        assertTrue(restored.rule(MetadataFieldRules.Field.RATING).order().isEmpty());
    }
}
