package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.*;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.viewpager2.widget.ViewPager2;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.TmdbPerson;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataComments;
import com.fongmi.android.tv.metadata.MetadataCommentsController;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Status;
import com.fongmi.android.tv.metadata.MetadataDetailContent;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Field;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Mode;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Origin;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Rule;
import com.fongmi.android.tv.metadata.MetadataPeople.*;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.custom.MetadataCommentsView;
import com.fongmi.android.tv.ui.helper.DetailMetadataSession;
import com.google.gson.JsonParser;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Opt-in loopback fixtures; never run on production packages. */
@RunWith(AndroidJUnit4.class)
public class InlineMetadataDeviceTest {
    private static final String SITE = "inline-device-fixture", VOD = "inline-movie";
    private static final Identity PIN = new Identity(Source.DOUBAN, MediaType.MOVIE, "301");
    private static final Ref ACTOR = new Ref(Source.DOUBAN, "701", EntityKind.PERSON);
    private static final Ref DIRECTOR = new Ref(Source.DOUBAN, "702", EntityKind.PERSON);
    private static final String COMMENT = "Deterministic inline comment: no live API.";
    private static final String REVIEW = "Deterministic inline review: no live API.";
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final StringBuilder evidence = new StringBuilder();
    private final List<String> commentRequests = new CopyOnWriteArrayList<>();
    private final AtomicInteger shortPageAttempts = new AtomicInteger();
    private Map<Source, MetadataProvider> original;
    private Activity current;
    private ServerSocket server;
    private Thread serverThread;
    private String base, oldTmdbConfig;
    private boolean oldEnabled, oldWiki, oldTmdb;
    private MetadataFieldRules oldRules;
    private int oldMode, oldTheme;
    private enum Scenario { POPULATED, EMPTY, REVIEW_ONLY }

    private Resource resource;
    private Identity oldPin;
    private Object oldConfig, oldSites, oldHome;
    private boolean sourceSwapped;
    private volatile Scenario scenario = Scenario.POPULATED;
    private MetadataDetailContent content;

    @Before public void prepare() throws Exception {
        String pkg = ins.getTargetContext().getPackageName();
        org.junit.Assume.assumeTrue("requires isolated fixture APK", pkg.equals("com.silent.android.webhtv.meta3ephone") || pkg.equals("com.silent.android.webhtv.meta3etv"));
        org.junit.Assume.assumeTrue("requires explicit opt-in", "true".equals(InstrumentationRegistry.getArguments().getString("inlineFixture")));
        oldEnabled = MetadataPreferences.isEnabled(); oldWiki = MetadataPreferences.isWikidataEnabled();
        oldRules = MetadataPreferences.fieldRules(); oldTmdb = Setting.isTmdbEnabled();
        oldTmdbConfig = Setting.getTmdbConfig(); oldMode = Setting.getDetailOpenMode(); oldTheme = Setting.getDetailThemeMode();
        original = new EnumMap<>(providers());
        for (Source source : Source.values()) providers().put(source, fixture(source));
        MetadataPreferences.setFieldRules(MetadataFieldRules.defaults().withRule(Field.RATING,
                new Rule(Mode.AGGREGATE, List.of(Origin.TMDB, Origin.DOUBAN, Origin.BANGUMI))));
        MetadataPreferences.setEnabled(true); MetadataPreferences.setWikidataEnabled(false);
        Setting.putTmdbEnabled(false); Setting.putTmdbConfig(""); MetadataAccess.repository().clearCache();
        startServer();
        content = new MetadataDetailContent(List.of(base + "/photo-one.png", base + "/photo-two.png"),
                List.of(new Credit(ACTOR, "Fixture source actor", "Actor", base + "/actor.png", CreditKind.CAST),
                        new Credit(DIRECTOR, "Fixture source director", "Director", base + "/director.png", CreditKind.CREW)));
        ins.runOnMainSync(() -> {
            VodConfig vodConfig = VodConfig.get();
            oldConfig = field(vodConfig, "config");
            oldSites = field(vodConfig, "sites");
            oldHome = field(vodConfig, "home");
            var siteJson = new com.google.gson.JsonObject();
            siteJson.addProperty("key", SITE);
            siteJson.addProperty("name", "Inline fixture");
            siteJson.addProperty("type", 1);
            siteJson.addProperty("api", base + "/api");
            Site site = Site.objectFrom(siteJson, "");
            Config config = new Config().url(base + "/config.json");
            config.setInterfaceKey("meta3i-inline-fixture");
            sourceSwapped = true;
            // The runtime setter also starts the credential scope required by detail loading.
            vodConfig.config(config);
            setField(vodConfig, "sites", List.of(site));
            setField(vodConfig, "home", site);
        });
        assertFalse(VodConfig.get().getSite(SITE).isEmpty());
    }

    @After public void restore() throws Exception {
        if (original == null) return;
        try {
            if (current != null) ins.runOnMainSync(() -> { if (!current.isFinishing()) current.finish(); });
            ins.waitForIdleSync();
            try (FileOutputStream out = new FileOutputStream(new File(evidenceDir(), "evidence.txt"), true)) {
                out.write(evidence.toString().getBytes(StandardCharsets.UTF_8));
            }
        } finally {
            try {
                if (server != null) server.close();
                if (serverThread != null) serverThread.join(3000);
            } finally {
                if (resource != null) {
                    MetadataAccess.repository().clear(resource);
                    if (oldPin != null) new MetadataPreferences().put(resource, oldPin);
                }
                providers().clear(); providers().putAll(original); MetadataAccess.repository().clearCache();
                MetadataPreferences.setFieldRules(oldRules);
                MetadataPreferences.setEnabled(oldEnabled); MetadataPreferences.setWikidataEnabled(oldWiki);
                Setting.putTmdbEnabled(oldTmdb); Setting.putTmdbConfig(oldTmdbConfig);
                Setting.putDetailOpenMode(oldMode); Setting.putDetailThemeMode(oldTheme);
                if (sourceSwapped) ins.runOnMainSync(() -> {
                    VodConfig vodConfig = VodConfig.get();
                    setField(vodConfig, "home", oldHome);
                    setField(vodConfig, "sites", oldSites);
                    vodConfig.config((Config) oldConfig);
                });
            }
        }
    }

