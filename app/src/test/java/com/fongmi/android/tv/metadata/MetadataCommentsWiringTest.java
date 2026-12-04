package com.fongmi.android.tv.metadata;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

public class MetadataCommentsWiringTest {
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
            assertTrue(host, text.contains("setTag(\"metadata_comments_action\")"));
            assertTrue(host, text.contains("setText(R.string.metadata_comments_title)"));
            assertTrue(host, text.contains("MaterialButton"));
            assertTrue(host, text.contains("view -> showMetadataComments()"));
            assertTrue("Existing gallery remains distinct", text.contains("view -> showMetadataGallery()"));
            assertTrue(host, text.contains("View.generateViewId()"));
        }
    }

    @Test public void commentsAreOnlyOpenedByClickAndNeverEagerlyResolved() throws Exception {
        for (String host : HOSTS) {
            String text = source(host);
            assertEquals(host, 1, count(text, ".showCommentsDialog()"));
            String show = method(text, "showMetadataComments");
            assertTrue(host, show.contains(".showCommentsDialog()"));
            assertTrue(host, show.contains("metadataCommentsAvailable()"));
            assertTrue(host, show.contains("isFinishing()") && show.contains("isDestroyed()"));
            assertEquals(host, count(text, "view -> showMetadataComments()") + 1, count(text, "showMetadataComments()"));
            assertFalse(host, text.contains("resolveCommentsIdentity("));
            assertFalse(host, text.contains(".comments("));
        }
    }

    @Test public void eligibilityNeedsOnlyBoundResourceNotPhotosCredentialsOrPolicy() throws Exception {
        for (String host : HOSTS) {
            String available = method(source(host), "metadataCommentsAvailable");
            assertTrue(host, available.contains("isBound()") || available.contains("isMetadataSessionBound()"));
            for (String forbidden : List.of("Photos", "Gallery", "TmdbUIAdapter", "TmdbConfig", "canMatchTmdb", "policy", "resolve"))
                assertFalse(host + ": " + forbidden, available.contains(forbidden));
        }
    }

    @Test public void mobileKeepsNativeActionWithoutAdapterAndHiddenParentFallback() throws Exception {
        String text = source(HOSTS.get(1));
        String init = method(text, "initMetadataCommentsAction");
        assertTrue(init.contains("mBinding.actionRow.addView"));
        assertFalse(init.contains("mTmdb"));
        String update = method(text, "updateMetadataCommentsActions");
        assertTrue(update.contains("isMetadataGalleryHostVisible(mBinding.actionRow)"));
        assertTrue(update.contains("!nativeAction && !headerActionHost"));
        assertTrue(update.contains("moveNativeMetadataCommentsAction"));
        assertTrue(method(text, "moveNativeMetadataCommentsAction").contains("mBinding.scroll.getChildAt(0)"));
        assertTrue(method(text, "bindMetadata").contains("updateMetadataCommentsActions()"));
    }

    @Test public void standaloneHasBothDetailAndFusionActionsAndExplicitBindRefresh() throws Exception {
        String text = source(HOSTS.get(0));
        String init = method(text, "initMetadataCommentsActions");
        assertTrue(init.contains("binding.rematch"));
        assertTrue(init.contains("binding.rematchFusion"));
        assertTrue(method(text, "bindMetadataSession").contains("updateMetadataCommentsActions()"));
        assertTrue(text.contains("for (MaterialButton action : metadataCommentsActions) setDetailActionButton(action, colors)"));
    }

    @Test public void tvUsesBoundedIndependentRowAndExplicitDpadLinks() throws Exception {
        String text = source(HOSTS.get(2));
        String init = method(text, "initMetadataCommentsAction");
        assertTrue(init.contains("mMetadataGalleryRow.addView"));
        assertTrue(init.contains("ResUtil.dp2px(52)"));
        assertTrue(init.contains("ResUtil.dp2px(120)"));
        String focus = method(text, "updateRematchFocusChain");
        assertTrue(focus.contains("mMetadataCommentsAction.getId()"));
        assertTrue(focus.contains("mMetadataCommentsAction.setNextFocusLeftId"));
        assertTrue(focus.contains("mMetadataCommentsAction.setNextFocusDownId(mMetadataGalleryNextFocusDownId)"));
        assertTrue(method(text, "bindMetadataSession").contains("updateMetadataCommentsActions()"));
    }

    @Test public void allModesRefreshVisibilityWithoutWaitingForPhotos() throws Exception {
        String mobile = source(HOSTS.get(1));
        for (String mode : List.of("applySourceOnlyActionVisibility", "setOriginalEnhancedActionVisibility", "applyAudioPageMode", "hideTmdbHeader"))
            assertTrue(mode, method(mobile, mode).contains("updateMetadataGalleryActions()"));
        assertTrue(method(mobile, "updateMetadataGalleryActions").contains("updateMetadataCommentsActions()"));
        assertTrue(method(mobile, "initTmdbMode").contains("initMetadataHeaderCommentsAction()"));
        assertTrue(method(mobile, "resetMetadata").contains("updateMetadataCommentsActions()"));
        String tv = source(HOSTS.get(2));
        assertTrue(method(tv, "resetMetadataSession").contains("updateMetadataCommentsActions()"));
        String standalone = source(HOSTS.get(0));
        assertTrue(method(standalone, "loadContent").contains("updateMetadataCommentsActions()"));
    }

    @Test public void generatedButtonsKeepTouchFocusAndSizingContracts() throws Exception {
        String standalone = source(HOSTS.get(0));
        String factory = method(standalone.replace("private MaterialButton addMetadataCommentsAction", "private void addMetadataCommentsAction"), "addMetadataCommentsAction");
        assertTrue(factory.contains("setFocusableInTouchMode(false)"));
        assertTrue(factory.contains("Math.max(ResUtil.dp2px(52), anchor.getMinHeight())"));
        for (String host : HOSTS.subList(1, 3)) {
            String init = method(source(host), "initMetadataCommentsAction");
            assertTrue(host, init.contains("setFocusableInTouchMode(false)"));
            assertTrue(host, init.contains("ResUtil.dp2px(52)"));
            assertFalse(host, init.contains("requestFocus("));
        }
        String mobile = source(HOSTS.get(1));
        assertTrue(method(mobile, "initMetadataCommentsAction").contains("mBinding.search.getBackground()"));
        assertTrue(method(mobile, "initMetadataHeaderCommentsAction").contains("setFocusableInTouchMode(false)"));
    }

    @Test public void commentsHelpersCannotMutateMetadataPlaybackOrStealFocus() throws Exception {
        for (String host : HOSTS) {
            String text = source(host);
            for (String name : List.of("showMetadataComments", "metadataCommentsAvailable", "updateMetadataCommentsActions")) {
                String body = method(text, name);
                for (String forbidden : List.of("requestFocus(", "setFocusableInTouchMode(true)", ".bind(", ".reset(", ".refresh(",
                        "setVod", "setEpisode", "setUrl", "setSeason", "mHistory", "player()"))
                    assertFalse(host + " " + name + " " + forbidden, body.contains(forbidden));
            }
        }
    }
}
