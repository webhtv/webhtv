package com.fongmi.android.tv.metadata;

import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import static org.junit.Assert.*;

public class MetadataCommentsWiringTest {
    private String source(String path) throws Exception {
        Path root = Files.isDirectory(Path.of("app/src")) ? Path.of("app/src") : Path.of("src");
        return Files.readString(root.resolve(path));
    }

    @Test public void allHostsExposeCommentsInContentNotPrimaryActions() throws Exception {
        for (String host : List.of("main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java",
                "mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java",
                "leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java")) {
            String text = source(host);
            assertFalse(host, text.contains("setTag(\"metadata_comments_action\")"));
            assertFalse(host, text.contains("setTag(\"metadata_gallery_action\")"));
            assertTrue(host, text.contains("setContentRenderer(this::applyMetadataContent)"));
            assertTrue(host, text.contains("setCommentsRenderer(this::applyMetadataComments)"));
            if (!host.startsWith("mobile/")) assertTrue(host, text.contains("::showCommentsDialog"));
            assertTrue(host, text.contains("selectComments") && text.contains("requestComments"));
            assertFalse(host, text.contains("resolveCommentsIdentity("));
        }
    }

    @Test public void inlineCategoriesKeepBoundedTvPreviewAndExplicitActions() throws Exception {
        String view = source("main/java/com/fongmi/android/tv/ui/custom/MetadataCommentsView.java");
        assertTrue(view.contains("MetadataCommentsState state"));
        assertTrue(view.contains("TV_PREVIEW_LIMIT = 3"));
        assertTrue(view.contains("PHONE_PREVIEW_LIMIT = 5"));
        assertTrue(view.contains("int limit = tv ? TV_PREVIEW_LIMIT : more != null ? PHONE_PREVIEW_LIMIT : list.size()"));
        assertTrue(view.contains("Math.min(limit, list.size())"));
        assertTrue(view.contains("selected = Kind.SHORT"));
        assertTrue(view.contains("!state.available() || (state.shortComments().entries().isEmpty() && state.reviews().entries().isEmpty())"));
        assertTrue(view.contains("entries.removeAllViews()"));
        assertTrue(view.contains("more.accept(selected)"));
        assertTrue(view.contains("page.accept(selected)"));
        assertTrue(view.contains("setNextFocusRightId(reviewTab.getId())"));
        assertTrue(view.contains("safeExternalUri()"));
        assertTrue(view.contains("extends LinearLayout"));
        assertFalse(view.contains("new NestedScrollView("));
        assertFalse(view.contains("new ScrollView("));
    }

    @Test public void readingPanelUsesSharedRatingAndQuietStylesWithoutShortLinks() throws Exception {
        String dialog = source("main/java/com/fongmi/android/tv/ui/dialog/MetadataCommentsDialog.java");
        String row = source("main/res/layout/adapter_metadata_comment.xml");
        String panel = source("main/res/layout/dialog_metadata_comments.xml");
        assertTrue(dialog.contains("row.commentRating.bind(entry.rating(), entry.ratingScale(),"));
        assertTrue(dialog.contains("entry.kind() == Kind.REVIEW ? entry.safeExternalUri() : null"));
        assertTrue(dialog.contains("MetadataCommentsStyle.tab(binding.commentsShort, kind == Kind.SHORT)"));
        assertTrue(dialog.contains("MetadataCommentsStyle.action(binding.commentsClose)"));
        assertTrue(dialog.contains("MetadataCommentsStyle.row(binding.getRoot())"));
        assertTrue(row.contains("com.fongmi.android.tv.ui.custom.MetadataCommentRatingView"));
        assertTrue(row.contains("@+id/commentRating"));
        assertFalse(row.contains("selector_tmdb_search_item"));
        assertFalse(panel.contains("selector_tmdb_search_item"));
        assertTrue(dialog.contains("scrollReadingRow(view, keyCode, event)"));
        assertTrue(dialog.contains("binding.commentsList.scrollBy(0,"));
    }

    @Test public void fullListRetainsScopeAndLifecycleProtections() throws Exception {
        String session = source("main/java/com/fongmi/android/tv/ui/helper/DetailMetadataSession.java");
        assertTrue(session.contains("MetadataCommentsDialog.show(activity, comments, kind)"));
        String dialog = source("main/java/com/fongmi/android/tv/ui/dialog/MetadataCommentsDialog.java");
        assertTrue(dialog.contains("dialog.setOnDismissListener(ignored -> dispose())"));
        assertTrue(dialog.contains("unregisterOnSharedPreferenceChangeListener(preferencesChanged)"));
        assertTrue(dialog.contains("EventBus.getDefault().unregister(this)"));
        assertTrue(dialog.contains("isFinishing()") && dialog.contains("isDestroyed()"));
        assertTrue(dialog.contains("controller.isCurrent()"));
        assertTrue(dialog.contains("controller.observe(this::render)"));
        String controller = source("main/java/com/fongmi/android/tv/metadata/MetadataCommentsController.java");
        assertTrue(controller.contains("repository.pinned(resource)"));
        assertTrue(controller.contains("revision.getAsLong() == boundRevision"));
        assertTrue(controller.contains("expected != generation"));
    }
}