    @Test public void standaloneMovieReusesRowsAndCleansDisabledContent() throws Exception { launch(true); verifyInline("standalone"); }
    @Test public void nativeMovieReusesRowsAndCleansDisabledContent() throws Exception { launch(false); verifyInline("native"); }

    @Test public void standaloneHidesEmptyCommentsAndBlankSupplementalCard() throws Exception { verifyEmpty(true); }
    @Test public void nativeHidesEmptyComments() throws Exception { verifyEmpty(false); }
    @Test public void standaloneDiscoversReviewOnlyComments() throws Exception { verifyReviewOnly(true); }
    @Test public void nativeDiscoversReviewOnlyComments() throws Exception { verifyReviewOnly(false); }

    private void verifyEmpty(boolean standalone) throws Exception {
        scenario = Scenario.EMPTY;
        launch(standalone);
        awaitCommentStatuses(Status.EMPTY, Status.EMPTY);
        assertDiscoveryRequests();
        ins.runOnMainSync(() -> {
            View root = current.getWindow().getDecorView();
            MetadataCommentsView view = findComments(root);
            assertNotNull("attached comments view", view);
            assertEquals("neither empty category occupies space", View.GONE, view.getVisibility());
            assertNull("no alternate comment section is shown", findShownComments(root));
            assertFalse("no empty supplemental status", containsText(root, current.getString(R.string.detail_metadata_empty)));
            if (standalone) {
                assertNotNull("embedded core matched despite the empty supplemental results", field(current, "matchedTmdbDetail"));
                View section = root.findViewById(R.id.tmdbSection);
                assertNotNull(section);
                ViewGroup links = root.findViewById(R.id.externalLinksContainer);
                if (links.getChildCount() > 0) {
                    assertEquals("real external links keep the supplemental card", View.VISIBLE, section.getVisibility());
                    links.removeAllViews();
                    invoke(current, "bindTmdbSection", new Class<?>[]{});
                }
                for (String name : List.of("personalTmdbItems", "personalDoubanItems", "personalAiItems")) {
                    List<?> recommendations = (List<?>) field(current, name);
                    if (!recommendations.isEmpty()) {
                        assertEquals("real recommendations keep the supplemental card", View.VISIBLE, section.getVisibility());
                        recommendations.clear();
                    }
                }
                invoke(current, "bindTmdbSection", new Class<?>[]{});
                assertEquals("no blank supplemental card after all content is absent", View.GONE, section.getVisibility());
            }
        });
        capture((standalone ? "standalone" : "native") + "-all-empty");
        evidence.append("PASS all-empty requests=").append(commentRequests).append('\n');
    }

    private void verifyReviewOnly(boolean standalone) throws Exception {
        scenario = Scenario.REVIEW_ONLY;
        launch(standalone);
        awaitCommentStatuses(Status.EMPTY, Status.READY);
        assertDiscoveryRequests();
        await(() -> onUi(() -> {
            MetadataCommentsView view = findShownComments(current.getWindow().getDecorView());
            return view != null && view.getHeight() > 0;
        }), "review-only rows reveal the section");
        ins.runOnMainSync(() -> {
            MetadataCommentsView view = findShownComments(current.getWindow().getDecorView());
            assertNotNull(view);
            View reviewTab = textControl(view, R.string.metadata_comments_review);
            assertNotNull(reviewTab);
            assertTrue("discovered review tab is selected", reviewTab.isSelected());
            assertTrue("review shown without user selection", containsText(view, REVIEW + " #0"));
            assertNull("background discovery does not steal focus", find(view, View::isFocused));
            if (standalone) assertEquals(View.VISIBLE, current.findViewById(R.id.tmdbSection).getVisibility());
            scrollToComments(view);
        });
        capture((standalone ? "standalone" : "native") + "-review-only");
        evidence.append("PASS review-only requests=").append(commentRequests).append('\n');
    }

    private void awaitCommentStatuses(Status shortStatus, Status reviewStatus) {
        await(() -> onUi(() -> {
            DetailMetadataSession session = session();
            if (session == null) return false;
            MetadataCommentsController controller = (MetadataCommentsController) field(session, "comments");
            return controller != null && controller.state().shortComments().status() == shortStatus
                    && controller.state().reviews().status() == reviewStatus;
        }), "SHORT " + shortStatus + ", REVIEW " + reviewStatus);
    }

    private void assertDiscoveryRequests() {
        assertEquals("only the first page of each category is probed", List.of(VOD + ":SHORT:0", VOD + ":REVIEW:0"), commentRequests);
    }

    private MetadataCommentsView findComments(View root) {
        return (MetadataCommentsView) find(root, view -> view instanceof MetadataCommentsView);
    }

    private MetadataCommentsView findShownComments(View root) {
        return (MetadataCommentsView) find(root, view -> view instanceof MetadataCommentsView && view.isShown());
    }

