package com.fongmi.android.tv.metadata;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

public class MetadataPeopleWiringTest {
    @Test public void enrichmentPolicyListenerDismissesForExactNewKeysAndPreservesExistingKeys() throws Exception {
        String dialog = source("main/java/com/fongmi/android/tv/ui/dialog/MetadataPeopleDialog.java");
        int start = dialog.indexOf("OnSharedPreferenceChangeListener changed");
        assertTrue(start >= 0);
        String listener = dialog.substring(start, dialog.indexOf("};", start));
        assertTrue(listener.contains("key != null"));
        assertTrue(listener.contains("dismiss()"));
        assertTrue(listener.contains("key.startsWith(\"detail_external_metadata\")"));
        assertTrue(listener.contains("key.startsWith(\"detail_metadata_binding_v1_\")"));
        assertTrue(listener.contains("key.equals(\"detail_metadata_fields_v1\")"));
        assertTrue(listener.contains("key.equals(\"detail_metadata_wikidata\")"));
        assertTrue(listener.contains("key.equals(\"detail_metadata_imdb\")"));
        assertEquals("Only the two established prefixes may dismiss unrelated suffix keys", 2, count(listener, "startsWith("));
        assertEquals("Only three exact field/enrichment policy keys", 3, count(listener, "key.equals("));
    }

    private static final String ACTIVITY = "/java/com/fongmi/android/tv/ui/activity/";
    private static final List<String> HOSTS = List.of("main" + ACTIVITY + "TmdbDetailActivity.java",
            "mobile" + ACTIVITY + "VideoActivity.java", "leanback" + ACTIVITY + "VideoActivity.java");

    private String source(String path) throws Exception {
        Path root = Files.isDirectory(Path.of("app/src")) ? Path.of("app/src") : Path.of("src");
        return Files.readString(root.resolve(path));
    }

    private String method(String source, String name) {
        int start = source.indexOf("private void " + name + "(");
        if (start < 0) start = source.indexOf("private boolean " + name + "(");
        if (start < 0) start = source.indexOf("private MaterialButton " + name + "(");
        if (start < 0) start = source.indexOf("private View " + name + "(");
        assertTrue("Missing method " + name, start >= 0);
        start = source.indexOf('{', start);
        int depth = 1, end = start + 1;
        while (depth > 0 && end < source.length()) {
            char value = source.charAt(end++);
            if (value == '{') depth++;
            if (value == '}') depth--;
        }
        assertEquals("Unbalanced method " + name, 0, depth);
        return source.substring(start, end);
    }

    private int count(String source, String text) {
        return (source.length() - source.replace(text, "").length()) / text.length();
    }

    @Test public void allHostsExposeDistinctLocalizedTaggedMaterialActions() throws Exception {
        for (String host : HOSTS) {
            String text = source(host);
            assertTrue(host, text.contains("setTag(\"metadata_people_action\")"));
            assertTrue(host, text.contains("setText(R.string.metadata_people)"));
            assertTrue(host, text.contains("MaterialButton"));
            assertTrue(host, text.contains("view -> showMetadataPeople()"));
            assertTrue("Existing gallery remains distinct", text.contains("view -> showMetadataGallery()"));
            assertTrue(host, text.contains("View.generateViewId()"));
        }
    }

    @Test public void peopleAreOnlyOpenedByClickAndNeverEagerlyResolved() throws Exception {
        for (String host : HOSTS) {
            String text = source(host);
            assertEquals(host, 1, count(text, ".showPeopleDialog()"));
            String show = method(text, "showMetadataPeople");
            assertTrue(host, show.contains(".showPeopleDialog()"));
            assertTrue(host, show.contains("metadataPeopleAvailable()"));
            assertTrue(host, show.contains("isFinishing()") && show.contains("isDestroyed()"));
            assertEquals(host, count(text, "view -> showMetadataPeople()") + 1, count(text, "showMetadataPeople()"));
            assertFalse(host, text.contains("resolvePeopleIdentity("));
            assertFalse(host, text.contains(".people("));
        }
    }

    @Test public void eligibilityNeedsOnlyBoundResourceNotPhotosCredentialsOrPolicy() throws Exception {
        for (String host : HOSTS) {
            String available = method(source(host), "metadataPeopleAvailable");
            assertTrue(host, available.contains("isBound()") || available.contains("isMetadataSessionBound()"));
            for (String forbidden : List.of("Photos", "Gallery", "TmdbUIAdapter", "TmdbConfig", "canMatchTmdb", "policy", "resolve"))
                assertFalse(host + ": " + forbidden, available.contains(forbidden));
        }
    }

