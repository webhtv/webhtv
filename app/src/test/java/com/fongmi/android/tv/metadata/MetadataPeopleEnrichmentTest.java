package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.service.WikidataService;
import org.junit.Test;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.reflect.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class MetadataPeopleEnrichmentTest {
    private static final String LICENSE = "https://creativecommons.org/licenses/by-sa/4.0/";
    private MetadataPeople.Person person(String bio, MetadataPeople.EntityKind kind) {
        return new MetadataPeople.Person(new MetadataPeople.Ref(DetailMetadata.Source.TMDB, "31", kind),
                "Tom", bio, List.of(new MetadataPeople.Attribute("Born", "1956")), "https://image.tmdb.org/portrait.jpg");
    }
    private WikidataService.Entity article(String text, String language, String url, String license) {
        return new WikidataService.Entity("Q2263", "nm0000158", "American actor", "en",
                new WikidataService.Article(text, "Tom Hanks", language, url, license, true));
    }
    private MetadataPeople.Person fill(MetadataPeople.Person input, boolean total, boolean enabled,
                                      Object result, AtomicInteger calls) throws Exception {
        try {
            Class<?> helper = Class.forName("com.fongmi.android.tv.metadata.MetadataPeopleEnrichment");
            Class<?> resolver = Class.forName(helper.getName() + "$Resolver");
            Object callback = Proxy.newProxyInstance(resolver.getClassLoader(), new Class<?>[]{resolver}, (p, m, args) -> {
                calls.incrementAndGet();
                assertEquals(input.ref(), args[0]);
                assertEquals("zh-CN", args[1]);
                if (result instanceof Exception error) throw error;
                if (result instanceof Runnable action) { action.run(); return article("Late", "en", "https://en.wikipedia.org/wiki/Tom_Hanks", LICENSE); }
                return result;
            });
            Method fill = helper.getDeclaredMethod("fill", MetadataPeople.Person.class, String.class, boolean.class, boolean.class, resolver);
            fill.setAccessible(true);
            return (MetadataPeople.Person) fill.invoke(null, input, "zh-CN", total, enabled, callback);
        } catch (ClassNotFoundException missing) {
            throw new AssertionError("Missing biography enrichment implementation", missing);
        }
    }
    private Object attribution(MetadataPeople.Person value) throws Exception {
        return value.getClass().getMethod("biographyAttribution").invoke(value);
    }
    private Object field(Object value, String field) throws Exception {
        return value.getClass().getMethod(field).invoke(value);
    }
    @Test public void missingBiographyUsesVerifiedArticleAndPreservesOriginalFields() throws Exception {
        var input = person("", MetadataPeople.EntityKind.PERSON);
        var calls = new AtomicInteger();
        var output = fill(input, true, true, article("<p>Biography</p>", "en", "https://en.wikipedia.org/wiki/Tom_Hanks", LICENSE), calls);
        assertEquals("Biography", output.biography());
        assertEquals(1, calls.get());
        assertEquals(input.ref(), output.ref());
        assertEquals(input.name(), output.name());
        assertEquals(input.portrait(), output.portrait());
        assertEquals(input.attributes(), output.attributes());
        Object credit = attribution(output);
        assertEquals("Wikipedia", field(credit, "source"));
        assertEquals("en", field(credit, "language"));
        assertEquals("https://en.wikipedia.org/wiki/Tom_Hanks", field(credit, "url"));
        assertEquals(LICENSE, field(credit, "licenseUrl"));
        assertEquals(true, field(credit, "modified"));
    }
    @Test public void enrichmentPreservesAlreadySanitizedNameAndSanitizesBiographyOnce() throws Exception {
        var input = new MetadataPeople.Person(person("", MetadataPeople.EntityKind.PERSON).ref(),
                "A &lt;Alias&gt; &amp;amp; B", "", List.of(), "");
        var output = fill(input, true, true, article("Born &lt;1956&gt; &amp;amp; adapted", "en", "https://en.wikipedia.org/wiki/Tom_Hanks", LICENSE), new AtomicInteger());
        assertEquals(input.name(), output.name());
        assertEquals("Born <1956> &amp; adapted", output.biography());
    }

    @Test public void existingBiographyDisabledPolicyAndNonPersonNeverRequest() throws Exception {
        for (var kind : MetadataPeople.EntityKind.values()) {
            var existing = person("Original", kind);
            var calls = new AtomicInteger();
            assertSame(existing, fill(existing, true, true, null, calls));
            assertEquals(0, calls.get());
            if (kind != MetadataPeople.EntityKind.PERSON) {
                var empty = person("", kind);
                assertSame(empty, fill(empty, true, true, null, calls));
                assertEquals(0, calls.get());
            }
        }
        for (boolean[] flags : List.of(new boolean[]{false,true}, new boolean[]{true,false}, new boolean[]{false,false})) {
            var input = person("", MetadataPeople.EntityKind.PERSON);
            var calls = new AtomicInteger();
            assertSame(input, fill(input, flags[0], flags[1], null, calls));
            assertEquals(0, calls.get());
        }
    }
    @Test public void descriptionsEmptyArticlesAndServiceFailureKeepOriginal() throws Exception {
        var input = person("", MetadataPeople.EntityKind.PERSON);
        for (Object response : List.of(new WikidataService.Entity("Q2263", "nm0000158", "American actor", "en", null),
                article("<script>bad()</script>", "en", "https://en.wikipedia.org/wiki/Tom_Hanks", LICENSE),
                new IOException("offline"), new IllegalStateException("bad response"))) {
            assertSame(input, fill(input, true, true, response, new AtomicInteger()));
        }
        assertSame(input, fill(input, true, true, null, new AtomicInteger()));
    }
    @Test public void unsafeOrMismatchedProvenanceCannotSupplyBiography() throws Exception {
        var input = person("", MetadataPeople.EntityKind.PERSON);
        for (String url : List.of("http://en.wikipedia.org/wiki/Tom_Hanks", "https://en.wikipedia.org.evil.test/wiki/Tom_Hanks",
                "https://evil@en.wikipedia.org/wiki/Tom_Hanks", "https://en.wikipedia.org:443/wiki/Tom_Hanks",
                "https://zh.wikipedia.org/wiki/Tom_Hanks", "https://en.wikipedia.org/w/index.php?redirect=evil",
                "javascript:alert(1)", "https://en.wikipedia.org/wiki/Tom_Hanks?target=evil", "https://en.wikipedia.org/wiki/")) {
            assertSame(url, input, fill(input, true, true, article("Bio", "en", url, LICENSE), new AtomicInteger()));
        }
        for (String license : List.of("https://evil.test/", "https://creativecommons.org/publicdomain/zero/1.0/", "http://creativecommons.org/licenses/by-sa/4.0/"))
            assertSame(input, fill(input, true, true, article("Bio", "en", "https://en.wikipedia.org/wiki/Tom_Hanks", license), new AtomicInteger()));
    }
    @Test public void modelDropsUntrustedAttributionAndNeverAttributesEmptyText() {
        var input = person("", MetadataPeople.EntityKind.PERSON);
        var valid = new MetadataPeople.BiographyAttribution("Wikipedia", "en", "https://en.wikipedia.org/wiki/Tom_Hanks", LICENSE, true);
        assertNull(new MetadataPeople.Person(input.ref(), "Tom", "", List.of(), "", valid).biographyAttribution());
        assertNull(new MetadataPeople.Person(input.ref(), "Tom", "Bio", List.of(), "").biographyAttribution());
        for (var invalid : List.of(
                new MetadataPeople.BiographyAttribution("Wikidata", "en", "https://en.wikipedia.org/wiki/Tom_Hanks", LICENSE, true),
                new MetadataPeople.BiographyAttribution("Wikipedia", "zh", "https://en.wikipedia.org/wiki/Tom_Hanks", LICENSE, true),
                new MetadataPeople.BiographyAttribution("Wikipedia", "en", "https://en.wikipedia.org/wiki/Tom_Hanks", "https://evil.test/", true))) {
            assertTrue(invalid.url().isEmpty());
            assertTrue(invalid.licenseUrl().isEmpty());
            assertNull(new MetadataPeople.Person(input.ref(), "Tom", "Bio", List.of(), "", invalid).biographyAttribution());
        }
    }

    @Test public void cancellationNeverSuppliesLateBiographyAndPreservesInterrupt() throws Exception {
        var input = person("", MetadataPeople.EntityKind.PERSON);
        try {
            Thread.currentThread().interrupt();
            var calls = new AtomicInteger();
            assertSame(input, fill(input, true, true, null, calls));
            assertEquals(0, calls.get());
        } finally { Thread.interrupted(); }
        try {
            assertSame(input, fill(input, true, true, (Runnable) () -> Thread.currentThread().interrupt(), new AtomicInteger()));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
        try {
            assertSame(input, fill(input, true, true, new InterruptedIOException("cancel"), new AtomicInteger()));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
    }
}