    private void launch(boolean standalone) {
        Setting.putDetailOpenMode(standalone ? Setting.DETAIL_OPEN_ENHANCED : Setting.DETAIL_OPEN_ORIGINAL_ENHANCED);
        Setting.putDetailThemeMode(Setting.DETAIL_STYLE_NATIVE);
        String name = "com.fongmi.android.tv.ui.activity." + (standalone ? "TmdbDetailActivity" : "VideoActivity");
        Intent intent = new Intent().setClassName(ins.getTargetContext(), name).putExtra("key", SITE).putExtra("id", VOD)
                .putExtra("name", "Inline fixture movie").putExtra("detail_mode", standalone ? Setting.DETAIL_OPEN_ENHANCED : Setting.DETAIL_OPEN_ORIGINAL_ENHANCED)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        resource = MetadataAccess.currentResource(SITE, VOD);
        oldPin = MetadataAccess.repository().pinned(resource);
        assertTrue("pin controlled Douban identity before session binds", MetadataAccess.repository().pin(resource, PIN));
        current = ins.startActivitySync(intent);
        await(() -> onUi(() -> current == resumed() && !current.isFinishing()), "fixture detail resumed");
        await(() -> onUi(() -> session() != null && session().isBound()), "real activity metadata session bound");
        if (scenario != Scenario.POPULATED) return;
        await(() -> onUi(() -> {
            int nativePeople = 0;
            for (RecyclerView list : lists()) for (Object item : adapterItems(list))
                if (item instanceof TmdbPerson person && person.getMetadataRef() == null) nativePeople++;
            return nativePeople >= 2;
        }), "native fixture cast and crew bound before enrichment");
        ins.runOnMainSync(() -> invoke(current, "applyMetadataContent", new Class<?>[]{MetadataDetailContent.class}, content));
        await(() -> onUi(() -> sourceRow(ACTOR) != null && sourceRow(DIRECTOR) != null), "source actor and director merged into existing rows");
    }

