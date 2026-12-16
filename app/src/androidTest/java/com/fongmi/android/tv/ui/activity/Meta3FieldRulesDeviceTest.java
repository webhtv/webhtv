package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.*;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.ListView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.setting.Setting;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

@RunWith(AndroidJUnit4.class)
public class Meta3FieldRulesDeviceTest {
    private static final String BASE = "http://127.0.0.1:18583";
    private static final String SITE = "meta-three-fixture", VOD = "meta3a-vod-1";
    private static final String TITLE = "META-3A Raw Source Title";
    private static final Resource A = new Resource("meta3a-config-a", SITE, VOD);
    private static final Resource B = new Resource("meta3a-config-b", SITE, VOD);
    private static final Identity PIN_A = new Identity(Source.DOUBAN, MediaType.MOVIE, "101");
    private static final Identity PIN_B = new Identity(Source.BANGUMI, MediaType.MOVIE, "202");
    private static final DetailMetadata RAW = data(TITLE, "Raw source overview", null);
    private static final DetailMetadata TMDB = data("TMDB fixture", "TMDB overview", new Rating(Source.TMDB, 7.3, 10));
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final StringBuilder evidence = new StringBuilder();
    private final Map<Source, Boolean> enabled = new EnumMap<>(Source.class);
    private Map<Source, MetadataProvider> original;
    private MetadataFieldRules oldRules;
    private boolean isolated, master, tmdbEnabled;
    private String tmdbConfig;
    private int mode;

    @Before public void setUp() throws Exception {
        Assume.assumeTrue("Explicit fixture opt-in required", "true".equals(InstrumentationRegistry.getArguments().getString("meta3aFixture")));
        String pkg = ins.getTargetContext().getPackageName();
        assertTrue("Non-isolated target " + pkg, pkg.equals("com.silent.android.webhtv.meta3aphone") || pkg.equals("com.silent.android.webhtv.meta3atv"));
        isolated = true;
        master = MetadataPreferences.isEnabled(); oldRules = MetadataPreferences.fieldRules();
        tmdbEnabled = Setting.isTmdbEnabled(); tmdbConfig = Setting.getTmdbConfig(); mode = Setting.getDetailOpenMode();
        for (Source source : Source.values()) { enabled.put(source, MetadataPreferences.isSourceEnabled(source)); MetadataPreferences.setSourceEnabled(source, true); }
        MetadataPreferences.setEnabled(true); MetadataPreferences.resetFieldRules();
        Setting.putTmdbEnabled(false); Setting.putTmdbConfig("");
        original = new EnumMap<>(providers());
        providers().put(Source.DOUBAN, new Fixture(Source.DOUBAN, "101", 9.1, 10));
        providers().put(Source.BANGUMI, new Fixture(Source.BANGUMI, "202", 87, 100));
        MetadataAccess.repository().clear(A); MetadataAccess.repository().clear(B); MetadataAccess.repository().clearCache();
        CountDownLatch loaded = new CountDownLatch(1);
        Config config = Config.find(BASE + "/config1.json", 0).url(BASE + "/config1.json").name("META-3A Fixture").interfaceKey(A.configKey()).save();
        VodConfig.selectConfig(config, new Callback() {
            @Override public void success() { loaded.countDown(); }
            @Override public void error(String error) { loaded.countDown(); }
        });
        assertTrue("fixture load timeout", loaded.await(15, TimeUnit.SECONDS));
        assertFalse("fixture site missing", VodConfig.get().getSite(SITE).isEmpty());
    }

