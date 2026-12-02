package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.TmdbEpisode;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.TmdbEpisodeMatchCache.Scope;
import com.fongmi.android.tv.ui.adapter.FlagAdapter;
import com.fongmi.android.tv.ui.dialog.TmdbEpisodeMatchDialog;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeMatchStore;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

/** Runs on an isolated app ID: no source configuration, credentials, or actual playback required. */
@RunWith(AndroidJUnit4.class)
public class TmdbEpisodeManualMatchDeviceTest {
    private Activity activity;
    private Episode source;
    private Episode following;
    private Flag fixtureFlag;
    private TextView card;
    private TmdbEpisodeMatchDialog.Session session;
    private final Scope scope=new Scope(970701,"tmdb-ep01-fixture","fixture","Original source title","fixture#0");
    private final AtomicInteger play=new AtomicInteger();
    private static final int MEDIA=97001;

    private void setup(Activity host,TmdbEpisodeMatchDialog.Loader loader) {
        activity=host; TmdbEpisodeMatchStore.clear(scope);
        source=Episode.create("Finale (source has no number)","fixture://do-not-play");
        Flag flag=new Flag("fixture"); flag.getEpisodes().add(source);
        following=Episode.create("Following source","fixture://following");flag.getEpisodes().add(following);fixtureFlag=flag;
        TmdbEpisode automatic=new TmdbEpisode(1,"Automatic title","","","",0,0,0,1);
        source.setTmdbEpisode(automatic);
        card=new TextView(host); card.setText("Long press: "+source.getName());
        card.setTextSize(22); card.setPadding(32,64,32,64); card.setFocusable(true);
        host.setContentView(card);
        session=new TmdbEpisodeMatchDialog.Session(host,scope,flag,
            new TmdbItem(MEDIA,"tv","Fixture TV","","","",""),Map.of(1,3),false,loader,
            ()->!host.isDestroyed(),()->card.setText(source.getDisplayName()));
        card.setOnLongClickListener(v->session.showMenu(source,()->play.incrementAndGet(),()->{}));
        card.requestFocus();
    }
    private List<TmdbEpisode> realRows(int season) {
        return List.of(new TmdbEpisode(1,"Automatic title","","","",0,0,0,season),
            new TmdbEpisode(2,"Real fetched row two","","","",0,0,0,season),
            new TmdbEpisode(3,"Real fetched row three","","","",0,0,0,season));
    }
    private void longPress() {
        final int[] xy=new int[2];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{card.getLocationOnScreen(xy);xy[0]+=card.getWidth()/2;xy[1]+=card.getHeight()/2;});
        long down=SystemClock.uptimeMillis();
        MotionEvent first=MotionEvent.obtain(down,down,MotionEvent.ACTION_DOWN,xy[0],xy[1],0);first.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        InstrumentationRegistry.getInstrumentation().sendPointerSync(first);first.recycle();
        SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout()+120);
        MotionEvent last=MotionEvent.obtain(down,SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,xy[0],xy[1],0);last.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        InstrumentationRegistry.getInstrumentation().sendPointerSync(last);last.recycle();
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private AccessibilityNodeInfo find(String text) {
        AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
        if(root==null)return null;
        List<AccessibilityNodeInfo> nodes=root.findAccessibilityNodeInfosByText(text);
        for(AccessibilityNodeInfo node:nodes)if(node.isVisibleToUser())return node;
        return null;
    }
    private AccessibilityNodeInfo waitFor(String text) {
        long until=SystemClock.uptimeMillis()+10000;
        UiAutomation automation=InstrumentationRegistry.getInstrumentation().getUiAutomation();
        while(SystemClock.uptimeMillis()<until) {
            AccessibilityNodeInfo node=find(text);
            if(node!=null) {
                try { automation.waitForIdle(200,2000); } catch(java.util.concurrent.TimeoutException ignored) { }
                node=find(text);
                if(node!=null)return node;
            }
            SystemClock.sleep(50);
        }
        fail("Missing visible UI content: "+text);return null;
    }
    private void click(String text) {
        long until=SystemClock.uptimeMillis()+10000;
        while(SystemClock.uptimeMillis()<until) {
            AccessibilityNodeInfo node=find(text);
            if(node!=null) {
                android.graphics.Rect bounds=new android.graphics.Rect();node.getBoundsInScreen(bounds);
                AccessibilityNodeInfo action=node;
                while(action!=null && !action.isClickable())action=action.getParent();
                if(action!=null && action.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {InstrumentationRegistry.getInstrumentation().waitForIdleSync();return;}
                if(!bounds.isEmpty()) {
                    long down=SystemClock.uptimeMillis();
                    MotionEvent first=MotionEvent.obtain(down,down,MotionEvent.ACTION_DOWN,bounds.centerX(),bounds.centerY(),0);first.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                    InstrumentationRegistry.getInstrumentation().sendPointerSync(first);first.recycle();
                    MotionEvent last=MotionEvent.obtain(down,SystemClock.uptimeMillis()+50,MotionEvent.ACTION_UP,bounds.centerX(),bounds.centerY(),0);last.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                    InstrumentationRegistry.getInstrumentation().sendPointerSync(last);last.recycle();
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync();return;
                }
            }
            SystemClock.sleep(40);
        }
        fail("Missing accessible action: "+text);
    }
    private String label(int id) { return activity.getString(id); }
    private String currentCardText() {
        String[] value={""};InstrumentationRegistry.getInstrumentation().runOnMainSync(()->value[0]=card.getText().toString());return value[0];
    }
    private void capture(String name,String expectedVisibleText) throws Exception {
        UiAutomation automation=InstrumentationRegistry.getInstrumentation().getUiAutomation();
        boolean hostContent=expectedVisibleText.equals(currentCardText());
        if(!hostContent) waitFor(expectedVisibleText);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        try { automation.waitForIdle(250,5000); } catch(java.util.concurrent.TimeoutException ignored) { }
        if(hostContent) {
            CountDownLatch drawn=new CountDownLatch(1);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
                assertTrue(card.isShown());assertEquals(expectedVisibleText,card.getText().toString());
                card.postOnAnimation(()->card.postOnAnimation(drawn::countDown));
            });
            assertTrue("host content did not draw",drawn.await(5,TimeUnit.SECONDS));
        } else waitFor(expectedVisibleText);
        Bitmap image=automation.takeScreenshot();
        assertNotNull(image);
        File folder=new File(activity.getExternalFilesDir(null),"tmdb-ep01");assertTrue(folder.isDirectory() || folder.mkdirs());
        try(FileOutputStream stream=new FileOutputStream(new File(folder,name+".png"))) { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,stream)); }
        image.recycle();
        if(!hostContent) waitFor(expectedVisibleText);
    }
    @Test public void longPressSavePersistRestoreAndDpad() throws Exception {
        try(ActivityScenario<AppBrandingActivity> scenario=ActivityScenario.launch(AppBrandingActivity.class)) {
            scenario.onActivity(host->setup(host,this::realRows));
            longPress(); waitFor(label(R.string.tmdb_episode_match_manual)); capture("menu-after",label(R.string.tmdb_episode_match_manual));
            assertNotNull(waitFor(label(R.string.tmdb_episode_match_play)));
            assertNotNull(waitFor(label(R.string.tmdb_episode_match_details)));
            click(label(R.string.tmdb_episode_match_manual));
            click(activity.getString(R.string.tmdb_episode_match_season,1));
            click("Real fetched row two");
            capture("spread-after",label(R.string.tmdb_episode_match_spread));
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
            click(label(R.string.tmdb_episode_match_apply));
            assertTrue(source.isManualTmdbEpisode());assertEquals(2,source.getTmdbEpisode().getNumber());
            assertTrue(following.isManualTmdbEpisode());assertEquals(3,following.getTmdbEpisode().getNumber());
            assertEquals(1,TmdbEpisodeMatchStore.load(scope,MEDIA,"tv").size());assertEquals(0,play.get());
            assertEquals("fixture://do-not-play",source.getUrl());
            capture("saved-after",currentCardText());
            CountDownLatch reloaded=new CountDownLatch(1);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
                session.discard();
                session=new TmdbEpisodeMatchDialog.Session(activity,scope,fixtureFlag,new TmdbItem(MEDIA,"tv","Fixture TV","","","",""),
                    Map.of(1,0),false,this::realRows,()->!activity.isDestroyed(),()->{card.setText(source.getDisplayName());if(source.isManualTmdbEpisode())reloaded.countDown();});
                session.refresh();
            });
            assertTrue(reloaded.await(5,TimeUnit.SECONDS));
            assertEquals(2,source.getTmdbEpisode().getNumber());assertEquals(3,following.getTmdbEpisode().getNumber());
            longPress();waitFor(label(R.string.tmdb_episode_match_restore));capture("manual-menu-after",label(R.string.tmdb_episode_match_restore));
            click(label(R.string.tmdb_episode_match_restore));
            assertFalse(source.isManualTmdbEpisode());assertEquals("Automatic title",source.getTmdbEpisode().getTitle());
            assertTrue(TmdbEpisodeMatchStore.load(scope,MEDIA,"tv").isEmpty());
            capture("restored-after",currentCardText());
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->TmdbEpisodeMatchStore.clear(scope));
        }
    }
    @Test public void reversedFlavorAdapterSessionKeepsSourceSpreadAndHistoryIdentity() throws Exception {
        try(ActivityScenario<AppBrandingActivity> scenario=ActivityScenario.launch(AppBrandingActivity.class)) {
            CountDownLatch mapped=new CountDownLatch(1);
            Episode a=Episode.create("1","a"),b=Episode.create("2","b"),c=Episode.create("3","c");
            b.setTmdbEpisode(new TmdbEpisode(2,"Automatic B","","","",0,0,0,1));
            Flag flag=new Flag("reverse-fixture");flag.getEpisodes().addAll(List.of(a,b,c));
            FlagAdapter adapter=new FlagAdapter(item->{});adapter.addAll(List.of(flag));adapter.reverse();
            assertEquals(List.of(c,b,a),flag.getEpisodes());
            Scope reverseScope=new Scope(970702,"reverse-fixture","fixture","Original source title","reverse#0");
            TmdbEpisodeMatchStore.clear(reverseScope);
            TmdbEpisodeMatchStore.save(reverseScope,MEDIA,"tv",List.of(
                new com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch.Anchor(1,"2",1,5,true)));
            scenario.onActivity(host->{
                session=new TmdbEpisodeMatchDialog.Session(host,reverseScope,flag,new TmdbItem(MEDIA,"tv","Fixture TV","","","",""),
                    Map.of(1,9),false,season->{
                        java.util.List<TmdbEpisode> rows=new java.util.ArrayList<>();
                        for(int number=1;number<=9;number++)rows.add(new TmdbEpisode(number,"Row "+number,"","","",0,0,0,season));
                        return rows;
                    },()->!host.isDestroyed(),mapped::countDown,true);
                session.refresh();
            });
            assertTrue(mapped.await(5,TimeUnit.SECONDS));
            assertFalse(a.isManualTmdbEpisode());assertTrue(b.isManualTmdbEpisode());assertTrue(c.isManualTmdbEpisode());
            assertEquals(5,b.getTmdbEpisode().getNumber());assertEquals(6,c.getTmdbEpisode().getNumber());
            History history=new History();history.setTmdbEpisodePosition(1,2);
            assertFalse(history.setTmdbEpisodePosition(b.playbackIdentity()));
            assertEquals(1,history.getTmdbSeasonNumber());assertEquals(2,history.getTmdbEpisodeNumber());
            scenario.onActivity(host->session.discard());
            TmdbEpisodeMatchStore.clear(reverseScope);
        }
    }
    @Test public void backCancelsPendingRowsWithoutApplying() throws Exception {
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        try(ActivityScenario<AppBrandingActivity> scenario=ActivityScenario.launch(AppBrandingActivity.class)) {
            scenario.onActivity(host->setup(host,season->{entered.countDown();release.await(10,TimeUnit.SECONDS);return realRows(season);}));
            longPress();click(label(R.string.tmdb_episode_match_manual));click(activity.getString(R.string.tmdb_episode_match_season,1));
            assertTrue(entered.await(5,TimeUnit.SECONDS));capture("loading-after",label(R.string.tmdb_episode_match_loading));
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            release.countDown();InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertFalse(source.isManualTmdbEpisode());assertTrue(TmdbEpisodeMatchStore.load(scope,MEDIA,"tv").isEmpty());
        } finally {release.countDown();}
    }
}
