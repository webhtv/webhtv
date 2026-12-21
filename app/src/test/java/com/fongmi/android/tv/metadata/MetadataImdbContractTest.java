package com.fongmi.android.tv.metadata;

import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@org.robolectric.annotation.Config(sdk = 28, application = android.app.Application.class)
public class MetadataImdbContractTest {
    @org.junit.Before public void resetPreferences() {
        com.github.catvod.Init.set(org.robolectric.RuntimeEnvironment.getApplication());
        com.github.catvod.utils.Prefers.getPrefers().edit().clear().commit();
    }
    private static Path sourceFile(String first, String... rest) {
        Path path = Path.of(first, rest);
        return Files.exists(path) ? path : Path.of("..").resolve(path);
    }
    @Test public void genericSessionOwnsImdbWhileLegacyRetainsOtherOmdbRatings() throws Exception {
        String header = Files.readString(sourceFile("app/src/main/java/com/fongmi/android/tv/ui/custom/TmdbHeaderView.java"));
        String standalone = Files.readString(sourceFile("app/src/main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java"));
        String mobile = Files.readString(sourceFile("app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"));
        String tv = Files.readString(sourceFile("app/src/leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"));
        assertTrue(header.contains("!metadataRatingsOwned.getAsBoolean()"));
        assertTrue(header.contains("\"IMDB\".equals(chip[0]) && !showImdbRating()"));
        assertTrue(mobile.contains("setMetadataRatingsOwned(this::isMetadataSessionBound)"));
        assertTrue(standalone.contains("metadataSession == null || !metadataSession.isBound()"));
        assertTrue(tv.contains("OmdbService.rating(jsonObj) != null && !isMetadataSessionBound()"));
        for (String code : List.of(header, standalone, tv)) {
            assertTrue(code.contains("Rotten Tomatoes"));
            assertTrue(code.contains("Metacritic"));
        }
    }

    @Test public void standaloneRatingsUseDistinctSourcesAndTrustedIdentity() throws Exception {
        String code = Files.readString(sourceFile("app/src/main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java"));
        assertTrue(code.contains("ratingSourceLabel(DetailMetadata.RatingSource source)"));
        assertTrue(code.contains("ratingSourceColor(DetailMetadata.RatingSource source)"));
        assertTrue(code.contains("DetailMetadata.RatingSource.IMDB"));
        assertTrue(code.contains("showImdbRating()"));
        assertTrue(code.contains("OmdbService.rating(body) != null"));
        assertTrue(code.contains("metadataSession.updateTmdb(tmdb, bundle == null ? null : bundle.item(), bundle == null ? null : bundle.detail())"));
        assertTrue(code.contains("policyRevision != MetadataPreferences.policyRevision()"));
    }

    @Test public void imdbIsDefaultRatingOriginButNeverSearchIdentityOrTextOrigin() {
        assertEquals(3, DetailMetadata.Source.values().length);
        var imdb = Arrays.stream(MetadataFieldRules.Origin.values()).filter(o -> o.name().equals("IMDB")).findFirst().orElse(null);
        assertNotNull("IMDb must be a rating origin", imdb);
        for (var field : MetadataFieldRules.Field.values())
            assertEquals(field == MetadataFieldRules.Field.RATING, MetadataFieldRules.supports(field, imdb));
        assertTrue(MetadataFieldRules.defaults().rule(MetadataFieldRules.Field.RATING).order().contains(imdb));
    }

    @Test public void supplementPreferencesAreIndependentAndRevisioned() throws Exception {
        var imdb = Arrays.stream(MetadataPreferences.class.getMethods()).filter(m -> m.getName().equals("setImdbEnabled")).findFirst().orElse(null);
        var wd = Arrays.stream(MetadataPreferences.class.getMethods()).filter(m -> m.getName().equals("setWikidataEnabled")).findFirst().orElse(null);
        assertNotNull("IMDb preference required", imdb);
        assertNotNull("Wikidata preference required", wd);
        MetadataPreferences.setEnabled(true);
        imdb.invoke(null, true); wd.invoke(null, true);
        long before = MetadataPreferences.policyRevision();
        imdb.invoke(null, false);
        assertEquals(before + 1, MetadataPreferences.policyRevision());
        assertEquals(true, MetadataPreferences.class.getMethod("isWikidataEnabled").invoke(null));
        imdb.invoke(null, true);
        MetadataPreferences.setEnabled(false);
        assertEquals(false, MetadataPreferences.class.getMethod("isImdbEnabled").invoke(null));
        assertEquals(false, MetadataPreferences.class.getMethod("isWikidataEnabled").invoke(null));
        MetadataPreferences.setEnabled(true);
    }

    @Test public void sharedBiographyAttributionResourcesExistInBothLocales() throws Exception {
        for (String locale : new String[]{"values", "values-zh-rCN"}) {
            Path path = sourceFile("app/src/main/res", locale, "metadata_enrichment.xml");
            assertTrue("Missing shared enrichment resources", Files.exists(path));
            String xml = Files.readString(path);
            for (String suffix : new String[]{"source", "attribution", "license", "modified", "unmodified", "wikidata"})
assertTrue(suffix, xml.contains("metadata_biography_" + suffix));
        }
    }
}