    @After public void tearDown() throws Exception {
        if (!isolated) return;
        finishResumed();
        MetadataAccess.repository().clear(A); MetadataAccess.repository().clear(B); MetadataAccess.repository().clearCache();
        if (original != null) { providers().clear(); providers().putAll(original); }
        MetadataPreferences.setFieldRules(oldRules); MetadataPreferences.setEnabled(master);
        for (Source source : enabled.keySet()) MetadataPreferences.setSourceEnabled(source, enabled.get(source));
        Setting.putTmdbEnabled(tmdbEnabled); Setting.putTmdbConfig(tmdbConfig); Setting.putDetailOpenMode(mode);
        try (FileOutputStream stream = new FileOutputStream(new File(evidenceDir(), "checks.txt"), true)) {
            stream.write(evidence.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test public void visibleFieldRulesReorderDisableResetAndPreservePins() throws Exception {
        assertTrue(MetadataAccess.repository().pin(A, PIN_A)); assertTrue(MetadataAccess.repository().pin(B, PIN_B));
        MetadataPreferences.setSourceEnabled(Source.DOUBAN, false);
        Intent intent = new Intent().setClassName(ins.getTargetContext(), "com.fongmi.android.tv.ui.activity." + (phone() ? "HomeActivity" : "SettingActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (phone()) intent.putExtra("nav_position", 1);
        ins.getTargetContext().startActivity(intent);
        await(() -> { boolean[] ok = {false}; ins.runOnMainSync(() -> ok[0] = resumed() != null); return ok[0]; }, "settings host resumed");
        Log.i("Meta3Test", "step1 launched");
        try {
                tap(view("tmdb"));
                if (!phone() && !shown("metadataFieldRules")) tap(view("tmdb"));
                Log.i("Meta3Test", "step2 tapped tmdb");
                tap(view("metadataFieldRules"));
                Log.i("Meta3Test", "step3 tapped metadataFieldRules");
                bounds(view("reset")); bounds(view("cancel"));
            capture("rules-initial");
            for (int i = 0; i < 3; i++) { tap(view("sourceLocal")); tap(text(R.string.metadata_fields_up)); }
            assertEquals(Origin.SOURCE, MetadataPreferences.fieldRules().rule(Field.TITLE).order().get(0));
            focus(view("sourceLocal"));
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            View down = text(R.string.metadata_fields_down);
            ListView menu = (ListView) down.getParent();
            ins.runOnMainSync(() -> { menu.requestFocus(); menu.setSelection(0); });
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
            await(() -> MetadataPreferences.fieldRules().rule(Field.TITLE).order().get(1) == Origin.SOURCE, "DPAD reorder");
            tap(view("sourceLocal")); tap(text(R.string.metadata_fields_up));
            chooseField(R.string.metadata_fields_overview);
            for (int i = 0; i < 2; i++) { tap(view("sourceBangumi")); tap(text(R.string.metadata_fields_up)); }
            assertEquals(Origin.BANGUMI, MetadataPreferences.fieldRules().rule(Field.OVERVIEW).order().get(0));
            chooseField(R.string.metadata_fields_rating);
            tap(view("ratingMode")); tap(text(R.string.metadata_fields_priority));
            assertEquals(Mode.PRIORITY, MetadataPreferences.fieldRules().rule(Field.RATING).mode());
            for (String id : List.of("sourceTmdb", "sourceDouban", "sourceBangumi")) { tap(view(id)); tap(text(R.string.metadata_fields_disable)); }
            assertTrue(MetadataPreferences.fieldRules().rule(Field.RATING).order().isEmpty());
            assertTrue(resolve().ratings().isEmpty());
            capture("rules-empty-rating");
            long revision = MetadataPreferences.policyRevision();
            tap(view("reset"));
            await(() -> MetadataPreferences.fieldRules().equals(MetadataFieldRules.defaults()), "one physical Reset restores defaults");
            assertTrue(MetadataPreferences.policyRevision() > revision);
            assertEquals(PIN_A, MetadataAccess.repository().pinned(A)); assertEquals(PIN_B, MetadataAccess.repository().pinned(B));
            assertFalse(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
            assertTrue(MetadataPreferences.isSourceEnabled(Source.BANGUMI)); assertTrue(MetadataPreferences.isEnabled());
            assertFalse(Setting.isTmdbEnabled()); assertEquals("", Setting.getTmdbConfig());
            focus(view("reset")); ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
            boolean[] cancelFocused = {false}; ins.runOnMainSync(() -> cancelFocused[0] = findId("cancel").hasFocus());
            assertTrue("DPAD RIGHT reaches Cancel", cancelFocused[0]);
            capture("rules-reset-dpad");
            tap(view("cancel")); await(() -> !shown("fieldSelector"), "one physical Cancel closes");
                tap(view("metadataFieldRules")); assertEquals(MetadataFieldRules.defaults(), MetadataPreferences.fieldRules()); tap(view("cancel"));
            evidence.append("PASS settings physical reorder/reset/cancel, DPAD, empty rating, two config pins and source settings preserved\n");
        } finally {
            finishResumed();
        }
    }

    @Test public void standaloneShowsFieldRulesAndThreeUnaveragedRatings() throws Exception { verifyDetail(false); }
    @Test public void nativeShowsFieldRulesAndThreeUnaveragedRatings() throws Exception { verifyDetail(true); }

    private void verifyDetail(boolean nativePage) throws Exception {
        MetadataPreferences.setFieldRules(MetadataFieldRules.defaults()
                .withRule(Field.TITLE, new Rule(Mode.PRIORITY, List.of(Origin.SOURCE)))
                .withRule(Field.OVERVIEW, new Rule(Mode.PRIORITY, List.of(Origin.BANGUMI, Origin.DOUBAN))));
        DetailMetadata display = resolve();
        assertEquals(TITLE, display.title()); assertEquals("BANGUMI overview", display.overview());
        assertEquals(List.of(new Rating(Source.TMDB,7.3,10), new Rating(Source.DOUBAN,9.1,10), new Rating(Source.BANGUMI,87,100)), display.ratings());
        Setting.putDetailOpenMode(nativePage ? Setting.DETAIL_OPEN_ORIGINAL_ENHANCED : Setting.DETAIL_OPEN_ENHANCED);
        try (ActivityScenario<AppBrandingActivity> host = ActivityScenario.launch(AppBrandingActivity.class)) {
            host.onActivity(a -> VideoActivity.start(a, SITE, VOD, TITLE));
            Activity[] target = {null};
            await(() -> {
                ins.runOnMainSync(() -> {
                    Activity a = resumed();
                    if (a == null || (nativePage ? !(a instanceof VideoActivity) : !(a instanceof TmdbDetailActivity))) return;
                    Vod raw = (Vod) field(a, nativePage ? "mVod" : "vod");
                    if (raw != null && !raw.getFlags().isEmpty()) target[0] = a;
                });
                return target[0] != null;
            }, "loaded detail");
            Activity activity = target[0];
            String apply = nativePage && !phone() ? "applyDetailMetadataOverlay" : "applyMetadataOverlay";
            try {
                awaitText(activity, "BANGUMI overview");
                invoke(activity, apply, display);
                awaitText(activity, TITLE); awaitText(activity, "BANGUMI overview");
                assertRatings(activity, true);
                assertRaw(activity, nativePage);
                capture(nativePage ? "native-three-ratings" : "standalone-three-ratings");
                if (nativePage && phone()) verifyMobileFusionHeader(activity, display);
                if (nativePage && !phone()) verifyTvRatingAndEpisodeFocus(activity, apply, display);
                MetadataPreferences.setSourceEnabled(Source.BANGUMI, false);
                DetailMetadata off = resolve(); assertEquals("DOUBAN overview", off.overview()); assertEquals(2, off.ratings().size());
                invoke(activity, apply, off); awaitText(activity, "DOUBAN overview");
                String afterOff = visibleTexts(activity).toString();
                assertFalse(afterOff.contains("87/100") || afterOff.contains("87.0/100"));
                MetadataPreferences.setFieldRules(MetadataPreferences.fieldRules().withRule(Field.RATING, new Rule(Mode.AGGREGATE, List.of())));
                DetailMetadata empty = resolve(); assertTrue(empty.ratings().isEmpty()); invoke(activity, apply, empty);
                assertRatings(activity, false); assertRaw(activity, nativePage);
                invoke(activity, apply, null); assertRaw(activity, nativePage);
                evidence.append("PASS ").append(nativePage ? "native" : "standalone").append(" SOURCE title/BANGUMI overview, TMDB7.3/10 DOUBAN9.1/10 BANGUMI87/100 provenance, source-off and empty rule, raw URL/order unchanged\n");
            } finally { ins.runOnMainSync(activity::finish); SystemClock.sleep(200); }
        }
    }

    private void verifyMobileFusionHeader(Activity activity, DetailMetadata display) throws Exception {
        invoke(activity, "applyMetadataOverlay", null);
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_FUSION);
        Throwable[] error={null};
        ins.runOnMainSync(() -> {
            try {
                activity.getIntent().putExtra("fusion", true);
                Object header=field(activity,"mTmdbHeaderView");
                header.getClass().getMethod("refreshTheme").invoke(header);
                header.getClass().getMethod("show").invoke(header);
            } catch(Throwable e) { error[0]=e; }
        });
        assertNull("direct fusion header seam: " + error[0], error[0]);
        invoke(activity, "applyMetadataOverlay", display);
        View subtitle=view("tmdbFusionSubtitle"); bounds(subtitle); bounds(view("tmdbFusionInfoCard"));
        String[] content={""}; boolean[] heroShown={true};
        ins.runOnMainSync(() -> {
            content[0]=((TextView)subtitle).getText().toString();
            View hero=activity.findViewById(R.id.tmdbNativeHero); heroShown[0]=hero!=null && hero.isShown();
        });
        assertFalse("fusion must not assert hidden native hero ratings",heroShown[0]);
        for(String score:List.of("7.3/10","9.1/10"))assertTrue(content[0],content[0].contains(score));
        assertTrue(content[0],content[0].contains("87/100")||content[0].contains("87.0/100"));
        assertRaw(activity,true); capture("mobile-fusion-three-ratings");
        evidence.append("PASS direct native fusion header rendering seam: visible subtitle/full rect, hidden hero, three raw-scale ratings and raw playback unchanged\n");
        invoke(activity,"applyMetadataOverlay",null);
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_ORIGINAL_ENHANCED);
        ins.runOnMainSync(() -> {
            try {
                activity.getIntent().removeExtra("fusion");
                Object header=field(activity,"mTmdbHeaderView"); header.getClass().getMethod("refreshTheme").invoke(header);
            } catch(Throwable e) { error[0]=e; }
        });
        assertNull(error[0]);
    }

    private DetailMetadata resolve() { return MetadataAccess.repository().resolve(A, new Query(TITLE, 2020, MediaType.UNKNOWN, "en"), RAW, TMDB); }
    private static DetailMetadata data(String title, String overview, Rating rating) { return new DetailMetadata(title, overview, "", "", 2020, "Fixture genre", "Fixture region", "Fixture actor", "Fixture director", rating); }
    private static final class Fixture implements MetadataProvider {
        private final Source source; private final String id; private final double rating; private final int scale;
        Fixture(Source source, String id, double rating, int scale) { this.source=source; this.id=id; this.rating=rating; this.scale=scale; }
        public Source source() { return source; }
        public List<Candidate> search(Resource resource, Query query) { return List.of(new Candidate(new Identity(source, MediaType.MOVIE, id), TITLE, 2020, "")); }
        public DetailMetadata detail(Resource resource, Identity identity, String language) { return data(source.name()+" title", source.name()+" overview", new Rating(source, rating, scale)); }
    }
    @SuppressWarnings("unchecked") private Map<Source, MetadataProvider> providers() throws Exception {
        java.lang.reflect.Field f = MetadataRepository.class.getDeclaredField("providers"); f.setAccessible(true);
        return (Map<Source, MetadataProvider>) f.get(MetadataAccess.repository());
    }
    private boolean phone() { return ins.getTargetContext().getPackageName().endsWith(".meta3aphone"); }
    private void chooseField(int label) {
        tap(view("fieldSelector"));
        if (label == R.string.metadata_fields_rating) {
            ins.runOnMainSync(() -> { ListView list = findList(roots().get(0)); if (list != null) list.setSelection(9); });
            SystemClock.sleep(150);
        }
        tap(text(label));
    }
    private static ListView findList(View root) {
        if (root instanceof ListView list) return list;
        if (root instanceof ViewGroup group) for (int i=0;i<group.getChildCount();i++) { ListView list=findList(group.getChildAt(i)); if(list!=null)return list; }
        return null;
    }
    private void focus(View view) {
        boolean[] result = {false}; ins.runOnMainSync(() -> result[0] = view.requestFocusFromTouch());
        ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
        ins.runOnMainSync(() -> result[0] = view.requestFocus());
        assertTrue("focus reachable", result[0]);
    }
    private void invoke(Activity activity, String method, DetailMetadata metadata) {
        Throwable[] error = {null};
        ins.runOnMainSync(() -> { try { var m = activity.getClass().getDeclaredMethod(method, DetailMetadata.class); m.setAccessible(true); m.invoke(activity, metadata); } catch (Throwable e) { error[0]=e; } });
        assertNull("render helper failed: " + error[0], error[0]); SystemClock.sleep(150);
    }
    private void verifyTvRatingAndEpisodeFocus(Activity activity, String apply, DetailMetadata display) {
        ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        View[] chip = {null};
        ins.runOnMainSync(() -> {
            View found = findContaining(activity.findViewById(R.id.tmdbOmdbRatings), "9.1/10");
            while (found != null && !found.isFocusable() && found.getParent() instanceof View parent) found = parent;
            chip[0] = found;
            if (chip[0] != null) chip[0].requestFocus();
        });
        assertNotNull("TV Douban rating chip missing", chip[0]);
        boolean[] hadChip = {false}; ins.runOnMainSync(() -> hadChip[0] = chip[0].hasFocus());
        assertTrue("TV rating chip must be focusable", hadChip[0]);
        invoke(activity, apply, display);
        String[] focusedText = {""};
        ins.runOnMainSync(() -> {
            View focused = activity.getCurrentFocus();
            if (focused != null) focusedText[0] = collectText(focused);
        });
        assertTrue("Focus must remain on same-source rating chip after rebind: " + focusedText[0], focusedText[0].contains("9.1/10"));
        View[] ep = {null}; boolean[] epFocused = {false};
        ins.runOnMainSync(() -> {
            View container = activity.findViewById(R.id.episodeContainer);
            if (container != null) { container.requestFocus(); ep[0] = activity.getCurrentFocus(); }
        });
        assertNotNull("TV episodeContainer focus missing", ep[0]);
        invoke(activity, apply, display);
        ins.runOnMainSync(() -> epFocused[0] = ep[0].hasFocus() || activity.findViewById(R.id.episodeContainer).hasFocus());
        assertTrue("Overlay rebind must not steal episode focus", epFocused[0]);
    }
    private static String collectText(View root) { List<String> list=new ArrayList<>(); collect(root,list); return String.join(" ",list); }

    private void assertRatings(Activity activity, boolean present) {
        List<List<String>> expected = List.of(List.of("7.3/10"), List.of("9.1/10"), List.of("87/100", "87.0/100"));
        if (present) await(() -> {
            String visible = visibleTexts(activity).toString();
            return expected.stream().allMatch(forms -> forms.stream().anyMatch(visible::contains));
        }, "all three original-scale ratings");
        String visible = visibleTexts(activity).toString();
        for (List<String> forms : expected) assertEquals("rating " + forms + " in " + visible, present, forms.stream().anyMatch(visible::contains));
        if (present) for (List<String> forms : expected) {
            int count = forms.stream().mapToInt(v -> visible.split(java.util.regex.Pattern.quote(v), -1).length - 1).sum();
            assertEquals("duplicate rating " + forms, 1, count);
            View[] score={null}; ins.runOnMainSync(() -> {
                for (String v : forms) { score[0]=findContaining(activity.findViewById(android.R.id.content),v); if(score[0]!=null)break; }
            });
            assertNotNull(score[0]); bounds(score[0]);
        }
        if (present) for (String label : List.of("TMDB", ins.getTargetContext().getString(R.string.metadata_match_source_douban), "Bangumi"))
            assertTrue("missing provenance " + label + " in " + visible, visible.toLowerCase().contains(label.toLowerCase()) || label.equals(ins.getTargetContext().getString(R.string.metadata_match_source_douban)) && visible.contains("DOUBAN"));
    }
    private void assertRaw(Activity activity, boolean nativePage) {
        Vod[] value={null}; ins.runOnMainSync(() -> value[0]=(Vod)field(activity,nativePage?"mVod":"vod"));
        Vod raw=value[0]; assertNotNull(raw); assertNull(raw.getTmdb()); assertEquals(TITLE,raw.getName());
        assertEquals("Fixture Line A",raw.getPlayFrom());
        assertEquals("Raw Episode 01$"+BASE+"/video/first.mp4#Raw Episode 02$"+BASE+"/video/second.mp4",raw.getPlayUrl());
        List<Episode> episodes=raw.getFlags().get(0).getEpisodes(); assertEquals(2,episodes.size());
        assertEquals("Raw Episode 01",episodes.get(0).getName()); assertEquals("Raw Episode 02",episodes.get(1).getName());
        assertEquals(BASE+"/video/first.mp4",episodes.get(0).getUrl()); assertEquals(BASE+"/video/second.mp4",episodes.get(1).getUrl());
    }
    private static Object field(Object object,String name) {
        try { var f=object.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(object); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(name,e); }
    }
    private static Activity resumed() { return ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).stream().findFirst().orElse(null); }
    private void finishResumed() { ins.runOnMainSync(() -> { Activity a=resumed(); if(a!=null)a.finish(); }); SystemClock.sleep(200); }
    @SuppressWarnings("unchecked") private static List<View> roots() {
        try { Class<?> c=Class.forName("android.view.WindowManagerGlobal"); var f=c.getDeclaredField("mViews"); f.setAccessible(true); var views=(List<View>)f.get(c.getMethod("getInstance").invoke(null)); var reversed=new ArrayList<View>(); for(int i=views.size()-1;i>=0;i--)reversed.add(views.get(i)); return reversed; }
        catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
    }
    private View findId(String name) {
        int id=ins.getTargetContext().getResources().getIdentifier(name,"id",R.class.getPackage().getName());
        if(id==0)id=ins.getTargetContext().getResources().getIdentifier(name,"id",ins.getTargetContext().getPackageName());
        for(View root:roots()){View v=root.findViewById(id);if(v!=null&&v.isShown())return v;} return null;
    }
    private boolean shown(String id) { boolean[] yes={false}; ins.runOnMainSync(() -> yes[0]=findId(id)!=null); return yes[0]; }
    private View view(String id) { View[] found={null}; await(() -> {ins.runOnMainSync(() -> found[0]=findId(id));return found[0]!=null;},"view "+id); return found[0]; }
    private View text(int resource) {
        String label=ins.getTargetContext().getString(resource); View[] result={null};
        await(() -> {ins.runOnMainSync(() -> {for(View root:roots()){result[0]=findText(root,label);if(result[0]!=null)break;}});return result[0]!=null;},"text "+label); return result[0];
    }
    private static View findContaining(View view,String text) {
        if(!view.isShown())return null;
        if(view instanceof TextView tv && tv.getText().toString().contains(text))return view;
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){View found=findContaining(group.getChildAt(i),text);if(found!=null)return found;}return null;
    }
    private static View findText(View view,String text) {
        if(!view.isShown())return null;
        if(view instanceof TextView tv && text.contentEquals(tv.getText()))return view;
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){View v=findText(group.getChildAt(i),text);if(v!=null)return v;} return null;
    }
    private Rect bounds(View view) {
        Rect full=new Rect(),visible=new Rect(),frame=new Rect(); boolean[] state=new boolean[3];
        ins.runOnMainSync(() -> view.requestRectangleOnScreen(new Rect(0,0,view.getWidth(),view.getHeight()),true));
        SystemClock.sleep(150);
        ins.runOnMainSync(() -> {int[] screen=new int[2],window=new int[2];view.getLocationOnScreen(screen);view.getLocationInWindow(window);full.set(screen[0],screen[1],screen[0]+view.getWidth(),screen[1]+view.getHeight());state[0]=view.getGlobalVisibleRect(visible);visible.offset(screen[0]-window[0],screen[1]-window[1]);view.getWindowVisibleDisplayFrame(frame);state[1]=view.isShown();state[2]=view.isEnabled();});
        String sample="id="+view.getId()+" full="+full+" visible="+visible+" frame="+frame;
        evidence.append(sample).append('\n'); assertTrue(sample,state[0]&&state[1]&&state[2]); assertFalse(sample,full.isEmpty()); assertEquals(sample,full,visible); assertTrue(sample,frame.contains(full)); return full;
    }
    private void tap(View view) {
        Rect rect=bounds(view); long now=SystemClock.uptimeMillis();
        MotionEvent down=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,rect.exactCenterX(),rect.exactCenterY(),0);
        MotionEvent up=MotionEvent.obtain(now,now+40,MotionEvent.ACTION_UP,rect.exactCenterX(),rect.exactCenterY(),0);
        down.setSource(InputDevice.SOURCE_TOUCHSCREEN);up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {assertTrue(ins.getUiAutomation().injectInputEvent(down,true));assertTrue(ins.getUiAutomation().injectInputEvent(up,true));} finally {down.recycle();up.recycle();}
        SystemClock.sleep(200);
    }
    private List<String> visibleTexts(Activity activity) {
        List<String> values=new ArrayList<>();ins.runOnMainSync(() -> collect(activity.findViewById(android.R.id.content),values));return values;
    }
    private static void collect(View view,List<String> values) {
        if(view==null||!view.isShown())return;
        if(view instanceof TextView tv)values.add(tv.getText().toString());
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++)collect(group.getChildAt(i),values);
    }
    private void awaitText(Activity activity,String text) { await(() -> visibleTexts(activity).stream().anyMatch(value -> value.contains(text)),"visible text "+text); }
    private static void await(BooleanSupplier condition,String label) {long end=SystemClock.uptimeMillis()+15000;do{if(condition.getAsBoolean())return;SystemClock.sleep(100);}while(SystemClock.uptimeMillis()<end);fail("Timeout: "+label);}
    private File evidenceDir() { File dir=ins.getTargetContext().getExternalFilesDir("meta3a-evidence");assertNotNull(dir);return dir; }
    private void capture(String name) throws Exception {
        Bitmap bitmap=ins.getUiAutomation().takeScreenshot();assertNotNull(bitmap);
        try(FileOutputStream stream=new FileOutputStream(new File(evidenceDir(),name+".png"))){assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,stream));}finally{bitmap.recycle();}
    }
}
