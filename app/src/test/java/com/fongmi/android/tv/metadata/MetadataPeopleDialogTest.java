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
}
