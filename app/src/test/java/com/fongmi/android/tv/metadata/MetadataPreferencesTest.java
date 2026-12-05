package com.fongmi.android.tv.metadata;

import android.app.Application;

import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class)
public class MetadataPreferencesTest {
    private final Resource a = new Resource("config-a", "site", "1001");
    private final Resource b = new Resource("config-b", "site", "1001");
    private final Identity bangumi = new Identity(Source.BANGUMI, MediaType.TV, "12");
    private final Identity douban = new Identity(Source.DOUBAN, MediaType.MOVIE, "34");

    @Before public void reset() {
        Init.set(RuntimeEnvironment.getApplication());
        Prefers.getPrefers().edit().clear().commit();
    }

    @Test public void persistsSeparateBindingsAndClearsOnlyRequestedResource() {
        var writes = new MetadataPreferences();
        writes.put(a, bangumi);
        writes.put(b, douban);
        var reads = new MetadataPreferences();
        assertEquals(bangumi, reads.get(a));
        assertEquals(douban, reads.get(b));
        assertNull(reads.get(new Resource("config-a", "different-site", "1001")));
        reads.clear(a);
        assertNull(writes.get(a));
        assertEquals(douban, writes.get(b));
    }

    @Test public void legacyOffSwitchesBecomeFieldChoicesAndDoNotOverrideLaterEdits() {
        var title = new Rule(Mode.PRIORITY, List.of(Origin.DOUBAN, Origin.SOURCE, Origin.TMDB));
        var rating = new Rule(Mode.AGGREGATE, List.of(Origin.IMDB, Origin.BANGUMI, Origin.DOUBAN, Origin.TMDB));
        var original = MetadataFieldRules.defaults().withRule(Field.TITLE, title).withRule(Field.RATING, rating);
        Prefers.getPrefers().edit().putString("detail_metadata_fields_v1", original.toJson())
                .putBoolean("detail_external_metadata_DOUBAN", false)
                .putBoolean("detail_metadata_imdb", false).apply();
        var migrated = MetadataPreferences.fieldRules();
        assertEquals(List.of(Origin.SOURCE, Origin.TMDB), migrated.rule(Field.TITLE).order());
        assertEquals(new Rule(Mode.AGGREGATE, List.of(Origin.BANGUMI, Origin.TMDB)), migrated.rule(Field.RATING));
        for (Field field : Field.values()) assertFalse(migrated.rule(field).order().contains(Origin.DOUBAN));
        assertFalse(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
        assertFalse(MetadataPreferences.isImdbEnabled());
        assertTrue(MetadataPreferences.isSourceEnabled(Source.BANGUMI));
        long revision = MetadataPreferences.policyRevision();
        assertEquals(migrated, MetadataPreferences.fieldRules());
        assertEquals(revision, MetadataPreferences.policyRevision());
        assertFalse(Prefers.getBoolean("detail_external_metadata_DOUBAN", true));
        assertFalse(Prefers.getBoolean("detail_metadata_imdb", true));

        var restored = migrated.withRule(Field.TITLE, title).withRule(Field.RATING, rating);
        MetadataPreferences.setFieldRules(restored);
        assertTrue(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
        assertTrue(MetadataPreferences.isImdbEnabled());
        assertEquals(restored, MetadataPreferences.fieldRules());
    }

    @Test public void fieldDemandDrivesSourcesAndMasterPreservesChoices() {
        var rules = MetadataFieldRules.defaults();
        for (Field field : Field.values()) {
            Rule previous = rules.rule(field);
            rules = rules.withRule(field, new Rule(previous.mode(), previous.order().stream()
                    .filter(origin -> origin != Origin.BANGUMI && origin != Origin.IMDB).toList()));
        }
        MetadataPreferences.setFieldRules(rules);
        assertFalse(MetadataPreferences.isSourceEnabled(Source.BANGUMI));
        assertFalse(MetadataPreferences.isImdbEnabled());
        assertTrue(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
        assertTrue(MetadataPreferences.isSourceEnabled(Source.TMDB));
        assertTrue(MetadataPreferences.isWikidataEnabled());
        MetadataPreferences.setEnabled(false);
        assertFalse(MetadataPreferences.isWikidataEnabled());
        assertEquals(rules, MetadataPreferences.fieldRules());
        MetadataPreferences.setEnabled(true);
        assertTrue(MetadataPreferences.isWikidataEnabled());
        assertEquals(rules, MetadataPreferences.fieldRules());
    }

    @Test public void defaultMigrationDoesNotRewriteRulesOrIndependentSettings() {
        var bindings = new MetadataPreferences();
        bindings.put(a, douban);
        Prefers.getPrefers().edit().putBoolean("tmdb_enabled", false)
                .putBoolean("detail_external_metadata_TMDB", false)
                .putBoolean("detail_metadata_wikidata", false).putString("tmdb_season_probe", "season-3").apply();
        var before = Prefers.getPrefers().getAll();
        assertEquals(MetadataFieldRules.defaults(), MetadataPreferences.fieldRules());
        assertFalse(Prefers.getPrefers().contains("detail_metadata_fields_v1"));
        var after = Prefers.getPrefers().getAll();
        for (var entry : before.entrySet()) assertEquals(entry.getValue(), after.get(entry.getKey()));
        assertEquals(before.size() + 1, after.size());
        assertFalse(MetadataPreferences.isSourceEnabled(Source.TMDB));
        assertEquals(douban, bindings.get(a));
    }

    @Test public void legacyBangumiOffMigratesOnceAndResetExplicitlyRestoresDefaults() {
        Prefers.put("detail_external_metadata_BANGUMI", false);
        var rules = MetadataPreferences.fieldRules();
        assertFalse(rules.uses(Origin.BANGUMI));
        assertTrue(rules.uses(Origin.DOUBAN));
        assertEquals(rules, MetadataFieldRules.fromJson(Prefers.getString("detail_metadata_fields_v1")));
        MetadataPreferences.resetFieldRules();
        assertEquals(MetadataFieldRules.defaults(), MetadataPreferences.fieldRules());
        assertTrue(MetadataPreferences.isSourceEnabled(Source.BANGUMI));
        assertFalse(Prefers.getBoolean("detail_external_metadata_BANGUMI", true));
    }

    @Test public void deselectedProvidersNeverFetchEvenForPinnedOrImdbFallbackAndCanBeReenabled() throws Exception {
        var rules = MetadataFieldRules.defaults().without(java.util.Set.of(Origin.DOUBAN, Origin.BANGUMI));
        MetadataPreferences.setFieldRules(rules);
        var bindings = new MetadataPreferences();
        bindings.put(a, douban);
        var doubanProvider = new CountingProvider(Source.DOUBAN);
        var bangumiProvider = new CountingProvider(Source.BANGUMI);
        var repository = new MetadataRepository(List.of(doubanProvider, bangumiProvider), bindings,
                source -> MetadataPreferences.isEnabled() && MetadataPreferences.isSourceEnabled(source),
                java.time.Clock.systemUTC(), MetadataPreferences::fieldRules, MetadataPreferences::policyRevision);
        var query = new DetailMetadata.Query("Title", 2020, MediaType.MOVIE, "zh-CN");
        assertTrue(repository.search(a, Source.DOUBAN, query).isEmpty());
        repository.resolve(a, query, DetailMetadata.EMPTY, DetailMetadata.EMPTY);
        assertEquals(0, doubanProvider.requests);
        assertEquals(0, bangumiProvider.requests);
        assertEquals(douban, bindings.get(a));

        MetadataPreferences.setFieldRules(rules.withRule(Field.TITLE, new Rule(Mode.PRIORITY, List.of(Origin.DOUBAN))));
        repository.resolve(a, query, DetailMetadata.EMPTY, DetailMetadata.EMPTY);
        assertEquals(1, doubanProvider.requests);
        assertEquals(0, bangumiProvider.requests);
        MetadataPreferences.setEnabled(false);
        assertTrue(repository.search(a, Source.DOUBAN, query).isEmpty());
        assertEquals(1, doubanProvider.requests);
        assertEquals(douban, bindings.get(a));
    }

    private static final class CountingProvider implements MetadataProvider {
        private final Source source;
        private int requests;
        private CountingProvider(Source source) { this.source = source; }
        @Override public Source source() { return source; }
        @Override public List<DetailMetadata.Candidate> search(Resource resource, DetailMetadata.Query query) {
            requests++;
            return List.of();
        }
        @Override public DetailMetadata detail(Resource resource, Identity identity, String language) {
            requests++;
            return DetailMetadata.EMPTY;
        }
    }

    @Test public void fieldBoundariesCannotCollide() {
        var bindings = new MetadataPreferences();
        bindings.put(new Resource("config|site", "part", "1001"), bangumi);
        assertNull(bindings.get(new Resource("config", "site|part", "1001")));
    }

    @Test public void fieldPolicyPersistsAndResetDoesNotClearPinsOrIndependentSettings() {
        var binding = new MetadataPreferences();
        binding.put(a, bangumi);
        MetadataPreferences.setWikidataEnabled(false);
        var defaults = MetadataFieldRules.defaults();
        long before = MetadataPreferences.policyRevision();
        var changed = defaults.withRule(MetadataFieldRules.Field.TITLE,
                new MetadataFieldRules.Rule(MetadataFieldRules.Mode.PRIORITY, java.util.List.of(MetadataFieldRules.Origin.SOURCE)));
        MetadataPreferences.setFieldRules(changed);
        assertEquals(changed, MetadataPreferences.fieldRules());
        assertTrue(MetadataPreferences.policyRevision() > before);
        long after = MetadataPreferences.policyRevision();
        MetadataPreferences.setFieldRules(changed);
        assertEquals(after, MetadataPreferences.policyRevision());
        MetadataPreferences.resetFieldRules();
        assertEquals(defaults, MetadataPreferences.fieldRules());
        assertEquals(bangumi, binding.get(a));
        assertFalse(MetadataPreferences.isWikidataEnabled());
    }

    @Test public void policyRevisionChangesEvenWhenTogglesReturnToPreviousValues() {
        long before = MetadataPreferences.policyRevision();
        MetadataPreferences.setEnabled(true);
        assertEquals(before, MetadataPreferences.policyRevision());
        MetadataPreferences.setEnabled(false);
        MetadataPreferences.setEnabled(true);
        assertEquals(before + 2, MetadataPreferences.policyRevision());
        MetadataPreferences.setWikidataEnabled(false);
        assertEquals(before + 3, MetadataPreferences.policyRevision());
    }

    @Test public void onlineMasterDoesNotAlterNativeTmdbOrLegacyProviderKeys() {
        Prefers.put("tmdb_enabled", true);
        Prefers.put("detail_external_metadata_DOUBAN", false);
        MetadataPreferences.setEnabled(false);
        assertFalse(MetadataPreferences.isEnabled());
        assertFalse(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
        assertTrue(MetadataPreferences.isSourceEnabled(Source.BANGUMI));
        MetadataPreferences.setEnabled(true);
        assertFalse(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
        assertTrue(Prefers.getBoolean("tmdb_enabled"));
    }
}