    private void verifyInline(String scenario) throws Exception {
        assertNoPrimaryMetadataActions();
        RecyclerView cast = onUiValue(() -> sourceRow(ACTOR)), crew = onUiValue(() -> sourceRow(DIRECTOR)), photos = photoRow();
        assertNotNull("source actor in existing cast row", cast); assertNotNull("source director in existing crew row", crew);
        assertNotSame("cast and crew are separate existing rows", cast, crew);
        assertTrue("existing cast remains populated", onUi(() -> cast.getAdapter().getItemCount() >= 2));
        assertTrue("existing crew remains populated", onUi(() -> crew.getAdapter().getItemCount() >= 2));
        assertNotNull("existing photo row", photos);
        List<?> rowPhotos = onUiValue(() -> new ArrayList<>(adapterItems(photos)));
        assertTrue("row includes both source images", rowPhotos.containsAll(content.photos()));
        capture(scenario + "-top");
        activate(adapterItem(photos, rowPhotos.indexOf(content.photos().get(0))));
        if (current instanceof TmdbDetailActivity) {
            assertEquals("standalone viewer and row share exact ordered list", rowPhotos, onUiValue(() -> field(current, "displayedMetadataPhotos")));
            assertEquals("standalone fixture photo count", 2, rowPhotos.size());
            await(() -> onUi(() -> galleryColor() == Color.rgb(35, 120, 160)), "standalone viewer selected first image");
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
            await(() -> onUi(() -> galleryColor() == Color.rgb(180, 80, 40)), "standalone viewer next image order");
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT);
            await(() -> onUi(() -> galleryColor() == Color.rgb(35, 120, 160)), "standalone viewer previous image order");
        } else {
        await(() -> onUi(() -> any(v -> v instanceof ViewPager2 && ((ViewPager2) v).getAdapter() != null) != null), "photo viewer opens");
        ins.runOnMainSync(() -> {
            ViewPager2 pager = (ViewPager2) any(v -> v instanceof ViewPager2 && ((ViewPager2) v).getAdapter() != null);
            assertEquals("viewer and row have identical ordered photos", rowPhotos, field(pager.getAdapter(), "urls"));
            assertEquals("clicked position preserved", rowPhotos.indexOf(content.photos().get(0)), pager.getCurrentItem());
        });
        }
        capture(scenario + "-photo-viewer"); backToDetail();
        activate(adapterItem(cast, onUiValue(() -> personIndex(cast, ACTOR))));
        await(() -> onUi(() -> any(v -> v instanceof TextView && ((TextView) v).getText().toString().contains("Fixture source biography")) != null), "source person dialog, not TMDB fetch");
        capture(scenario + "-source-person"); backToDetail();
        await(() -> onUi(() -> sourceRow(ACTOR) != null && sourceRow(DIRECTOR) != null
                && any(v -> v instanceof MetadataCommentsView && v.isShown()) != null), "source dialog dismissal refresh restores rows and comments");
        MetadataCommentsView comments = onUiValue(() -> findShownComments(current.getWindow().getDecorView()));
        assertNotNull("inline comments attached", comments);
        verifyComments(comments, scenario);
        MetadataPreferences.setEnabled(false); ins.runOnMainSync(() -> session().onStart((androidx.lifecycle.LifecycleOwner) current));
        await(() -> onUi(() -> sourceRow(ACTOR) == null && sourceRow(DIRECTOR) == null && !comments.isShown()), "policy disable removes source rows/comments");
        assertTrue("native cast preserved after disable", onUi(() -> cast.getAdapter().getItemCount() >= 1));
        assertTrue("native crew preserved after disable", onUi(() -> crew.getAdapter().getItemCount() >= 1));
        assertFalse("source gallery removed after disable", onUi(() -> adapterItems(photos).contains(content.photos().get(0))));
        assertNoPrimaryMetadataActions(); capture(scenario + "-policy-disabled");
        evidence.append("PASS ").append(scenario).append(" rows, identical photo list, source-person, comments, policy cleanup, ").append(phone() ? "touch" : "DPAD/back").append("\n");
    }

    private void verifyComments(MetadataCommentsView comments, String scenario) throws Exception {
        await(() -> onUi(() -> containsText(comments, COMMENT + " #0")), "real session automatically loads pinned short comments");
        assertCommentPresentation(comments, false);
        assertEquals("short page loaded once", 1, requestCount(MetadataComments.Kind.SHORT, 0));
        assertEquals("reviews remain lazy", 0, requestCount(MetadataComments.Kind.REVIEW, 0));
        View shortTab = onUiValue(() -> textControl(comments, R.string.metadata_comments_short));
        View reviewTab = onUiValue(() -> textControl(comments, R.string.metadata_comments_review));
        assertNotNull(shortTab); assertNotNull(reviewTab);
        await(() -> onUi(() -> shortTab.getWidth() > 0 && shortTab.getHeight() > 0), "comment controls laid out");
        if (!phone()) {
            ins.runOnMainSync(() -> assertTrue(sourceRow(DIRECTOR).requestFocus()));
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            await(() -> onUi(() -> current.getCurrentFocus() == shortTab), "DOWN enters comments from crew row");
        }
        if (phone()) ins.runOnMainSync(() -> assertTrue(shortTab.requestFocusFromTouch()));
        ins.runOnMainSync(() -> scrollToComments(comments));
        await(() -> onUi(() -> {
            Rect visible = new Rect();
            return shortTab.getGlobalVisibleRect(visible) && visible.height() == shortTab.getHeight();
        }), "comment category visible before evidence capture");
        capture(scenario + "-inline-comments");
        assertTrue("comment category stays visible in evidence", onUi(() -> {
            Rect visible = new Rect();
            return shortTab.getGlobalVisibleRect(visible) && visible.height() == shortTab.getHeight();
        }));
        ins.runOnMainSync(() -> {
            TextView expected = new TextView(comments.getContext());
            com.fongmi.android.tv.ui.custom.MetadataCommentsStyle.action(expected);
            for (int label : new int[] { R.string.metadata_comments_short, R.string.metadata_comments_review, R.string.metadata_comments_view_more }) {
                TextView control = (TextView) textControl(comments, label);
                assertNotNull(control);
                assertEquals("host palette preserves control contrast", expected.getCurrentTextColor(), control.getCurrentTextColor());
            }
        });
        if (phone()) {
            ins.runOnMainSync(() -> {
                View more = textControl(comments, R.string.metadata_comments_view_more);
                assertTrue(more.requestFocusFromTouch());
                more.requestRectangleOnScreen(new Rect(0, 0, more.getWidth(), more.getHeight()), true);
            });
            capture(scenario + "-short-more-control");
            activate(reviewTab);
        }
        else {
            ins.runOnMainSync(() -> assertTrue(shortTab.requestFocus()));
            ins.waitForIdleSync();
            assertTrue("short category owns input before DOWN", onUi(() -> current.getCurrentFocus() == shortTab));
            for (int index = 0; index < 3; index++) {
                ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
                ins.waitForIdleSync();
                if (index == 0) capture(scenario + "-short-row-focus");
                assertWholeShortRowFocused(comments, COMMENT + " #" + index);
            }
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
            ins.waitForIdleSync();
            assertWholeShortRowFocused(comments, COMMENT + " #1");
            ins.runOnMainSync(() -> assertTrue(shortTab.requestFocus()));
            ins.waitForIdleSync();
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
            try {
                await(() -> onUi(() -> current.getCurrentFocus() == reviewTab), "RIGHT focuses the actual review tab");
            } catch (AssertionError error) {
                capture(scenario + "-review-focus-failure");
                String[] description = new String[1];
                ins.runOnMainSync(() -> {
                    View focused = current.getCurrentFocus();
                    description[0] = focused instanceof TextView text ? text.getText().toString() : String.valueOf(focused);
                });
                throw new AssertionError("focus after RIGHT: " + description[0], error);
            }
        }
        await(() -> onUi(() -> containsText(comments, REVIEW + " #0")), "review tab lazily loads offline review page");
        assertCommentPresentation(comments, true);
        if (!phone()) {
            assertTrue("async review result preserves focused tab", onUi(() -> current.getCurrentFocus() == reviewTab));
            assertFalse("TV review preview caps at three", onUi(() -> containsText(comments, REVIEW + " #3")));
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT);
            await(() -> onUi(() -> current.getCurrentFocus() == shortTab && containsText(comments, COMMENT + " #0")), "LEFT restores short tab and its page");
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
            await(() -> onUi(() -> current.getCurrentFocus() == reviewTab), "RIGHT returns to loaded review tab");
            for (int index = 0; index < 3; index++) {
                String marker = REVIEW + " #" + index;
                View original = onUiValue(() -> reviewOriginal(comments, marker));
                downTo(original);
                if (index == 0) capture(scenario + "-review-original-down-focus");
                assertSummaryAboveAction(comments, marker, original);
            }
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
            View previousOriginal = onUiValue(() -> reviewOriginal(comments, REVIEW + " #1"));
            await(() -> onUi(() -> current.getCurrentFocus() == previousOriginal), "UP returns to previous original link");
            capture(scenario + "-review-original-up-focus");
            assertSummaryAboveAction(comments, REVIEW + " #1", previousOriginal);
            View more = onUiValue(() -> textControl(comments, R.string.metadata_comments_view_more));
            downTo(more);
            capture(scenario + "-review-more-focus");
            assertSummaryAboveAction(comments, REVIEW + " #2", more);
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            await(() -> onUi(() -> any(v -> v.getId() == id("commentsReview") && v.isSelected() && v.isShown()) != null), "full panel opens at reviews");
            assertCommentPresentation(commentList(), true);
            capture(scenario + "-comments-dialog"); backToDetail();
            await(() -> onUi(() -> current.getCurrentFocus() == more), "Back returns to the real inline source focus");
        }
        if (phone()) {
            activate(onUiValue(() -> textControl(comments, R.string.metadata_comments_view_more)));
            await(() -> onUi(() -> any(v -> v.getId() == id("commentsReview") && v.isSelected() && v.isShown()) != null), "phone reader opens at reviews");
            assertCommentPresentation(commentList(), true);
            capture(scenario + "-comments-dialog"); backToDetail();
        }
        assertEquals("review page shared across tab and panel", 1, requestCount(MetadataComments.Kind.REVIEW, 0));
        activate(shortTab);
        await(() -> onUi(() -> containsText(comments, COMMENT + " #0")), "return to cached short comments");
        if (phone()) activate(onUiValue(() -> textControl(comments, R.string.metadata_comments_view_more)));
        else {
            View more = onUiValue(() -> textControl(comments, R.string.metadata_comments_view_more));
            downTo(more);
            capture(scenario + "-short-more-focus");
            assertSummaryAboveAction(comments, COMMENT + " #2", more);
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
        }
        await(() -> onUi(() -> any(v -> v.getId() == id("commentsShort") && v.isSelected() && v.isShown()) != null), "full panel opens at short comments");
        assertCommentPresentation(commentList(), false);
        View page = onUiValue(() -> any(v -> v.getId() == id("commentsPage") && v.isShown()));
        assertNotNull(page); activate(page);
        await(() -> onUi(() -> page instanceof TextView text && text.getText().toString().equals(current.getString(R.string.metadata_comments_retry))), "failed second page exposes retry");
        assertTrue("error preserves already read entries", onUi(() -> containsText(comments, COMMENT + " #0")));
        capture(scenario + "-comments-page-error"); activate(page);
        await(() -> requestCount(MetadataComments.Kind.SHORT, 5) == 2, "retry uses original offset");
        await(() -> onUi(() -> any(v -> v.getId() == id("commentsList") && v instanceof RecyclerView list && list.getAdapter().getItemCount() == 6) != null), "second page recovers without losing first page");
        capture(scenario + "-comments-page-recovered");
        backToDetail();
        if (phone()) assertFalse("phone inline preview stays capped after reader paging", onUi(() -> containsText(comments, COMMENT + " #5")));
        assertEquals("no duplicate first-page fetch after opening panels", 1, requestCount(MetadataComments.Kind.SHORT, 0));
        evidence.append("PASS shared comments ").append(commentRequests).append("; retry preserved offset=5\n");
    }

    private View commentList() {
        View list = onUiValue(() -> any(v -> v.getId() == id("commentsList") && v.isShown()));
        assertNotNull("full reading list", list);
        await(() -> onUi(() -> list instanceof ViewGroup group && group.getChildCount() > 0), "panel rows attached");
        return list;
    }

    private void assertCommentPresentation(View root, boolean review) {
        assertEquals("only reviews show an original link", review,
                onUi(() -> textControl(root, R.string.metadata_comments_open) != null));
        assertTrue("shared non-focusable star rating in " + (review ? "reviews" : "short comments"),
                onUi(() -> find(root, v -> v.isShown() && v.getClass().getSimpleName().equals("MetadataCommentRatingView")
                        && !v.isFocusable()) != null));
    }

    private void assertWholeShortRowFocused(MetadataCommentsView comments, String marker) {
        ins.runOnMainSync(() -> {
            View body = find(comments, v -> v instanceof TextView text && text.isShown()
                    && text.getText().toString().contains(marker));
            assertNotNull("short body " + marker, body);
            ViewGroup row = (ViewGroup) body.getParent();
            assertSame("whole short comment owns focus", row, current.getCurrentFocus());
            assertFalse("body is not a separate focus target", body.isFocusable());
            Rect bounds = new Rect();
            assertTrue("focused row is visible", row.getGlobalVisibleRect(bounds));
            assertEquals("entire focused row is visible", row.getHeight(), bounds.height());
            int visibleParts = 0;
            for (int i = 0; i < row.getChildCount(); i++) {
                View part = row.getChildAt(i);
                if (!part.isShown()) continue;
                Rect child = new Rect();
                assertTrue("comment metadata is visible", part.getGlobalVisibleRect(child));
                assertEquals("comment metadata is not clipped", part.getHeight(), child.height());
                assertTrue("focus includes all comment content", bounds.contains(child));
                assertFalse("comment metadata is not a separate focus target", part.isFocusable());
                visibleParts++;
            }
            assertEquals("author/date, rating, and body share the focus row", 3, visibleParts);
        });
    }

    private void assertSummaryAboveAction(MetadataCommentsView comments, String marker, View target) {
        String failure = onUiValue(() -> {
            View body = find(comments, v -> v instanceof TextView label && label.isShown()
                    && label.getText().toString().contains(marker));
            Rect summary = new Rect(), action = new Rect();
            boolean bodyVisible = body != null && body.getGlobalVisibleRect(summary);
            boolean actionVisible = target.getGlobalVisibleRect(action);
            boolean visible = bodyVisible && actionVisible;
            if (current.getCurrentFocus() == target && visible && summary.height() == body.getHeight()
                    && action.height() == target.getHeight() && summary.bottom <= action.top) return null;
            StringBuilder ancestors = new StringBuilder();
            View node = target;
            for (int depth = 0; node != null && depth < 8; depth++) {
                Rect bounds = new Rect();
                boolean shown = node.getGlobalVisibleRect(bounds);
                ancestors.append(" <- ").append(node.getClass().getSimpleName()).append(" height=").append(node.getHeight())
                        .append(" visible=").append(shown).append(bounds).append(" scrollY=").append(node.getScrollY())
                        .append(" layoutRequested=").append(node.isLayoutRequested());
                node = node.getParent() instanceof View parent ? parent : null;
            }
            return "summary=" + summary + " visible=" + bodyVisible + " full=" + (body == null ? -1 : body.getHeight())
                    + " action=" + action + " visible=" + actionVisible + " full=" + target.getHeight()
                    + " focused=" + (current.getCurrentFocus() == target) + ancestors;
        });
        assertNull("focused action leaves its summary fully above it: " + marker + " " + failure, failure);
    }

    private void scrollToComments(View comments) {
        View parent = comments;
        while (parent.getParent() instanceof View ancestor) {
            parent = ancestor;
            if (parent instanceof androidx.core.widget.NestedScrollView scroll) {
                Rect rect = new Rect(0, 0, comments.getWidth(), 1);
                scroll.offsetDescendantRectToMyCoords(comments, rect);
                scroll.scrollTo(0, Math.max(0, rect.top - 12));
                break;
            }
        }
    }

    private int requestCount(MetadataComments.Kind kind, int offset) {
        String expected = resource.vodId() + ":" + kind + ":" + offset;
        return (int) commentRequests.stream().filter(expected::equals).count();
    }
    private boolean containsText(View root, String text) {
        return find(root, v -> v instanceof TextView label && label.isShown() && label.getText().toString().contains(text)) != null;
    }
    private View textControl(View root, int string) {
        return find(root, v -> v instanceof TextView label && label.isShown() && label.getText().toString().equals(current.getString(string)));
    }
    private View reviewOriginal(View comments, String marker) {
        View summary = find(comments, v -> v instanceof TextView text && text.isShown()
                && text.getText().toString().contains(marker));
        assertNotNull("review summary " + marker, summary);
        return textControl((View) summary.getParent(), R.string.metadata_comments_open);
    }

    private void downTo(View target) throws Exception {
        assertNotNull("inline comment focus target", target);
        StringBuilder trace = new StringBuilder();
        for (int step = 0; step < 5 && !onUi(() -> current.getCurrentFocus() == target); step++) {
            trace.append(onUiValue(() -> {
                View focus = current.getCurrentFocus();
                Rect rect = new Rect();
                target.getGlobalVisibleRect(rect);
                return "focus=" + (focus instanceof TextView text ? text.getText() : focus)
                        + " next=" + (focus == null ? 0 : focus.getNextFocusDownId())
                        + " target=" + target.getId() + " visible=" + rect + "; ";
            }));
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            ins.waitForIdleSync();
        }
        if (!onUi(() -> current.getCurrentFocus() == target)) capture("focus-failure");
        assertTrue("real DPAD_DOWN reaches inline comment target: " + trace, onUi(() -> current.getCurrentFocus() == target));
    }

    private MetadataComments.Entry comment(MetadataComments.Kind kind, int index) {
        String marker = kind == MetadataComments.Kind.SHORT ? COMMENT : REVIEW;
        return new MetadataComments.Entry(Source.DOUBAN, kind, kind + "-" + index,
                kind == MetadataComments.Kind.REVIEW ? "Fixture review " + index : "", marker + " #" + index,
                "Fixture reviewer " + index, 8, 10, "2026-01-01", 3, 0, "https://movie.douban.com/subject/301/comments");
    }
    private MetadataProvider fixture(Source source) {
        return new MetadataProvider() {
            public Source source() { return source; }
            public List<Candidate> search(Resource r, Query q) { return List.of(new Candidate(new Identity(source, MediaType.MOVIE, "301"), q.title(), 2020, "")); }
            public DetailMetadata detail(Resource r, Identity i, String language) { return new DetailMetadata("Inline fixture movie", "", "", "", 2020, "movie", "", "", "", null); }
            public List<Credit> people(Resource r, Identity i, String language) { return scenario == Scenario.POPULATED && source == Source.DOUBAN && content != null ? content.credits() : List.of(); }
            public List<String> photos(Resource r, Identity i, String language) { return scenario == Scenario.POPULATED && source == Source.DOUBAN && content != null ? content.photos() : List.of(); }
            public Person person(Resource r, Ref ref, String language) { return new Person(ref, "Fixture source actor", "Fixture source biography", List.of(), ""); }
            public MetadataComments.Page comments(Resource r, Identity i, MetadataComments.Kind kind, int offset, String language) {
                assertEquals(Source.DOUBAN, source);
                assertEquals("session must use the controlled Douban pin", PIN, i);
                commentRequests.add(r.vodId() + ":" + kind + ":" + offset);
                if (scenario == Scenario.EMPTY || (scenario == Scenario.REVIEW_ONLY && kind == MetadataComments.Kind.SHORT))
                    return new MetadataComments.Page(kind, List.of(), 0, offset, 0);
                if (kind == MetadataComments.Kind.SHORT && offset == 5 && shortPageAttempts.getAndIncrement() == 0)
                    throw new IllegalStateException("offline fixture: retry the same short-comment page");
                int total = kind == MetadataComments.Kind.SHORT ? 6 : 4;
                int count = Math.max(0, Math.min(MetadataComments.PAGE_SIZE, total - offset));
                List<MetadataComments.Entry> entries = new ArrayList<>();
                for (int index = offset; index < offset + count; index++) entries.add(comment(kind, index));
                return new MetadataComments.Page(kind, entries, total, offset, count);
            }
        };
    }

    private byte[] fixturePng(int color) {
        Bitmap image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888); image.eraseColor(color);
        ByteArrayOutputStream out = new ByteArrayOutputStream(); image.compress(Bitmap.CompressFormat.PNG, 100, out); image.recycle(); return out.toByteArray();
    }
    private int galleryColor() {
        View view = any(v -> v instanceof android.widget.ImageView image && image.isFocusable() && image.isShown()
                && image.getScaleType() == android.widget.ImageView.ScaleType.FIT_CENTER
                && image.getRootView() != current.getWindow().getDecorView());
        if (!(view instanceof android.widget.ImageView image)
                || !(image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable drawable)) return 0;
        Bitmap bitmap = drawable.getBitmap(); return bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2);
    }

    private void startServer() throws Exception {
        server = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1")); base = "http://127.0.0.1:" + server.getLocalPort();
        byte[] png = fixturePng(Color.rgb(35, 120, 160)), secondPng = fixturePng(Color.rgb(180, 80, 40));
        serverThread = new Thread(() -> {
            while (!server.isClosed()) try (Socket client = server.accept()) {
                client.setSoTimeout(3000);
                BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
                String request = reader.readLine(); if (request == null) continue;
                String path = request.split(" ")[1]; String line;
                while ((line = reader.readLine()) != null && !line.isEmpty()) { }
                boolean imageRequest = path.endsWith(".png"), ok = imageRequest || path.startsWith("/api");
                byte[] body = imageRequest ? (path.equals("/photo-two.png") ? secondPng : png) : (path.startsWith("/api") ? vodJson() : "unavailable").getBytes(StandardCharsets.UTF_8);
                String headers = "HTTP/1.1 " + (ok ? "200 OK" : "404 Not Found") + "\r\nContent-Type: " + (imageRequest ? "image/png" : "application/json") + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
                client.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII)); client.getOutputStream().write(body); client.getOutputStream().flush();
            } catch (Exception error) { if (!server.isClosed()) synchronized (evidence) { evidence.append("fixture error: ").append(error).append("\n"); } }
        }, "inline-loopback-fixture"); serverThread.setDaemon(true); serverThread.start();
    }
    private String vodJson() {
        String detail = "{\"id\":301,\"title\":\"Inline fixture movie\",\"release_date\":\"2020-01-01\",\"overview\":\"Local deterministic fixture only.\",\"runtime\":90,\"credits\":{\"cast\":[{\"id\":601,\"name\":\"Native TMDB actor\",\"character\":\"Actor\"}],\"crew\":[{\"id\":602,\"name\":\"Native TMDB director\",\"job\":\"Director\",\"department\":\"Directing\"}]},\"images\":{\"backdrops\":[{\"file_path\":\"" + base + "/native.png\"}]}}";
        var vod = JsonParser.parseString("{\"vod_id\":\"" + VOD + "\",\"vod_name\":\"Inline fixture movie\",\"vod_year\":\"2020\",\"vod_content\":\"Local deterministic fixture only.\",\"vod_play_from\":\"fixture\",\"vod_play_url\":\"Episode 1$" + base + "/unavailable.mp4\"}").getAsJsonObject();
        var tmdb = JsonParser.parseString("{\"schema\":1,\"id\":301,\"media_type\":\"movie\",\"language\":\"en-US\",\"complete\":[\"core\",\"credits\",\"images\"]}").getAsJsonObject();
        var metadata = JsonParser.parseString(detail).getAsJsonObject();
        if (scenario != Scenario.POPULATED) {
            metadata.remove("credits");
            metadata.remove("images");
        }
        tmdb.add("detail", metadata); vod.add("tmdb", tmdb);
        return "{\"class\":[],\"list\":[" + vod + "],\"page\":1,\"pagecount\":1,\"limit\":20,\"total\":1}";
    }

    private void assertNoPrimaryMetadataActions() {
        ins.runOnMainSync(() -> { for (String tag : List.of("metadata_people_action", "metadata_gallery_action", "metadata_comments_action"))
            assertNull("no duplicate primary action " + tag, find(current.getWindow().getDecorView(), v -> (tag.equals(v.getTag()) || v.getId() != 0 && (v.getId() == id("metadataGalleryAction") || v.getId() == id("metadataPeopleAction"))) && v.isShown())); });
    }
    private DetailMetadataSession session() { return (DetailMetadataSession) field(current, current instanceof TmdbDetailActivity ? "metadataSession" : "mMetadataSession"); }
    private List<RecyclerView> lists() { List<RecyclerView> result = new ArrayList<>(); find(current.getWindow().getDecorView(), v -> { if (v instanceof RecyclerView list) result.add(list); return false; }); return result; }
    private RecyclerView sourceRow(Ref ref) { for (RecyclerView list : lists()) if (personIndex(list, ref) >= 0) return list; return null; }
    private int personIndex(RecyclerView list, Ref ref) {
        if (list == null || list.getAdapter() == null) return -1;
        List<?> people = adapterItems(list);
        for (int i = 0; i < people.size(); i++) if (people.get(i) instanceof TmdbPerson person && ref.equals(person.getMetadataRef())) return i;
        return -1;
    }
    private List<?> adapterItems(RecyclerView list) {
        if (list.getAdapter() == null) return List.of();
        Object adapter = list.getAdapter();
        for (Class<?> type = adapter.getClass(); type != null; type = type.getSuperclass()) {
            if (!type.getName().equals("androidx.leanback.widget.ItemBridgeAdapter")) continue;
            try {
                Object items = field(adapter, "mAdapter");
                List<Object> result = new ArrayList<>();
                if (items != null) {
                    int size = (Integer) items.getClass().getMethod("size").invoke(items);
                    var get = items.getClass().getMethod("get", int.class);
                    for (int i = 0; i < size; i++) result.add(get.invoke(items, i));
                }
                return result;
            } catch (ReflectiveOperationException error) { throw new AssertionError("leanback row contents", error); }
        }
        if (adapter.getClass().getSimpleName().matches("Tmdb(Person|Cast|Photo)Adapter")) return (List<?>) field(adapter, "items");
        return List.of();
    }
    private RecyclerView photoRow() { return onUiValue(() -> { for (RecyclerView list : lists()) if (adapterItems(list).containsAll(content.photos())) return list; return null; }); }

    private View adapterItem(RecyclerView list, int position) {
        assertTrue("fixture item index", position >= 0); ins.runOnMainSync(() -> list.scrollToPosition(position)); reveal(list);
        await(() -> onUi(() -> list.findViewHolderForAdapterPosition(position) != null), "row item rendered");
        return onUiValue(() -> list.findViewHolderForAdapterPosition(position).itemView);
    }
    private void reveal(View view) { ins.runOnMainSync(() -> view.requestRectangleOnScreen(new Rect(0, 0, view.getWidth(), view.getHeight()), true)); ins.waitForIdleSync(); }
    private void activate(View view) {
        reveal(view);
        if (phone()) ins.runOnMainSync(() -> assertTrue("real row click", view.performClick()));
        else {
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            ins.runOnMainSync(() -> assertTrue("TV row accepts focus", view.requestFocus()));
            assertTrue("TV row focused", onUi(view::hasFocus)); ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
        }
        ins.waitForIdleSync();
    }
    private void backToDetail() {
        ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); ins.waitForIdleSync();
        assertTrue("back preserves detail", onUi(() -> current == resumed() && !current.isFinishing()));
        if (!phone()) assertNotNull("TV focus retained after back", onUiValue(() -> current.getWindow().getDecorView().findFocus()));
    }
    private boolean phone() { return BuildConfig.FLAVOR.contains("mobile"); }
    private int id(String name) { return ins.getTargetContext().getResources().getIdentifier(name, "id", ins.getTargetContext().getPackageName()); }
    private Activity resumed() { var activities = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED); return activities.isEmpty() ? null : activities.iterator().next(); }
    private boolean onUi(BooleanSupplier supplier) { boolean[] value = {false}; ins.runOnMainSync(() -> value[0] = supplier.getAsBoolean()); return value[0]; }
    @SuppressWarnings("unchecked") private <T> T onUiValue(java.util.function.Supplier<T> supplier) { Object[] value = {null}; ins.runOnMainSync(() -> value[0] = supplier.get()); return (T) value[0]; }
    private View find(View root, Predicate<View> predicate) { if (root == null) return null; if (predicate.test(root)) return root; if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) { View result = find(group.getChildAt(i), predicate); if (result != null) return result; } return null; }
    @SuppressWarnings("unchecked") private View any(Predicate<View> predicate) {
        try {
            Class<?> type = Class.forName("android.view.WindowManagerGlobal"); Object manager = type.getMethod("getInstance").invoke(null);
            var member = type.getDeclaredField("mViews"); member.setAccessible(true);
            for (View root : new ArrayList<>((List<View>) member.get(manager))) {
                if (!root.isShown()) continue;
                boolean owned = root == current.getWindow().getDecorView() || find(root, v -> { Context c = v.getContext(); while (c instanceof ContextWrapper && c != current) { Context next = ((ContextWrapper) c).getBaseContext(); if (next == c) break; c = next; } return c == current; }) != null;
                if (owned) { View found = find(root, predicate); if (found != null) return found; }
            }
            return null;
        } catch (Exception error) { throw new AssertionError(error); }
    }
    private java.lang.reflect.Field declaredField(Object object, String name) throws NoSuchFieldException { Class<?> type = object.getClass(); while (type != null) { try { var field = type.getDeclaredField(name); field.setAccessible(true); return field; } catch (NoSuchFieldException ignored) { type = type.getSuperclass(); } } throw new NoSuchFieldException(name); }
    private Object field(Object object, String name) { try { return declaredField(object, name).get(object); } catch (Exception error) { throw new AssertionError(name, error); } }
    private void setField(Object object, String name, Object value) { try { declaredField(object, name).set(object, value); } catch (Exception error) { throw new AssertionError(name, error); } }
    private void invoke(Object object, String name, Class<?>[] types, Object... args) { try { var method = object.getClass().getDeclaredMethod(name, types); method.setAccessible(true); method.invoke(object, args); } catch (Exception error) { throw new AssertionError(name, error); } }
    @SuppressWarnings("unchecked") private Map<Source, MetadataProvider> providers() { return (Map<Source, MetadataProvider>) field(MetadataAccess.repository(), "providers"); }
    private void await(BooleanSupplier condition, String message) { long end = SystemClock.uptimeMillis() + 20000; while (SystemClock.uptimeMillis() < end) { if (condition.getAsBoolean()) return; ins.waitForIdleSync(); SystemClock.sleep(30); } throw new AssertionError("render timeout: " + message); }
    private File evidenceDir() { File dir = new File(ins.getTargetContext().getExternalFilesDir(null), "inline-evidence"); assertTrue(dir.isDirectory() || dir.mkdirs()); return dir; }
    private void capture(String name) throws Exception {
        CountDownLatch frames = new CountDownLatch(1); ins.runOnMainSync(() -> current.getWindow().getDecorView().postOnAnimation(() -> current.getWindow().getDecorView().postOnAnimation(frames::countDown)));
        assertTrue("two rendered frames", frames.await(3, TimeUnit.SECONDS)); ins.waitForIdleSync(); Bitmap bitmap = ins.getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        try (FileOutputStream out = new FileOutputStream(new File(evidenceDir(), name + ".png"))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)); } finally { bitmap.recycle(); }
        evidence.append("AFTER ").append(name).append(" package=").append(ins.getTargetContext().getPackageName()).append(" viewport=").append(ins.getTargetContext().getResources().getDisplayMetrics()).append(" theme=native\n");
    }
}
