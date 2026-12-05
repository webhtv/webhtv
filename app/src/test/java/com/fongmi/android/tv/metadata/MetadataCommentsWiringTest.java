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
            assertTrue(host, text.contains(".showCommentsDialog()"));
            assertFalse(host, text.contains("resolveCommentsIdentity("));
        }
    }

    @Test public void previewIsBoundedClickableFocusableAndClearsOnDisable() throws Exception {
        String view = source("main/java/com/fongmi/android/tv/ui/custom/MetadataCommentsView.java");
        assertTrue(view.contains("setFocusable(true)"));
        assertFalse(view.contains("setFocusableInTouchMode(true)"));
        assertTrue(view.contains("limit(2)"));
        assertTrue(view.contains("setMaxLines(5)"));
        assertTrue(view.contains("content.commentsAvailable() ? VISIBLE : GONE"));
        assertTrue(view.contains("setOnClickListener(null)"));
        assertFalse(view.contains("requestFocus("));
    }

    @Test public void fullListRetainsScopeAndLifecycleProtections() throws Exception {
        String session = source("main/java/com/fongmi/android/tv/ui/helper/DetailMetadataSession.java");
        assertTrue(session.contains("MetadataCommentsDialog.show(activity, engine.repository, resource, query)"));
        String dialog = source("main/java/com/fongmi/android/tv/ui/dialog/MetadataCommentsDialog.java");
        assertTrue(dialog.contains("dialog.setOnDismissListener(ignored -> dispose())"));
        assertTrue(dialog.contains("unregisterOnSharedPreferenceChangeListener(preferencesChanged)"));
        assertTrue(dialog.contains("EventBus.getDefault().unregister(this)"));
        assertTrue(dialog.contains("isFinishing()") && dialog.contains("isDestroyed()"));
        assertTrue(dialog.contains("repository.pinned(resource)"));
    }
}
