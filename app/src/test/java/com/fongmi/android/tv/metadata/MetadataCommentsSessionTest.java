package com.fongmi.android.tv.ui.helper;

import android.app.Application;
import androidx.fragment.app.FragmentActivity;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataComments.Page;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.github.catvod.Init;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.util.ReflectionHelpers;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class)
public class MetadataCommentsSessionTest {
    @Test public void bindUpdateAndPhotosNeverScheduleComments() {
        try (Fixture f = new Fixture()) {
            f.bind("1");
            f.drain();
            f.session.updateTmdb(DetailMetadata.EMPTY);
            f.drain();
            assertTrue(f.photoCalls > 0);
            assertEquals(0, f.commentCalls);
            assertNull(ReflectionHelpers.getField(f.session, "commentsDialog"));
        }
    }

    @Test public void bindResetStopAndCloseCancelTheOpenPanelFuture() throws InterruptedException {
        for (String action : List.of("bind", "reset", "stop", "close")) {
            try (Fixture f = new Fixture()) {
                f.bind("1");
                f.drain();
                f.session.showCommentsDialog();
                var panel = ReflectionHelpers.getField(f.session, "commentsDialog");
                assertNotNull(action, panel);
                Future<?> pending = ReflectionHelpers.getField(panel, "pending");
                assertNotNull(action, pending);
                assertTrue(action, f.started.await(5, TimeUnit.SECONDS));
                switch (action) {
                    case "bind" -> f.bind("2");
                    case "reset" -> f.session.reset();
                    case "stop" -> f.session.onStop(f.activity);
                    case "close" -> f.session.close();
                }
                assertTrue(action, pending.isCancelled());
                assertNull(ReflectionHelpers.getField(f.session, "commentsDialog"));
                assertTrue(action, f.interrupted.await(5, TimeUnit.SECONDS));
                f.drain();
                assertEquals(action, 1, f.commentCalls);
            }
        }
    }

    private static final class Fixture implements AutoCloseable {
        private static final Query QUERY = new Query("Film", 2024, MediaType.MOVIE, "en");
        final org.robolectric.android.controller.ActivityController<FragmentActivity> controller;
        final FragmentActivity activity;
        final DetailMetadataSession session;
        final ArrayDeque<Runnable> work = new ArrayDeque<>();
        private final com.fongmi.android.tv.bean.Config previousConfig;
        final CountDownLatch started = new CountDownLatch(1), interrupted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        int photoCalls, commentCalls;

        Fixture() {
            Init.set(RuntimeEnvironment.getApplication());
            MetadataPreferences.setEnabled(true);
            previousConfig = ReflectionHelpers.getField(VodConfig.get(), "config");
            ReflectionHelpers.setField(VodConfig.get(), "config", new com.fongmi.android.tv.bean.Config().interfaceKey("config"));
            controller = Robolectric.buildActivity(FragmentActivity.class).setup();
            activity = controller.get();
            var repository = new MetadataRepository(List.of(new MetadataProvider() {
                @Override public Source source() { return Source.DOUBAN; }
                @Override public Availability availability(Resource ignored) { return Availability.AVAILABLE; }
                @Override public List<Candidate> search(Resource resource, Query query) { return List.of(); }
                @Override public DetailMetadata detail(Resource resource, Identity id, String language) { return DetailMetadata.EMPTY; }
                @Override public List<String> photos(Resource resource, Identity id, String language) {
                    photoCalls++;
                    return List.of("https://example.org/photo.jpg");
                }
                @Override public Page comments(Resource resource, Identity id, Kind kind, int offset, String language)
                        throws InterruptedException {
                    commentCalls++;
                    started.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException error) {
                        interrupted.countDown();
                        throw error;
                    }
                    return new Page(kind, List.of(), 0, offset, 0);
                }
            }), new MetadataRepository.Bindings() {
                @Override public Identity get(Resource resource) { return new Identity(Source.DOUBAN, MediaType.MOVIE, "9"); }
                @Override public void put(Resource resource, Identity identity) { }
                @Override public void clear(Resource resource) { }
            }, source -> true, Clock.systemUTC());
            session = new DetailMetadataSession(activity, ignored -> {}, ignored -> {}, repository, work::add, value -> value);
        }

        void bind(String id) { session.bind(new Resource("config", "site", id), QUERY, DetailMetadata.EMPTY, null); }
        void drain() { while (!work.isEmpty()) work.remove().run(); }
        @Override public void close() {
            session.close();
            release.countDown();
            controller.pause().stop().destroy();
            ReflectionHelpers.setField(VodConfig.get(), "config", previousConfig);
        }
    }
}
