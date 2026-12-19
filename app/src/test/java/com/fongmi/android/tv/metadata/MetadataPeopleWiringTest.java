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

    @Test public void allHostsUseSharedContentNotIndependentPeopleActions() throws Exception {
        for (String host : HOSTS) {
            String text = source(host);
            assertTrue(host, text.contains("setContentRenderer(this::applyMetadataContent)"));
            assertFalse(host, text.contains("setTag(\"metadata_people_action\")"));
            assertFalse(host, text.contains(".showPeopleDialog()"));
            assertFalse(host, text.contains("resolvePeopleScope("));
        }
    }

    @Test public void directPersonEntryRevalidatesSourceAndNeverShowsCreditsList() throws Exception {
        String dialog = source("main/java/com/fongmi/android/tv/ui/dialog/MetadataPeopleDialog.java");
        assertTrue(dialog.contains("public static MetadataPeopleDialog showPerson("));
        assertTrue(dialog.contains("sources.contains(initialPerson.ref().source())"));
        assertTrue(dialog.contains("credit.ref().equals(initialPerson.ref())"));
        assertTrue(dialog.contains("(initialPerson == null || detail)"));
        assertTrue(dialog.contains("repository.peopleCurrent(resultScope)"));
        assertTrue(dialog.contains("if (person == null || initialPerson != null) { dismiss(); return; }"));
    }

    @Test public void canonicalPageRejectsStoppedPolicyPostsAndDoesNotInventEmptyCounts() throws Exception {
        String page = source("main/java/com/fongmi/android/tv/ui/activity/TmdbPersonActivity.java");
        assertTrue(page.contains("private boolean metadataStarted;"));
        int begin = page.indexOf("@Override protected void onStart()");
        String starting = page.substring(begin, page.indexOf("@Override protected void onStop()", begin));
        assertTrue(starting.contains("MetadataPreferences.isEnabled()") && starting.contains("MetadataPreferences.isSourceEnabled(metadataRef.source())"));
        assertTrue(starting.contains("binding.empty.setText(R.string.metadata_people_disabled)"));
        int stop = page.indexOf("@Override protected void onStop()");
        String stopping = page.substring(stop, page.indexOf("@Override protected void onDestroy()", stop));
        assertTrue(stopping.indexOf("metadataStarted = false") < stopping.indexOf("metadataLoader.stop()"));
        assertTrue(stopping.contains("removeCallbacks(metadataPolicyCheck)"));
        int policy = page.indexOf("private void checkMetadataPolicy()");
        assertTrue(page.substring(policy, page.indexOf("private void clearMetadataPerson()", policy)).contains("!metadataStarted"));
        int bind = page.indexOf("private void bindMetadataPerson(");
        assertTrue(page.substring(bind, page.indexOf("private void loadPerson()", bind)).contains("!metadataStarted"));
        assertTrue(page.contains("metadataLoader.navigationGuard()"));
        assertTrue(page.contains("result.works() == null ? View.GONE : View.VISIBLE"));
        assertTrue(page.contains("R.string.metadata_people_retry"));
        assertTrue(page.contains("tint(binding.metadataNotice, secondary)"));
    }

    @Test public void sourcePersonsNeverBecomeNativeTmdbIds() throws Exception {
        String session = source("main/java/com/fongmi/android/tv/ui/helper/DetailMetadataSession.java");
        assertTrue(session.contains("person.getMetadataRef().source() == Source.TMDB"));
        assertTrue(session.contains("MetadataPeople.EntityKind.PERSON"));
        assertTrue(session.contains("TmdbPersonActivity.start"));
        assertFalse(session.contains("peopleDialog = MetadataPeopleDialog.showPerson"));
        String header = source("main/java/com/fongmi/android/tv/ui/custom/TmdbHeaderView.java");
        assertTrue(header.contains("TmdbPersonActivity.start(activity, person, currentSite())"));
        assertFalse(header.contains("TmdbPersonDialog.show"));
        assertTrue(session.contains("isFinishing()") && session.contains("isDestroyed()"));
        String adapter = source("main/java/com/fongmi/android/tv/ui/adapter/TmdbCastAdapter.java");
        assertTrue(adapter.contains("Objects.equals(first.getMetadataRef(), second.getMetadataRef())"));
        String content = source("main/java/com/fongmi/android/tv/metadata/MetadataDetailContent.java");
        assertTrue(content.contains("repository.invalidatePeople(scope)"));
        assertTrue(content.contains("repository.peopleCurrent(scope)"));
    }
}