    @Test public void mobileKeepsNativeActionWithoutAdapterAndHiddenParentFallback() throws Exception {
        String text = source(HOSTS.get(1));
        String init = method(text, "initMetadataPeopleAction");
        assertTrue(init.contains("metadataPeopleRow.addView"));
        assertTrue(init.contains("ResUtil.dp2px(120), ResUtil.dp2px(52)"));
        assertFalse(init.contains("mTmdb"));
        String update = method(text, "updateMetadataPeopleActions");
        assertTrue(update.contains("isMetadataGalleryHostVisible(mBinding.actionRow)"));
        assertTrue(update.contains("!nativeAction && !headerActionHost"));
        assertTrue(update.contains("moveNativeMetadataPeopleAction"));
        String move = method(text, "moveNativeMetadataPeopleAction");
        assertTrue(move.contains("mBinding.scroll.getChildAt(0)"));
        assertTrue(move.contains("currentIndex == desiredIndex"));
        assertTrue(move.contains("int index = fallback ? 0"));
        assertFalse(move.contains("target == null || parent == target"));
        assertTrue(method(text, "bindMetadata").contains("updateMetadataCommentsActions()"));
    }

    @Test public void standaloneHasBothDetailAndFusionActionsAndExplicitBindRefresh() throws Exception {
        String text = source(HOSTS.get(0));
        String init = method(text, "initMetadataPeopleActions");
        assertTrue(init.contains("metadataGalleryActions.get(0)"));
        assertTrue(init.contains("metadataGalleryActions.get(1)"));
        assertTrue(method(text, "bindMetadataSession").contains("updateMetadataCommentsActions()"));
        assertTrue(method(text, "updateMetadataCommentsActions").contains("updateMetadataPeopleActions()"));
        assertTrue(text.contains("for (MaterialButton action : metadataPeopleActions) setDetailActionButton(action, colors)"));
    }

    @Test public void standaloneKeyInterceptorHonorsPeopleLinksAcrossRows() throws Exception {
        String handler = method(source(HOSTS.get(0)), "onDetailHorizontalButtonGroupKey");
        assertTrue(handler.contains("focus.getNextFocusLeftId() : focus.getNextFocusRightId()"));
        assertTrue(handler.contains("focus.getRootView().findViewById(nextId)"));
        assertTrue(handler.contains("metadataPeopleActions.contains(focus) || metadataPeopleActions.contains(target)"));
        assertTrue(handler.contains("target.isShown() && target.isEnabled() && target.isFocusable()"));
        assertTrue(handler.indexOf("focus.getNextFocusRightId()") < handler.indexOf("horizontalFocusTarget(group"));
        assertTrue(handler.contains("if (!KeyUtil.isActionDown(event)) return true"));
    }

    @Test public void standaloneDetailSiblingAndFusionWrapKeepIncomingAndOutgoingLinks() throws Exception {
        String text = source(HOSTS.get(0));
        String add = method(text, "addMetadataPeopleAction");
        assertTrue(add.contains("if (parent instanceof FlexboxLayout)"));
        assertTrue(add.contains("flex.setFlexShrink(0)"));
        assertTrue(add.contains("parent.addView(action, parent.indexOfChild(anchor) + 1, flex)"));
        assertTrue(add.contains("container.addView(row, container.indexOfChild(parent) + 1"));
        assertTrue(add.contains("row.addView(action"));
        String links = method(text, "updateMetadataPeopleFocusChain");
        assertTrue(links.contains("i < metadataPeopleActions.size()"));
        assertTrue(links.contains("previous.setNextFocusRightId(action.getId())"));
        assertTrue(links.contains("previous.setNextFocusDownId(action.getId())"));
        assertTrue(links.contains("action.setNextFocusLeftId(previous.getId())"));
        assertTrue(links.contains("action.setNextFocusUpId(previous.getId())"));
        String handler = method(text, "onDetailHorizontalButtonGroupKey");
        assertTrue(handler.contains("metadataPeopleActions.contains(focus) || metadataPeopleActions.contains(target)"));
        assertTrue(handler.contains("target.requestFocus(KeyUtil.isLeftKey(event) ? View.FOCUS_LEFT : View.FOCUS_RIGHT)"));
    }

    @Test public void standaloneLegacyLinksAndInvalidPeopleTargetsRetainGeometricFallback() throws Exception {
        String text = source(HOSTS.get(0));
        String handler = method(text, "onDetailHorizontalButtonGroupKey");
        assertTrue(handler.contains("if (!KeyUtil.isLeftKey(event) && !KeyUtil.isRightKey(event)) return false"));
        assertTrue(handler.contains("nextId == View.NO_ID ? null"));
        assertTrue(handler.contains("boolean peopleLink = (metadataPeopleActions.contains(focus) || metadataPeopleActions.contains(target))"));
        assertTrue(handler.contains("&& target != null && target.isShown() && target.isEnabled() && target.isFocusable()"));
        assertTrue(handler.contains("if (!peopleLink) target = horizontalFocusTarget(group, focus, KeyUtil.isLeftKey(event))"));
        assertTrue(handler.contains("if (target == null) return true"));
        String geometry = method(text, "horizontalFocusTarget");
        assertFalse(geometry.contains("metadataPeople"));
        assertFalse(geometry.contains("getNextFocus"));
        assertTrue(geometry.contains("isSameVisualRow(currentRect, rect)"));
    }

