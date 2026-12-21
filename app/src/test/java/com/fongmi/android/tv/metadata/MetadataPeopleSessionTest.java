package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.App;
import android.os.Looper;
import android.view.View;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.RecyclerView;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.databinding.DialogMetadataPeopleBinding;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataPeople.*;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.ui.dialog.MetadataPeopleDialog;
import com.github.catvod.Init;
import java.lang.reflect.Method;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;

public class MetadataPeopleSessionTest {
    private boolean allowed(BooleanSupplier current) throws Exception {
        Method gate;
        try { gate = TmdbNavigation.class.getDeclaredMethod("metadataCurrent", BooleanSupplier.class); }
        catch (NoSuchMethodException missing) { fail("Scoped work navigation predicate is missing"); return false; }
        gate.setAccessible(true);
        return (boolean) gate.invoke(null, current);
    }
    @Test public void scopedWorkRequiresExplicitCurrentScope() throws Exception {
        assertFalse(allowed(null));
        assertFalse(allowed(() -> false));
        assertTrue(allowed(() -> true));
    }
    @Test public void staleOrUnsafePredicateNeverAuthorizesNavigation() throws Exception {
        AtomicBoolean current = new AtomicBoolean(true);
        assertTrue(allowed(current::get));
        current.set(false);
        assertFalse(allowed(current::get));
        assertFalse(allowed(() -> { throw new IllegalStateException("closed session"); }));
    }

    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @RunWith(RobolectricTestRunner.class)
    @org.robolectric.annotation.Config(sdk = 28, application = TestApp.class)
    @ConscryptMode(ConscryptMode.Mode.OFF)
    public static class NativeTest {
        @Test public void onePanelAndNoEagerPersonSections() {
            try (Fixture f = new Fixture()) {
                f.session.showPeopleDialog();
                var panel = f.panel();
                var request = f.pending();
                f.session.showPeopleDialog();
                assertSame(panel, f.panel());
                assertSame(request, f.pending());
                assertTrue(f.calls.isEmpty());
                f.runNext();
                assertEquals(List.of("people"), f.calls);
                assertEquals(1, f.binding().peopleList.getAdapter().getItemCount());
                f.credit();
                assertEquals(List.of("people"), f.calls);
                f.runNext();
                assertEquals(List.of("people", "biography"), f.calls);
                assertTrue(f.binding().peopleBiographyText.getText().toString().contains("Biography"));
                assertEquals(View.VISIBLE, f.binding().peopleClose.getVisibility());
                assertEquals(View.VISIBLE, f.binding().peopleBack.getVisibility());
            }
        }

        @Test public void stopResetRebindConfigAndCloseCancelPendingPanel() {
            for (String action : List.of("stop", "reset", "rebind", "config", "close")) {
                try (Fixture f = new Fixture()) {
                    f.session.showPeopleDialog();
                    var panel = f.panel();
                    var pending = f.pending();
                    switch (action) {
                        case "stop" -> f.controller.pause().stop();
                        case "reset" -> f.session.reset();
                        case "rebind" -> f.session.bind(new Resource("config", "site", "other"), Fixture.QUERY, DetailMetadata.EMPTY, null);
                        case "config" -> panel.onConfig(new ConfigEvent(ConfigEvent.Type.VOD));
                        case "close" -> f.session.close();
                    }
                    assertFalse(action, panel.isShowing());
                    assertTrue(action, pending.isCancelled());
                    pending.run();
                    assertTrue(action, f.calls.isEmpty());
                }
            }
        }

        @Test public void photosEmptyAndWorksRetryStayIndependent() {
            try (Fixture f = new Fixture()) {
                f.session.showPeopleDialog();
                f.runNext();
                f.credit();
                f.runNext();
                f.binding().peoplePhotos.performClick();
                f.runNext();
                assertEquals(f.activity.getString(com.fongmi.android.tv.R.string.metadata_people_photos_empty), f.binding().peopleStatus.getText().toString());
                f.binding().peopleWorks.performClick();
                f.runNext();
                assertEquals(View.VISIBLE, f.binding().peopleRetry.getVisibility());
                f.binding().peopleRetry.performClick();
                f.runNext();
                assertEquals(1, f.binding().peopleList.getAdapter().getItemCount());
                f.binding().peoplePhotos.performClick();
                assertTrue(f.work.isEmpty());
                assertEquals(List.of("people", "biography", "photos", "works", "works"), f.calls);
            }
        }

        @Test public void closeRejectsQueuedUiResultAndInvalidatesScope() {
            try (Fixture f = new Fixture()) {
                f.session.showPeopleDialog();
                var panel = f.panel();
                ReflectionHelpers.setField(panel, "ui", (Executor) f.ui::add);
                f.work.remove().run();
                assertEquals(List.of("people"), f.calls);
                assertEquals(1, f.ui.size());
                panel.dismiss();
                f.ui.remove().run();
                assertFalse(panel.isShowing());
                Set<?> scopes = ReflectionHelpers.getField(panel, "acquiredScopes");
                assertTrue(scopes.isEmpty());
            }
        }

