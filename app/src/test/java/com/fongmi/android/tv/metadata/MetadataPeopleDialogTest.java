package com.fongmi.android.tv.ui.dialog;

import org.junit.Test;
import java.lang.reflect.Method;
import java.util.List;
import static org.junit.Assert.*;

/** Pure-host tests for the same request state used by the native dialog. */
public class MetadataPeopleDialogTest {
    private Object state() throws Exception {
        try {
            var constructor = Class.forName("com.fongmi.android.tv.ui.dialog.MetadataPeopleDialog$Requests").getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ClassNotFoundException missing) {
            fail("Native people request controller is missing");
            return null;
        }
    }
    private Object call(Object state, String name, Object... args) throws Exception {
        for (Method method : state.getClass().getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == args.length) {
                method.setAccessible(true);
                return method.invoke(state, args);
            }
        }
        throw new AssertionError("Missing request operation: " + name);
    }
    @Test public void creditsSelectorReleasesOwnScopeThenOpensCanonicalPersonPage() throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of("app/src/main/java");
        if (!java.nio.file.Files.exists(root)) root = java.nio.file.Path.of("src/main/java");
        String dialog = java.nio.file.Files.readString(root.resolve("com/fongmi/android/tv/ui/dialog/MetadataPeopleDialog.java"));
        int start = dialog.indexOf("private void openPerson(Credit credit)");
        String open = dialog.substring(start, dialog.indexOf("private void section(", start));
        assertTrue(open.contains("if (!current()"));
        assertTrue(open.contains("credit.ref().source() != source"));
        assertTrue(open.contains("credits == null") && open.contains("item.ref().equals(credit.ref())"));
        assertTrue(open.contains("TmdbPersonActivity.start(activity, credit.ref(), resource, query, resource.siteKey(), detailMode)"));
        assertTrue(open.indexOf("dismiss();") < open.indexOf("TmdbPersonActivity.start"));
        assertFalse(open.contains("requests.reset(\"biography\")"));
        assertFalse(open.contains("load();"));
    }

    private long begin(Object s) throws Exception { return (long) call(s, "begin"); }

    @Test public void sectionsAreLazyAndSuccessfulSectionsDoNotRefetch() throws Exception {
        Object s = state();
        call(s, "select", "credits");
        assertEquals("idle", call(s, "status"));
        long credits = begin(s);
        assertTrue((boolean) call(s, "complete", credits, List.of("source-credit"), false));
        call(s, "select", "biography");
        assertEquals("idle", call(s, "status"));
        long bio = begin(s);
        call(s, "complete", bio, "biography", false);
        call(s, "select", "credits");
        assertEquals(List.of("source-credit"), call(s, "data"));
        assertEquals(-1L, begin(s));
        call(s, "select", "photos");
        assertEquals("idle", call(s, "status"));
        assertNull(call(s, "data"));
    }
    @Test public void tabSwitchRejectsOldResultAndReloadsInterruptedSection() throws Exception {
        Object s = state();
        call(s, "select", "photos");
        long old = begin(s);
        call(s, "select", "works");
        assertFalse((boolean) call(s, "complete", old, List.of("wrong-photo"), false));
        call(s, "select", "photos");
        assertEquals("idle", call(s, "status"));
        assertTrue(begin(s) > old);
    }
    @Test public void errorCanRetryWithoutChangingOtherSections() throws Exception {
        Object s = state();
        call(s, "select", "credits");
        call(s, "complete", begin(s), List.of("credit"), false);
        call(s, "select", "works");
        long token = begin(s);
        assertEquals(-1L, begin(s));
        assertTrue((boolean) call(s, "fail", token, "error"));
        assertEquals("error", call(s, "status"));
        call(s, "complete", begin(s), List.of(), true);
        assertEquals("empty", call(s, "status"));
        call(s, "select", "credits");
        assertEquals(List.of("credit"), call(s, "data"));
    }
    @Test public void sourceOrPersonOrBackContextRejectsStaleCallbacks() throws Exception {
        for (String next : List.of("credits", "biography", "credits")) {
            Object s = state();
            call(s, "select", "works");
            long old = begin(s);
            call(s, "reset", next);
            assertFalse((boolean) call(s, "complete", old, "old-person", false));
            assertNull(call(s, "data"));
            assertEquals("idle", call(s, "status"));
        }
    }
    @Test public void closeRejectsCallbacksAndNeverStartsMoreWork() throws Exception {
        Object s = state();
        call(s, "select", "photos");
        long old = begin(s);
        call(s, "close");
        assertFalse((boolean) call(s, "complete", old, List.of("photo"), false));
        assertFalse((boolean) call(s, "fail", old, "error"));
        assertEquals(-1L, begin(s));
    }
    @Test public void noMatchIsNotAnEmptySuccessfulPayload() throws Exception {
        Object s = state();
        call(s, "select", "credits");
        call(s, "fail", begin(s), "no-match");
        assertEquals("no-match", call(s, "status"));
        assertNull(call(s, "data"));
        assertTrue(begin(s) > 0);
    }

    private Object attribution(Object state) throws Exception {
        Method method = Class.forName("com.fongmi.android.tv.ui.dialog.MetadataPeopleDialog")
                .getDeclaredMethod("attribution", state.getClass());
        method.setAccessible(true);
        return method.invoke(null, state);
    }
    @Test public void attributionTracksOnlyCurrentBiographyAndClearsOnSwitch() throws Exception {
        var ref = new com.fongmi.android.tv.metadata.MetadataPeople.Ref(
                com.fongmi.android.tv.metadata.DetailMetadata.Source.TMDB, "31",
                com.fongmi.android.tv.metadata.MetadataPeople.EntityKind.PERSON);
        var credit = new com.fongmi.android.tv.metadata.MetadataPeople.BiographyAttribution("Wikipedia", "en",
                "https://en.wikipedia.org/wiki/Tom_Hanks", "https://creativecommons.org/licenses/by-sa/4.0/", true);
        var value = new com.fongmi.android.tv.metadata.MetadataPeople.Person(ref, "Tom", "Biography", List.of(), "", credit);
        Object state = state();
        call(state, "select", "biography");
        long token = begin(state);
        call(state, "complete", token, value, false);
        assertEquals(credit, attribution(state));
        call(state, "select", "photos");
        assertNull(attribution(state));
        call(state, "select", "biography");
        assertEquals(credit, attribution(state));
        call(state, "reset", "biography");
        assertNull(attribution(state));
        assertFalse((boolean) call(state, "complete", token, value, false));
        call(state, "complete", begin(state), new com.fongmi.android.tv.metadata.MetadataPeople.Person(ref, "Tom", "Original", List.of(), ""), false);
        assertNull(attribution(state));
        call(state, "close");
        assertNull(attribution(state));
    }
}