    @Test public void tvPeopleSelectorClearsInheritedMaterialTintAfterBackgroundReplacement() throws Exception {
        String init = method(source(HOSTS.get(2)), "initMetadataPeopleAction");
        int background = init.indexOf("metadataPeople.setBackgroundResource(R.drawable.selector_video_item)");
        int clearTint = init.indexOf("metadataPeople.setSupportBackgroundTintList(null)");
        assertTrue(background >= 0);
        assertTrue("Clear transferred outlined tint after installing native selector", clearTint > background);
        assertTrue(clearTint < init.indexOf("mMetadataGalleryRow.addView(metadataPeople"));
    }

    @Test public void tvUsesBoundedIndependentRowAndExplicitDpadLinks() throws Exception {
        String text = source(HOSTS.get(2));
        String init = method(text, "initMetadataPeopleAction");
        assertTrue(init.contains("mMetadataGalleryRow.addView"));
        assertTrue(init.contains("ResUtil.dp2px(52)"));
        assertTrue(init.contains("ResUtil.dp2px(120)"));
        String focus = method(text, "updateRematchFocusChain");
        assertTrue(focus.contains("metadataPeople.getId()"));
        assertTrue(focus.contains("metadataPeople.setNextFocusLeftId"));
        assertTrue(focus.contains("mMetadataCommentsAction.setNextFocusRightId(peopleId)"));
        assertTrue(focus.contains("if (!gallery && !comments && people) afterRematch = peopleId"));
        assertTrue(focus.contains("if (!gallery && !comments && people) down = peopleId"));
        assertTrue(focus.contains("metadataPeople.setNextFocusDownId(mMetadataGalleryNextFocusDownId)"));
        assertTrue(method(text, "bindMetadataSession").contains("updateMetadataCommentsActions()"));
    }

    @Test public void allModesRefreshVisibilityWithoutWaitingForPhotos() throws Exception {
        String mobile = source(HOSTS.get(1));
        for (String mode : List.of("applySourceOnlyActionVisibility", "setOriginalEnhancedActionVisibility", "applyAudioPageMode", "hideTmdbHeader"))
            assertTrue(mode, method(mobile, mode).contains("updateMetadataGalleryActions()"));
        assertTrue(method(mobile, "updateMetadataCommentsActions").contains("updateMetadataPeopleActions()"));
        assertTrue(method(mobile, "initTmdbMode").contains("initMetadataHeaderPeopleAction()"));
        assertTrue(method(mobile, "resetMetadata").contains("updateMetadataCommentsActions()"));
        String tv = source(HOSTS.get(2));
        assertTrue(method(tv, "resetMetadataSession").contains("updateMetadataCommentsActions()"));
        String standalone = source(HOSTS.get(0));
        assertTrue(method(standalone, "loadContent").contains("updateMetadataCommentsActions()"));
    }

    @Test public void generatedButtonsKeepTouchFocusAndSizingContracts() throws Exception {
        String standalone = source(HOSTS.get(0));
        String factory = method(standalone.replace("private MaterialButton addMetadataPeopleAction", "private void addMetadataPeopleAction"), "addMetadataPeopleAction");
        assertTrue(factory.contains("setFocusableInTouchMode(false)"));
        assertTrue(factory.contains("Math.max(ResUtil.dp2px(52), anchor.getMinHeight())"));
        for (String host : HOSTS.subList(1, 3)) {
            String init = method(source(host), "initMetadataPeopleAction");
            assertTrue(host, init.contains("setFocusableInTouchMode(false)"));
            assertTrue(host, init.contains("ResUtil.dp2px(52)"));
            assertFalse(host, init.contains("requestFocus("));
        }
        String mobile = source(HOSTS.get(1));
        assertTrue(method(mobile, "initMetadataPeopleAction").contains("mBinding.search.getBackground()"));
        assertTrue(method(mobile, "initMetadataHeaderPeopleAction").contains("setFocusableInTouchMode(false)"));
    }

    @Test public void allHostsHaveStablePeopleFieldAndPreserveComments() throws Exception {
        for (String host : HOSTS) {
            String text = source(host);
            assertTrue(host, text.contains("MaterialButton metadataPeople;"));
            assertTrue(host, text.contains("view -> showMetadataComments()"));
            assertTrue(host, text.contains("setContentDescription(getString(R.string.metadata_people))"));
        }
    }

    @Test public void peopleHelpersCannotMutateMetadataPlaybackOrStealFocus() throws Exception {
        for (String host : HOSTS) {
            String text = source(host);
            for (String name : List.of("showMetadataPeople", "metadataPeopleAvailable", "updateMetadataPeopleActions")) {
                String body = method(text, name);
                for (String forbidden : List.of("requestFocus(", "setFocusableInTouchMode(true)", ".bind(", ".reset(", ".refresh(",
                        "setVod", "setEpisode", "setUrl", "setSeason", "mHistory", "player()"))
                    assertFalse(host + " " + name + " " + forbidden, body.contains(forbidden));
            }
        }
    }
}