        @Test public void policyAndPinAbaDismissBeforeOldRequestRuns() {
            for (String change : List.of("source", "master", "wikidata", "pin")) {
                try (Fixture f = new Fixture()) {
                    f.session.showPeopleDialog();
                    var panel = f.panel();
                    var pending = f.pending();
                    var original = MetadataPreferences.fieldRules();
                    switch (change) {
                        case "pin" -> { f.repository.clear(Fixture.RESOURCE); f.repository.pin(Fixture.RESOURCE, Fixture.ID); }
                        case "master" -> { MetadataPreferences.setEnabled(false); MetadataPreferences.setEnabled(true); }
                        case "wikidata" -> { MetadataPreferences.setWikidataEnabled(false); MetadataPreferences.setWikidataEnabled(true); }
                        case "source" -> {
                            var disabled = original;
                            for (var field : MetadataFieldRules.Field.values()) {
                                var rule = disabled.rule(field);
                                var order = new ArrayList<>(rule.order());
                                order.remove(MetadataFieldRules.Origin.DOUBAN);
                                disabled = disabled.withRule(field, new MetadataFieldRules.Rule(rule.mode(), order));
                            }
                            MetadataPreferences.setFieldRules(disabled);
                            assertFalse(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
                            assertEquals(Fixture.ID, f.repository.pinned(Fixture.RESOURCE));
                            MetadataPreferences.setFieldRules(original);
                        }
                    }
                    assertTrue(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
                    assertEquals(original, MetadataPreferences.fieldRules());
                    assertEquals(Fixture.ID, f.repository.pinned(Fixture.RESOURCE));
                    Shadow.<ShadowLooper>extract(Looper.getMainLooper()).idle();
                    assertFalse(panel.isShowing());
                    assertTrue(pending.isCancelled());
                    pending.run();
                    assertTrue(f.calls.isEmpty());
                }
            }
        }

        private static final class Fixture implements AutoCloseable {
            static final Resource RESOURCE = new Resource("config", "site", "people-fixture");
            static final Query QUERY = new Query("Example", 2024, MediaType.MOVIE, "en");
            static final Identity ID = new Identity(Source.DOUBAN, MediaType.MOVIE, "42");
            final ActivityController<FragmentActivity> controller;
            final FragmentActivity activity;
            final MetadataRepository repository;
            final DetailMetadataSession session;
            final ArrayDeque<Runnable> work = new ArrayDeque<>(), ui = new ArrayDeque<>();
            final List<String> calls = new ArrayList<>();
            final Config previousConfig;
            boolean failWorks = true;

            Fixture() {
                Init.set(RuntimeEnvironment.getApplication());
                MetadataPreferences.setEnabled(true);
                MetadataPreferences.setWikidataEnabled(true);
                MetadataPreferences.resetFieldRules();
                previousConfig = ReflectionHelpers.getField(VodConfig.get(), "config");
                ReflectionHelpers.setField(VodConfig.get(), "config", new Config().interfaceKey("config"));
                controller = Robolectric.buildActivity(FragmentActivity.class).setup();
                activity = controller.get();
                repository = new MetadataRepository(List.of(new MetadataProvider() {
                    final Ref ref = new Ref(Source.DOUBAN, "7", EntityKind.PERSON);
                    @Override public Source source() { return Source.DOUBAN; }
                    @Override public Availability availability(Resource resource) { return Availability.AVAILABLE; }
                    @Override public List<Candidate> search(Resource r, Query q) {
                        return List.of(new Candidate(ID, q.title(), q.year(), ""));
                    }
                    @Override public DetailMetadata detail(Resource r, Identity id, String language) { return DetailMetadata.EMPTY; }
                    @Override public List<Credit> people(Resource r, Identity id, String language) {
                        calls.add("people"); return List.of(new Credit(ref, "Actor", "Lead", ""));
                    }
                    @Override public Person person(Resource r, Ref person, String language) {
                        calls.add("biography"); return new Person(ref, "Actor", "Biography", List.of(), "");
                    }
                    @Override public Photos personPhotos(Resource r, Ref person, String language) {
                        calls.add("photos"); return new Photos(List.of(), true);
                    }
                    @Override public Works personWorks(Resource r, Ref person, String language) throws Exception {
                        calls.add("works"); if (failWorks) { failWorks = false; throw new java.io.IOException("fixture"); }
                        return new Works(List.of(new Work(ID.source(), "43", "movie", "Work", "", 2024, "", "Lead")), true);
                    }
                }), new MetadataPreferences(), source -> MetadataPreferences.isEnabled() && MetadataPreferences.isSourceEnabled(source),
                        Clock.systemUTC(), MetadataPreferences::fieldRules, MetadataPreferences::policyRevision);
                repository.pin(RESOURCE, ID);
                session = new DetailMetadataSession(activity, ignored -> {}, ignored -> {}, repository, work::add, value -> value);
                session.bind(RESOURCE, QUERY, DetailMetadata.EMPTY, null);
                work.clear();
            }
            MetadataPeopleDialog panel() { return ReflectionHelpers.getField(session, "peopleDialog"); }
            FutureTask<Void> pending() { return ReflectionHelpers.getField(panel(), "pending"); }
            DialogMetadataPeopleBinding binding() { return ReflectionHelpers.getField(panel(), "binding"); }
            void runNext() { work.remove().run(); Shadow.<ShadowLooper>extract(Looper.getMainLooper()).idle(); }
            @SuppressWarnings({"unchecked", "rawtypes"}) void credit() {
                var list = binding().peopleList;
                RecyclerView.Adapter adapter = list.getAdapter();
                var holder = adapter.createViewHolder(list, adapter.getItemViewType(0));
                adapter.bindViewHolder(holder, 0);
                holder.itemView.performClick();
            }
            @Override public void close() {
                session.close(); repository.clear(RESOURCE);
                MetadataPreferences.setEnabled(true); MetadataPreferences.setWikidataEnabled(true);
                MetadataPreferences.resetFieldRules();
                controller.pause().stop().destroy();
                ReflectionHelpers.setField(VodConfig.get(), "config", previousConfig);
            }
        }
    }
}
