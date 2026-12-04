package com.fongmi.android.tv.metadata;

import android.app.Application;

import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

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

    @Test public void fieldBoundariesCannotCollide() {
        var bindings = new MetadataPreferences();
        bindings.put(new Resource("config|site", "part", "1001"), bangumi);
        assertNull(bindings.get(new Resource("config", "site|part", "1001")));
    }

    @Test public void fieldPolicyPersistsIndependentlyAndResetDoesNotClearPinsOrSources() {
        var binding = new MetadataPreferences();
        binding.put(a, bangumi);
        MetadataPreferences.setSourceEnabled(Source.DOUBAN, false);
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
        assertFalse(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
    }

    @Test public void policyRevisionChangesEvenWhenTogglesReturnToPreviousValues() {
        long before = MetadataPreferences.policyRevision();
        MetadataPreferences.setEnabled(true);
        assertEquals(before, MetadataPreferences.policyRevision());
        MetadataPreferences.setEnabled(false);
        MetadataPreferences.setEnabled(true);
        assertEquals(before + 2, MetadataPreferences.policyRevision());
        MetadataPreferences.setSourceEnabled(Source.BANGUMI, false);
        assertEquals(before + 3, MetadataPreferences.policyRevision());
    }

    @Test public void newOnlineControlsDoNotAlterLegacyTmdbOrIndividualChoices() {
        Prefers.put("tmdb_enabled", true);
        MetadataPreferences.setSourceEnabled(Source.DOUBAN, false);
        MetadataPreferences.setEnabled(false);
        assertFalse(MetadataPreferences.isEnabled());
        assertFalse(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
        assertTrue(MetadataPreferences.isSourceEnabled(Source.BANGUMI));
        MetadataPreferences.setEnabled(true);
        assertFalse(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
        assertTrue(Prefers.getBoolean("tmdb_enabled"));
    }
}
