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

    @Test public void sourcePersonsNeverBecomeNativeTmdbIds() throws Exception {
        String session = source("main/java/com/fongmi/android/tv/ui/helper/DetailMetadataSession.java");
        assertTrue(session.contains("person.getMetadataRef().source() == Source.TMDB"));
        assertTrue(session.contains("MetadataPeople.EntityKind.PERSON"));
        assertTrue(session.contains("MetadataPeopleDialog.showPerson"));
        assertTrue(session.contains("isFinishing()") && session.contains("isDestroyed()"));
        String adapter = source("main/java/com/fongmi/android/tv/ui/adapter/TmdbCastAdapter.java");
        assertTrue(adapter.contains("Objects.equals(first.getMetadataRef(), second.getMetadataRef())"));
        String content = source("main/java/com/fongmi/android/tv/metadata/MetadataDetailContent.java");
        assertTrue(content.contains("repository.invalidatePeople(scope)"));
        assertTrue(content.contains("repository.peopleCurrent(scope)"));
    }
}
