package com.fongmi.android.tv.metadata;
import org.junit.Test;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@org.robolectric.annotation.Config(sdk = 28, application = android.app.Application.class)
public class MetadataImdbRatingTest {
    @org.junit.Before public void resetPreferences() {
        com.github.catvod.Init.set(org.robolectric.RuntimeEnvironment.getApplication());
        com.github.catvod.utils.Prefers.getPrefers().edit().clear().commit();
    }
    private final Identity identity = new Identity(Source.DOUBAN, MediaType.MOVIE, "1234567");
    @Test public void trustedIdWorksWithoutWikidataAndMissingKeyDoesNoLookup() {
        boolean enabled = MetadataPreferences.isEnabled(), wiki = MetadataPreferences.isWikidataEnabled();
        var saved = MetadataPreferences.fieldRules();
        var original = MetadataFieldRules.defaults();
        AtomicInteger bridges = new AtomicInteger(), fetches = new AtomicInteger();
        MetadataImdbRating.Bridge bridge = (id, lang) -> { bridges.incrementAndGet(); return "tt1234567"; };
        MetadataImdbRating.Fetch fetch = (id, key) -> { fetches.incrementAndGet(); assertEquals("tt1234567", id); return 8.5; };
        try {
            MetadataPreferences.setEnabled(true); MetadataPreferences.setWikidataEnabled(false);
            MetadataPreferences.setFieldRules(original);
            Rating result = MetadataImdbRating.resolve(identity, "en", "tt1234567", "key123", bridge, fetch);
            assertEquals(RatingSource.IMDB, result.source()); assertEquals(8.5, result.value(), 0);
            assertEquals(0, bridges.get()); assertEquals(1, fetches.get());
            assertNull(MetadataImdbRating.resolve(identity, "en", "", "key123", bridge, fetch));
            MetadataPreferences.setWikidataEnabled(true);
            assertNull(MetadataImdbRating.resolve(identity, "en", "", "", bridge, fetch));
            assertEquals(0, bridges.get()); assertEquals(1, fetches.get());
            assertNotNull(MetadataImdbRating.resolve(identity, "en", "", "key123", bridge, fetch));
            assertEquals(1, bridges.get()); assertEquals(2, fetches.get());
            var rating = original.rule(MetadataFieldRules.Field.RATING);
            var order = new java.util.ArrayList<>(rating.order());
            order.remove(MetadataFieldRules.Origin.IMDB);
            MetadataPreferences.setFieldRules(original.withRule(MetadataFieldRules.Field.RATING,
                    new MetadataFieldRules.Rule(rating.mode(), order)));
            assertFalse(MetadataPreferences.isImdbEnabled());
            assertTrue(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
            assertTrue(MetadataPreferences.isSourceEnabled(Source.BANGUMI));
            assertNull(MetadataImdbRating.resolve(identity, "en", "tt1234567", "key123", bridge, fetch));
            assertEquals(1, bridges.get()); assertEquals(2, fetches.get());
            MetadataPreferences.setFieldRules(original);
            assertTrue(MetadataPreferences.isImdbEnabled());
            assertNotNull(MetadataImdbRating.resolve(identity, "en", "tt1234567", "key123", bridge, fetch));
            assertEquals(1, bridges.get()); assertEquals(3, fetches.get());
        } finally { MetadataPreferences.setFieldRules(saved); MetadataPreferences.setWikidataEnabled(wiki); MetadataPreferences.setEnabled(enabled); }
    }
}
