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
        assertTrue(tv.contains("enabled ? R.id.metadataDouban : R.id.metadataTerms"));
        assertTrue(tv.contains("mBinding.metadataFieldRules.setNextFocusUpId(R.id.metadataTerms)"));
        assertTrue(tv.contains("mBinding.metadataTerms.setNextFocusUpId(enabled ? R.id.metadataWikidata : R.id.metadataEnabled)"));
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
        assertTrue(text.contains("MetadataFieldRules.supportsAggregate(field)"));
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
    @Test public void photoModeHasGenericWordingWithoutChangingRatingCopy() throws Exception {
        for (String locale : List.of("values", "values-zh-rCN")) {
            var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                    root().resolve("main/res/" + locale + "/metadata_fields.xml").toFile());
            var strings = doc.getElementsByTagName("string");
            String rating = "", generic = "";
            for (int i = 0; i < strings.getLength(); i++) {
                Element item = (Element) strings.item(i);
                if (item.getAttribute("name").equals("metadata_fields_mode")) rating = item.getTextContent();
                if (item.getAttribute("name").equals("metadata_fields_generic_mode")) generic = item.getTextContent();
            }
            assertTrue(rating.contains(locale.equals("values") ? "Rating mode" : "评分模式"));
            assertTrue("Missing generic mode for photos", generic.contains("%1$s"));
            assertFalse(generic.contains("Rating"));
            assertFalse(generic.contains("评分"));
        }
        var rules = MetadataFieldRules.defaults();
        assertEquals(List.of(MetadataFieldRules.Origin.TMDB, MetadataFieldRules.Origin.DOUBAN),
                rules.rule(MetadataFieldRules.Field.PHOTOS).order());
        assertFalse(MetadataFieldRules.supports(MetadataFieldRules.Field.PHOTOS, MetadataFieldRules.Origin.BANGUMI));
        assertFalse(MetadataFieldRules.supports(MetadataFieldRules.Field.PHOTOS, MetadataFieldRules.Origin.SOURCE));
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
