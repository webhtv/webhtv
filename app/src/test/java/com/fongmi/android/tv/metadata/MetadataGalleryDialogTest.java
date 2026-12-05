package com.fongmi.android.tv.metadata;

import org.junit.Test;
import org.w3c.dom.Element;
import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@org.robolectric.annotation.Config(sdk = 28, application = android.app.Application.class)
public class MetadataGalleryDialogTest {
    private Path root() { return Files.isDirectory(Path.of("app/src")) ? Path.of("app/src") : Path.of("src"); }

    @Test public void galleryFooterStaysOutsideWeightedContentAndAcceptsFirstTouch() throws Exception {
        Path layout = root().resolve("main/res/layout/dialog_metadata_gallery.xml");
        assertTrue("Missing gallery layout", Files.exists(layout));
        var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(layout.toFile());
        var buttons = doc.getElementsByTagName("com.google.android.material.button.MaterialButton");
        assertEquals(1, buttons.getLength());
        Element close = (Element) buttons.item(0);
        assertEquals("@+id/close", close.getAttribute("android:id"));
        assertEquals("true", close.getAttribute("android:focusable"));
        assertEquals("false", close.getAttribute("android:focusableInTouchMode"));
        assertEquals(doc.getDocumentElement(), close.getParentNode());
        Element content = (Element) doc.getElementsByTagName("FrameLayout").item(0);
        assertEquals("0dp", content.getAttribute("android:layout_height"));
        assertEquals("1", content.getAttribute("android:layout_weight"));
    }

    @Test public void allHostsUseNativeGalleryRowsWithoutDuplicateActions() throws Exception {
        for (String host : List.of("main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java",
                "mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java",
                "leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java")) {
            String source = Files.readString(root().resolve(host));
            assertFalse(host, source.contains("metadata_gallery_action"));
            assertTrue(host, source.contains("setContentRenderer"));
        }
        String standalone = Files.readString(root().resolve("main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java"));
        assertTrue(standalone.contains("showPhotoDialog(position, url, new ArrayList<>(displayedMetadataPhotos))"));
        String mobileHeader = Files.readString(root().resolve("main/java/com/fongmi/android/tv/ui/custom/TmdbHeaderView.java"));
        assertTrue(mobileHeader.contains("photoAdapter.getItems()"));
        assertTrue(mobileHeader.contains("PhotoViewerDialog.show(activity, photos, position, null)"));
        String tv = Files.readString(root().resolve("leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"));
        assertTrue(tv.contains("PhotoViewerDialog.show(this, photos, selected, null)"));
    }

    @Test public void actualLayoutKeepsCloseVisibleInPortraitLandscapeAndReducedHeight() {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        com.github.catvod.Init.set(app);
        android.content.Context themed = new android.view.ContextThemeWrapper(app, com.fongmi.android.tv.R.style.Theme_WebHTV_Dialog);
        android.view.ViewGroup root = (android.view.ViewGroup) android.view.LayoutInflater.from(themed)
                .inflate(com.fongmi.android.tv.R.layout.dialog_metadata_gallery, null);
        android.view.View close = root.findViewById(com.fongmi.android.tv.R.id.close);
        assertTrue(close.isFocusable());
        assertFalse(close.isFocusableInTouchMode());
        for (int[] viewport : new int[][]{{360, 640}, {640, 320}, {900, 420}, {640, 200}}) {
            float density = app.getResources().getDisplayMetrics().density;
            int width = Math.round(viewport[0] * density), height = Math.round(viewport[1] * density);
            root.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
            android.graphics.Rect bounds = new android.graphics.Rect(0, 0, close.getWidth(), close.getHeight());
            root.offsetDescendantRectToMyCoords(close, bounds);
            assertTrue("Close clipped at " + viewport[0] + "x" + viewport[1] + ": " + bounds,
                    bounds.top >= 0 && bounds.bottom <= height && bounds.left >= 0 && bounds.right <= width);
            assertTrue("48dp touch target", close.getHeight() >= Math.round(48 * density));
        }
        int[] clicks = {0};
        close.setOnClickListener(view -> clicks[0]++);
        assertTrue(close.performClick());
        assertEquals(1, clicks[0]);
    }

    @Test public void setPhotosUpdatesActualAdapterUsingThumbnailsButKeepsImmutableOriginals() throws Exception {
        com.github.catvod.Init.set(org.robolectric.RuntimeEnvironment.getApplication());
        var controller = org.robolectric.Robolectric.buildActivity(androidx.fragment.app.FragmentActivity.class).setup();
        try {
            var constructor = com.fongmi.android.tv.ui.dialog.MetadataGalleryDialog.class
                    .getDeclaredConstructor(androidx.fragment.app.FragmentActivity.class);
            constructor.setAccessible(true);
            var gallery = constructor.newInstance(controller.get());
            var bindingField = gallery.getClass().getDeclaredField("binding");
            bindingField.setAccessible(true);
            var binding = (com.fongmi.android.tv.databinding.DialogMetadataGalleryBinding) bindingField.get(gallery);
            var originalsField = gallery.getClass().getDeclaredField("photos");
            originalsField.setAccessible(true);
            var input = new ArrayList<>(Arrays.asList(null, "file:///bad",
                    "https://image.tmdb.org/t/p/original/one.jpg", "https://example.org/two.jpg"));
            gallery.setPhotos(input);
            input.clear();
            var adapter = (com.fongmi.android.tv.ui.adapter.TmdbPhotoAdapter) binding.recycler.getAdapter();
            assertNotNull(adapter);
            assertEquals(List.of("https://image.tmdb.org/t/p/w780/one.jpg", "https://example.org/two.jpg"), adapter.getItems());
            assertEquals(List.of("https://image.tmdb.org/t/p/original/one.jpg", "https://example.org/two.jpg"), originalsField.get(gallery));
            assertEquals(android.view.View.VISIBLE, binding.recycler.getVisibility());
            assertEquals(android.view.View.GONE, binding.empty.getVisibility());
            binding.close.requestFocus();
            gallery.setPhotos(List.of("https://example.org/new.jpg"));
            assertTrue("Updates must not force focus away from Close", binding.close.hasFocus());
            gallery.setPhotos(null);
            assertEquals(0, adapter.getItemCount());
            assertEquals(android.view.View.VISIBLE, binding.empty.getVisibility());
            assertEquals(android.view.View.GONE, binding.recycler.getVisibility());
            assertEquals(com.fongmi.android.tv.R.id.close, binding.close.getNextFocusUpId());
            gallery.dismiss();
        } finally {
            controller.pause().stop().destroy();
        }
    }

    @Test public void gallerySnapshotNormalizesWithoutAliasingCallerList() {
        var input = new ArrayList<>(Arrays.asList(null, "", "file:///bad", " https://example.org/a.jpg ",
                "https://example.org/a.jpg", "http://example.org/b.jpg"));
        List<String> snapshot = DetailMetadata.normalizePhotos(input);
        input.clear();
        assertEquals(List.of("https://example.org/a.jpg", "http://example.org/b.jpg"), snapshot);
        assertThrows(UnsupportedOperationException.class, () -> snapshot.add("https://example.org/c.jpg"));
        assertTrue(DetailMetadata.normalizePhotos(null).isEmpty());
    }
}
