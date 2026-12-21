package com.fongmi.android.tv.metadata;

import org.junit.Test;
import org.w3c.dom.Element;
import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import static org.junit.Assert.*;

/** Native view, transition and source/layout contracts; physical input is verified on device. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@org.robolectric.annotation.Config(sdk = 28, application = android.app.Application.class)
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
        assertTrue(tv.contains("mBinding.metadataEnabled.setNextFocusDownId(R.id.metadataFieldRules)"));
        assertTrue(tv.contains("mBinding.metadataFieldRules.setNextFocusUpId(R.id.metadataEnabled)"));
        assertTrue(tv.contains("mBinding.metadataFieldRules.setNextFocusDownId(enabled ? R.id.metadataWikidata : R.id.metadataTerms)"));
        assertTrue(tv.contains("mBinding.metadataTerms.setNextFocusUpId(enabled ? R.id.metadataWikidata : R.id.metadataFieldRules)"));
        assertTrue(tv.contains("mBinding.tmdbSource.setNextFocusUpId(R.id.metadataTerms)"));
    }
    @Test public void editorUsesOverviewWithoutOrdinalSourceMappingOrSecondaryPickers() throws Exception {
        String text = source("main/java/com/fongmi/android/tv/ui/dialog/MetadataFieldRulesDialog.java");
        assertTrue("Every field must have a section", text.contains("for (Field field : Field.values())"));
        assertFalse(text.contains("origin.ordinal()"));
        assertFalse(text.contains("chooseField("));
        assertFalse(text.contains("chooseSource("));
        assertFalse(text.contains("setSingleChoiceItems"));
        assertTrue(text.contains("MetadataPreferences.setFieldRules("));
        assertTrue(text.contains("MetadataPreferences.resetFieldRules()"));
        for (String forbidden : List.of("MetadataPreferences.setEnabled(", "setSourceEnabled(", "setImdbEnabled(", "repository.clear(", "Prefers.", "Setting.put"))
            assertFalse(forbidden, text.contains(forbidden));
        assertFalse(text.contains("isImdbEnabled()"));
        assertFalse(text.contains("isSourceEnabled("));
        assertFalse(text.contains("metadata_fields_global_off"));
        assertTrue(text.contains("isTmdbReady()"));
        assertTrue(text.contains("canDropOver("));
        assertTrue(text.contains("notifyItemMoved("));
        assertTrue(text.contains("if (Util.isMobile())"));
    }
    @Test public void fixedFooterAndAccessibleDirectControlsRemainOutsideScrollableContent() throws Exception {
        var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                root().resolve("main/res/layout/dialog_metadata_field_rules.xml").toFile());
        var buttons = doc.getElementsByTagName("com.google.android.material.button.MaterialButton");
        assertEquals("Only reset and Close belong in the fixed footer", 2, buttons.getLength());
        for (int i = 0; i < buttons.getLength(); i++) {
            Element button = (Element) buttons.item(i);
            assertEquals(doc.getDocumentElement(), button.getParentNode().getParentNode());
        }
        assertTrue(source("main/res/layout/dialog_metadata_field_rules.xml").contains("@+id/fieldSections"));
        assertFalse(source("main/res/layout/dialog_metadata_field_rules.xml").contains("@+id/fieldSelector"));
        for (String layout : List.of("adapter_metadata_field_source.xml", "item_metadata_field_section.xml")) {
            String xml = source("main/res/layout/" + layout);
            assertTrue(xml.contains("48dp"));
            var controls = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                    root().resolve("main/res/layout/" + layout).toFile()).getElementsByTagName("*");
            for (int i = 0; i < controls.getLength(); i++) {
                Element control = (Element) controls.item(i);
                if (!control.getTagName().matches(".*(CheckBox|RadioButton|MaterialButton)$")) continue;
                assertEquals("true", control.getAttribute("android:focusable"));
                assertEquals("false", control.getAttribute("android:focusableInTouchMode"));
                assertTrue(control.hasAttribute("android:minHeight"));
            }
        }
        assertTrue(source("main/res/layout/adapter_metadata_field_source.xml").contains("MaterialCheckBox"));
        String text = source("main/java/com/fongmi/android/tv/ui/dialog/MetadataFieldRulesDialog.java");
        assertTrue(text.contains("getWindowVisibleDisplayFrame"));
        assertTrue(text.contains("SOFT_INPUT_ADJUST_RESIZE"));
        assertTrue(text.contains("LightDialog.apply("));
        assertFalse("Do not reconstruct sections after each move", text.contains("removeAllViews()"));
    }

    private Object transition(String name, Class<?>[] types, Object... values) throws Exception {
        try {
            var method = Class.forName("com.fongmi.android.tv.ui.dialog.MetadataFieldRulesDialog")
                    .getDeclaredMethod(name, types);
            method.setAccessible(true);
            return method.invoke(null, values);
        } catch (NoSuchMethodException missing) {
            fail("Missing tested UI transition: " + name);
            return null;
        }
    }
    @SuppressWarnings("unchecked")
    private List<MetadataFieldRules.Origin> displayed(MetadataFieldRules.Field field, MetadataFieldRules.Rule rule) throws Exception {
        return (List<MetadataFieldRules.Origin>) transition("displayedOrigins", new Class<?>[]{MetadataFieldRules.Field.class, MetadataFieldRules.Rule.class}, field, rule);
    }
    private MetadataFieldRules.Rule toggle(MetadataFieldRules.Field field, MetadataFieldRules.Rule rule,
                                            MetadataFieldRules.Origin origin, boolean enabled) throws Exception {
        return (MetadataFieldRules.Rule) transition("toggleSource", new Class<?>[]{MetadataFieldRules.Field.class,
                MetadataFieldRules.Rule.class, MetadataFieldRules.Origin.class, boolean.class}, field, rule, origin, enabled);
    }
    private MetadataFieldRules.Rule move(MetadataFieldRules.Field field, MetadataFieldRules.Rule rule,
                                          MetadataFieldRules.Field targetField, MetadataFieldRules.Origin origin,
                                          MetadataFieldRules.Origin target) throws Exception {
        return (MetadataFieldRules.Rule) transition("moveSource", new Class<?>[]{MetadataFieldRules.Field.class,
                MetadataFieldRules.Rule.class, MetadataFieldRules.Field.class, MetadataFieldRules.Origin.class,
                MetadataFieldRules.Origin.class}, field, rule, targetField, origin, target);
    }
    @Test public void displayedRowsCoverEveryFieldAndImdbWithoutOrdinalSlots() throws Exception {
        assertEquals(13, MetadataFieldRules.Field.values().length);
        for (var field : MetadataFieldRules.Field.values()) {
            var allOff = new MetadataFieldRules.Rule(MetadataFieldRules.Mode.PRIORITY, List.of());
            var rows = displayed(field, allOff);
            assertEquals(rows.size(), new java.util.HashSet<>(rows).size());
            for (var origin : MetadataFieldRules.Origin.values())
                assertEquals(field + ":" + origin, MetadataFieldRules.supports(field, origin), rows.contains(origin));
        }
        assertEquals(List.of(MetadataFieldRules.Origin.IMDB, MetadataFieldRules.Origin.DOUBAN,
                MetadataFieldRules.Origin.TMDB, MetadataFieldRules.Origin.BANGUMI),
                displayed(MetadataFieldRules.Field.RATING, new MetadataFieldRules.Rule(MetadataFieldRules.Mode.PRIORITY,
                        List.of(MetadataFieldRules.Origin.IMDB, MetadataFieldRules.Origin.DOUBAN))));
    }
    @Test public void togglesAppendRemoveAndRetainAllOffForEveryField() throws Exception {
        for (var field : MetadataFieldRules.Field.values()) {
            var initial = MetadataFieldRules.defaults().rule(field);
            var rule = initial;
            for (var origin : initial.order()) rule = toggle(field, rule, origin, false);
            assertTrue(field.name(), rule.order().isEmpty());
            assertEquals(initial.mode(), rule.mode());
            for (var origin : MetadataFieldRules.Origin.values()) {
                var next = toggle(field, rule, origin, true);
                if (MetadataFieldRules.supports(field, origin)) {
                    assertEquals(origin, next.order().get(next.order().size() - 1));
                    assertEquals(next, toggle(field, next, origin, true));
                } else assertEquals(rule, next);
                rule = next;
            }
            assertEquals(initial, MetadataFieldRules.defaults().rule(field));
        }
    }
    @Test public void moveRejectsCrossFieldUncheckedAndUnknownTargetsAndPreservesMode() throws Exception {
        var field = MetadataFieldRules.Field.RATING;
        var rule = new MetadataFieldRules.Rule(MetadataFieldRules.Mode.AGGREGATE,
                List.of(MetadataFieldRules.Origin.TMDB, MetadataFieldRules.Origin.DOUBAN, MetadataFieldRules.Origin.IMDB));
        var moved = move(field, rule, field, MetadataFieldRules.Origin.IMDB, MetadataFieldRules.Origin.TMDB);
        assertEquals(List.of(MetadataFieldRules.Origin.IMDB, MetadataFieldRules.Origin.TMDB, MetadataFieldRules.Origin.DOUBAN), moved.order());
        assertEquals(rule.mode(), moved.mode());
        assertEquals(rule, move(field, rule, MetadataFieldRules.Field.TITLE, MetadataFieldRules.Origin.IMDB, MetadataFieldRules.Origin.TMDB));
        assertEquals(rule, move(field, rule, field, MetadataFieldRules.Origin.IMDB, MetadataFieldRules.Origin.BANGUMI));
        assertEquals(rule, move(field, rule, field, MetadataFieldRules.Origin.BANGUMI, MetadataFieldRules.Origin.TMDB));
        assertEquals(rule, move(field, rule, field, MetadataFieldRules.Origin.SOURCE, MetadataFieldRules.Origin.TMDB));
        assertEquals(rule, move(field, rule, field, MetadataFieldRules.Origin.IMDB, MetadataFieldRules.Origin.IMDB));
        assertEquals(rule, move(field, moved, field, MetadataFieldRules.Origin.IMDB, MetadataFieldRules.Origin.DOUBAN));
    }
    @Test public void modeChangesOnlySupportedFieldsAndPreservesOrder() throws Exception {
        for (var field : MetadataFieldRules.Field.values()) {
            var rule = new MetadataFieldRules.Rule(MetadataFieldRules.Mode.PRIORITY, List.of());
            var actual = (MetadataFieldRules.Rule) transition("changeMode", new Class<?>[]{MetadataFieldRules.Field.class,
                    MetadataFieldRules.Rule.class, MetadataFieldRules.Mode.class}, field, rule, MetadataFieldRules.Mode.AGGREGATE);
            assertEquals(MetadataFieldRules.supportsAggregate(field) ? MetadataFieldRules.Mode.AGGREGATE : MetadataFieldRules.Mode.PRIORITY, actual.mode());
            assertTrue(actual.order().isEmpty());
        }
    }
    private Object member(Object object, String name) throws Exception {
        var member = object.getClass().getDeclaredField(name);
        member.setAccessible(true);
        return member.get(object);
    }
    private void layout(android.view.View root, int width, int height) {
        root.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY));
        root.layout(0, 0, width, height);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
    }
    @Test public void nativeOverviewOpensWithoutWritesAndPreservesOriginFocusAndFooter() throws Exception {
        var app = org.robolectric.RuntimeEnvironment.getApplication();
        com.github.catvod.Init.set(app);
        var prefs = com.github.catvod.utils.Prefers.getPrefers();
        prefs.edit().clear().commit();
        MetadataPreferences.setEnabled(false);
        var saved = MetadataFieldRules.defaults().withRule(MetadataFieldRules.Field.TITLE,
                new MetadataFieldRules.Rule(MetadataFieldRules.Mode.PRIORITY, List.of()));
        MetadataPreferences.setFieldRules(saved);
        var before = new java.util.HashMap<>(prefs.getAll());
        var controller = org.robolectric.Robolectric.buildActivity(androidx.fragment.app.FragmentActivity.class).setup();
        com.fongmi.android.tv.ui.dialog.MetadataFieldRulesDialog editor = null;
        try {
            editor = com.fongmi.android.tv.ui.dialog.MetadataFieldRulesDialog.show(controller.get());
            var binding = (com.fongmi.android.tv.databinding.DialogMetadataFieldRulesBinding) member(editor, "binding");
            layout(binding.getRoot(), 760, 640);
            assertEquals("Opening is read-only", before, prefs.getAll());
            assertEquals(13, binding.fieldSections.getChildCount());
            assertEquals(android.view.View.VISIBLE, binding.offlineHint.getVisibility());
            for (int[] size : new int[][]{{360, 640}, {640, 320}, {900, 420}, {640, 200}}) {
                layout(binding.getRoot(), size[0], size[1]);
                for (android.view.View button : List.of(binding.reset, binding.cancel)) {
                    var rect = new android.graphics.Rect(0, 0, button.getWidth(), button.getHeight());
                    binding.getRoot().offsetDescendantRectToMyCoords(button, rect);
                    assertTrue("Footer clipped: " + rect, rect.top >= 0 && rect.bottom <= size[1]);
                    assertTrue(button.getHeight() >= 48);
                }
            }
            layout(binding.getRoot(), 760, 640);
            var sections = (java.util.Map<?, ?>) member(editor, "sections");
            for (var field : MetadataFieldRules.Field.values()) {
                var section = (com.fongmi.android.tv.databinding.ItemMetadataFieldSectionBinding) member(sections.get(field), "views");
                int supported = 0;
                for (var origin : MetadataFieldRules.Origin.values()) if (MetadataFieldRules.supports(field, origin)) supported++;
                assertEquals(supported, section.sources.getAdapter().getItemCount());
                assertEquals(MetadataFieldRules.supportsAggregate(field) ? android.view.View.VISIBLE : android.view.View.GONE, section.modeControls.getVisibility());
            }
            var rating = (com.fongmi.android.tv.databinding.ItemMetadataFieldSectionBinding) member(sections.get(MetadataFieldRules.Field.RATING), "views");
            var holder = rating.sources.findViewHolderForAdapterPosition(3);
            var row = (com.fongmi.android.tv.databinding.AdapterMetadataFieldSourceBinding) member(holder, "views");
            assertTrue(row.sourceEnabled.getText().toString().contains("IMDb"));
            assertTrue(row.sourceEnabled.isChecked());
            row.sourceEnabled.performClick();
            layout(binding.getRoot(), 760, 640);
            assertFalse(MetadataPreferences.fieldRules().rule(MetadataFieldRules.Field.RATING).order().contains(MetadataFieldRules.Origin.IMDB));
            row.sourceEnabled.performClick();
            layout(binding.getRoot(), 760, 640);
            assertEquals(MetadataFieldRules.Origin.IMDB, MetadataPreferences.fieldRules().rule(MetadataFieldRules.Field.RATING).order().get(3));
            row.moveUp.requestFocus();
            assertTrue(row.moveUp.hasFocus());
            row.moveUp.performClick();
            layout(binding.getRoot(), 760, 640);
            assertEquals(MetadataFieldRules.Origin.IMDB, MetadataPreferences.fieldRules().rule(MetadataFieldRules.Field.RATING).order().get(2));
            assertTrue("Focus follows moved IMDb row", row.moveUp.hasFocus());
            assertEquals(holder, rating.sources.findViewHolderForAdapterPosition(2));
            row.moveUp.performClick();
            layout(binding.getRoot(), 760, 640);
            row.moveUp.performClick();
            layout(binding.getRoot(), 760, 640);
            assertTrue("At the upper boundary focus stays on the origin checkbox", row.sourceEnabled.hasFocus());
            assertFalse(row.moveUp.isEnabled());
            rating.priority.performClick();
            assertEquals(MetadataFieldRules.Mode.PRIORITY, MetadataPreferences.fieldRules().rule(MetadataFieldRules.Field.RATING).mode());
            for (var field : MetadataFieldRules.Field.values()) {
                if (field != MetadataFieldRules.Field.RATING)
                    assertEquals("Only the current field changes: " + field, saved.rule(field), MetadataPreferences.fieldRules().rule(field));
            }
            assertFalse("Editing rules must not turn on the master switch", MetadataPreferences.isEnabled());
            var after = new java.util.HashMap<>(prefs.getAll());
            before.remove("detail_metadata_fields_v1");
            after.remove("detail_metadata_fields_v1");
            assertEquals("Only field rules may be persisted", before, after);
            binding.reset.performClick();
            assertEquals(MetadataFieldRules.defaults(), MetadataPreferences.fieldRules());
            assertFalse("Reset must preserve the disabled master switch", MetadataPreferences.isEnabled());
            binding.cancel.performClick();
            assertFalse(((androidx.appcompat.app.AlertDialog) member(editor, "dialog")).isShowing());
        } finally {
            if (editor != null) editor.dismiss();
            controller.pause().stop().destroy();
        }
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
