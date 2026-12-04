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
    private Scope scope=new Scope(970701,"tmdb-ep01-fixture","fixture","Original source title","fixture#0");
    private final AtomicInteger play=new AtomicInteger();
    private static final int MEDIA=97001;

    private void setup(Activity host,TmdbEpisodeMatchDialog.Loader loader) { setup(host,loader,3,1); }
    private void setup(Activity host,TmdbEpisodeMatchDialog.Loader loader,int count,int current) {
        activity=host; TmdbEpisodeMatchStore.clear(scope);
        source=Episode.create("Finale (source has no number)","fixture://do-not-play");
        Flag flag=new Flag("fixture"); flag.getEpisodes().add(source);
        following=Episode.create("Following source","fixture://following");flag.getEpisodes().add(following);fixtureFlag=flag;
        TmdbEpisode automatic=new TmdbEpisode(current,"Automatic title","","","",0,0,0,1);
        source.setTmdbEpisode(automatic);
        card=new TextView(host); card.setText("Long press: "+source.getName());
        card.setTextSize(22); card.setPadding(32,64,32,64); card.setFocusable(true);
        host.setContentView(card);
        session=new TmdbEpisodeMatchDialog.Session(host,scope,flag,
            new TmdbItem(MEDIA,"tv","Fixture TV","","","",""),Map.of(1,count),false,loader,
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
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
        long focusUntil=SystemClock.uptimeMillis()+5000;
        boolean[] focused={false};
        while(SystemClock.uptimeMillis()<focusUntil) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->focused[0]=activity.hasWindowFocus() && card.isShown());
            if(focused[0])break;
            SystemClock.sleep(40);
        }
        assertTrue("fixture window must own input before long press",focused[0]);
        try { frames(card); } catch(Exception error) { throw new AssertionError(error); }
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
    private AccessibilityNodeInfo editable(AccessibilityNodeInfo node) {
        if(node==null)return null;
        if(node.isEditable())return node;
        for(int i=0;i<node.getChildCount();i++) { AccessibilityNodeInfo found=editable(node.getChild(i));if(found!=null)return found; }
        return null;
    }
    private void query(String text) {
        AccessibilityNodeInfo input=editable(InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow());
        assertNotNull("search input always reachable",input);
        android.os.Bundle args=new android.os.Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text);
        assertTrue(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private android.view.View pickerView(Class<?> type,android.view.View view) {
        if(type.isInstance(view))return view;
        if(view instanceof android.view.ViewGroup group)for(int i=0;i<group.getChildCount();i++) {
            android.view.View found=pickerView(type,group.getChildAt(i));if(found!=null)return found;
        }
        return null;
    }
    private androidx.appcompat.app.AlertDialog pickerDialog() throws Exception {
        java.lang.reflect.Field field=TmdbEpisodeMatchDialog.Session.class.getDeclaredField("picker");field.setAccessible(true);
        return (androidx.appcompat.app.AlertDialog)field.get(session);
    }
    private void frames(android.view.View view) throws Exception {
        CountDownLatch drawn=new CountDownLatch(1);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->view.postOnAnimation(()->view.postOnAnimation(drawn::countDown)));
        assertTrue("picker layout did not commit",drawn.await(5,TimeUnit.SECONDS));
    }
    private void chooseFirstWithDpad() throws Exception {
        androidx.appcompat.app.AlertDialog dialog=pickerDialog();
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            android.widget.EditText input=(android.widget.EditText)pickerView(android.widget.EditText.class,dialog.getWindow().getDecorView());
            assertTrue(input.requestFocus());
        });
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        frames(dialog.getWindow().getDecorView());
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            assertEquals(label(R.string.tmdb_episode_picker_current),((TextView)dialog.getCurrentFocus()).getText().toString());
        });
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        frames(dialog.getWindow().getDecorView());
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            android.widget.ListView list=(android.widget.ListView)pickerView(android.widget.ListView.class,dialog.getWindow().getDecorView());
            assertEquals(1,list.getAdapter().getCount());assertTrue("remote list must own focus",list.hasFocus());
            assertFalse("remote input must exit touch mode",list.isInTouchMode());
            assertEquals("filtered row selection must commit",0,list.getSelectedItemPosition());
            assertEquals(812,((TmdbEpisode)list.getSelectedItem()).getNumber());
        });
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
    }
    private void rangeAndKeyboardEvidence() throws Exception {
        androidx.appcompat.app.AlertDialog dialog=pickerDialog();
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            android.widget.EditText input=(android.widget.EditText)pickerView(android.widget.EditText.class,dialog.getWindow().getDecorView());
            assertTrue(input.requestFocus());
        });
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        frames(dialog.getWindow().getDecorView());
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            android.view.View focus=dialog.getCurrentFocus();
            android.widget.Spinner spinner=(android.widget.Spinner)pickerView(android.widget.Spinner.class,dialog.getWindow().getDecorView());
            android.widget.EditText input=(android.widget.EditText)pickerView(android.widget.EditText.class,dialog.getWindow().getDecorView());
            assertTrue("empty query down goes to range: focus="+focus+" rangeShown="+spinner.isShown()+" rangeEnabled="+spinner.isEnabled()+" inputNext="+input.getNextFocusDownId()+" rangeId="+spinner.getId(),focus instanceof android.widget.Spinner);
        });
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
        waitFor("501–600");click("501–600");waitFor("Long episode 501");
        capture("long-season-range-after","Long episode 501");
        click(label(R.string.tmdb_episode_picker_current));waitFor("Long episode 412");
        if(com.fongmi.android.tv.utils.Util.isLeanback())return;
        android.view.View decor=dialog.getWindow().getDecorView();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            androidx.core.view.WindowInsetsCompat insets=androidx.core.view.ViewCompat.getRootWindowInsets(decor);
            assertNotNull(insets);assertFalse("keyboard must not auto-open",insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()));
        });
        AccessibilityNodeInfo editor=editable(InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow());
        assertNotNull(editor);
        android.graphics.Rect inputBounds=new android.graphics.Rect();editor.getBoundsInScreen(inputBounds);
        long down=SystemClock.uptimeMillis();
        MotionEvent first=MotionEvent.obtain(down,down,MotionEvent.ACTION_DOWN,inputBounds.centerX(),inputBounds.centerY(),0);
        first.setSource(InputDevice.SOURCE_TOUCHSCREEN);InstrumentationRegistry.getInstrumentation().sendPointerSync(first);first.recycle();
        MotionEvent last=MotionEvent.obtain(down,SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,inputBounds.centerX(),inputBounds.centerY(),0);
        last.setSource(InputDevice.SOURCE_TOUCHSCREEN);InstrumentationRegistry.getInstrumentation().sendPointerSync(last);last.recycle();
        frames(decor);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            android.widget.EditText input=(android.widget.EditText)pickerView(android.widget.EditText.class,decor);
            assertTrue(input.hasFocus());
            assertTrue("tap search field",input.performClick());
            ((android.view.inputmethod.InputMethodManager)activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE))
                .showSoftInput(input,android.view.inputmethod.InputMethodManager.SHOW_FORCED);
        });
        if(!waitForIme(decor,true)) {
            assertPickerViewport(decor,"IME unavailable in emulator");
            capture("long-season-ime-unavailable","Long episode 412");
            return;
        }
        query("812");waitFor("High target MiXeD Finale");
        frames(decor);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            android.widget.ListView list=(android.widget.ListView)pickerView(android.widget.ListView.class,decor);
            assertTrue("IME must leave at least one selectable row",list.getHeight()>=com.fongmi.android.tv.utils.ResUtil.dp2px(48));
            assertNotNull(list.getChildAt(0));assertTrue(list.getChildAt(0).isShown());
            android.graphics.Rect frame=new android.graphics.Rect();decor.getWindowVisibleDisplayFrame(frame);
            android.graphics.Rect cancel=new android.graphics.Rect();assertTrue(dialog.getButton(-2).getGlobalVisibleRect(cancel));assertTrue(frame.contains(cancel));
        });
        capture("long-season-keyboard-after","High target MiXeD Finale");
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            android.widget.EditText input=(android.widget.EditText)pickerView(android.widget.EditText.class,decor);
            input.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        });
        waitForIme(decor,false);waitFor(label(R.string.dialog_cancel));
        click(label(R.string.tmdb_episode_picker_current));waitFor("Long episode 412");
    }
    private void assertPickerViewport(android.view.View decor,String reason) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            android.widget.ListView list=(android.widget.ListView)pickerView(android.widget.ListView.class,decor);
            assertTrue(reason+": selectable row",list.getHeight()>=com.fongmi.android.tv.utils.ResUtil.dp2px(48));
            assertNotNull(list.getChildAt(0));assertTrue(list.getChildAt(0).isShown());
            android.graphics.Rect frame=new android.graphics.Rect();decor.getWindowVisibleDisplayFrame(frame);
            android.graphics.Rect cancel=new android.graphics.Rect();assertTrue(pickerDialogButtonVisible(cancel));assertTrue(frame.contains(cancel));
        });
    }
    private boolean pickerDialogButtonVisible(android.graphics.Rect bounds) {
        return pickerDialogUnchecked().getButton(-2).getGlobalVisibleRect(bounds);
    }
    private androidx.appcompat.app.AlertDialog pickerDialogUnchecked() {
        try { return pickerDialog(); } catch(Exception error) {throw new AssertionError(error);}
    }
    private boolean waitForIme(android.view.View decor,boolean shown) {
        long until=SystemClock.uptimeMillis()+5000;
        while(SystemClock.uptimeMillis()<until) {
            boolean[] visible={false};InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
                androidx.core.view.WindowInsetsCompat insets=androidx.core.view.ViewCompat.getRootWindowInsets(decor);visible[0]=insets!=null && insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime());
            });
            if(visible[0]==shown)return true;
            SystemClock.sleep(40);
        }
        return false;
    }
    private void openFixtureMenu() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->assertTrue(card.performLongClick()));
        waitFor(label(R.string.tmdb_episode_match_manual));
    }
    @Test public void thousandRowsSearchClearCurrentCancelAndSave() throws Exception {
        scope=new Scope(970703,"tmdb-ep02-long-fixture","fixture","Long season original title","long#0");
        AtomicInteger requests=new AtomicInteger();
        try(ActivityScenario<AppBrandingActivity> scenario=ActivityScenario.launch(AppBrandingActivity.class)) {
            scenario.onActivity(host->setup(host,season->{
                requests.incrementAndGet();java.util.List<TmdbEpisode> rows=new java.util.ArrayList<>();
                for(int n=1;n<=1000;n++)rows.add(new TmdbEpisode(n,n==812?"High target MiXeD Finale":"Long episode "+n,"","","",0,0,0,season));
                return rows;
            },1000,412));
            openFixtureMenu();click(label(R.string.tmdb_episode_match_manual));
            waitFor(label(R.string.tmdb_episode_picker_title));
            waitFor("Long episode 412");capture("long-season-picker-after","Long episode 412");
            rangeAndKeyboardEvidence();
            query(" 00812 ");waitFor(activity.getString(R.string.tmdb_episode_picker_results,1,1000));
            waitFor("High target MiXeD Finale");capture("long-season-filter-after","High target MiXeD Finale");
            click(label(R.string.tmdb_episode_picker_clear));waitFor("Long episode 412");
            query("mixed");waitFor("High target MiXeD Finale");
            query("not present");waitFor(label(R.string.tmdb_episode_picker_no_results));
            click(label(R.string.tmdb_episode_picker_current));waitFor("Long episode 412");
            query("812");click("High target MiXeD Finale");waitFor(label(R.string.tmdb_episode_match_spread));
            click(label(R.string.dialog_cancel));
            assertFalse(source.isManualTmdbEpisode());assertEquals(412,source.getTmdbEpisode().getNumber());
            assertTrue(TmdbEpisodeMatchStore.load(scope,MEDIA,"tv").isEmpty());
            openFixtureMenu();click(label(R.string.tmdb_episode_match_manual));query("812");waitFor("High target MiXeD Finale");
            chooseFirstWithDpad();waitFor(label(R.string.tmdb_episode_match_spread));click(label(R.string.tmdb_episode_match_apply));
            assertTrue(source.isManualTmdbEpisode());assertEquals(812,source.getTmdbEpisode().getNumber());
            assertTrue(following.isManualTmdbEpisode());assertEquals(813,following.getTmdbEpisode().getNumber());
            assertEquals(812,TmdbEpisodeMatchStore.load(scope,MEDIA,"tv").get(0).episodeNumber());
            assertEquals(0,play.get());assertEquals("fixture://do-not-play",source.getUrl());
            openFixtureMenu();click(label(R.string.tmdb_episode_match_manual));waitFor("High target MiXeD Finale");
            capture("long-season-current-after","High target MiXeD Finale");
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            assertEquals(812,source.getTmdbEpisode().getNumber());assertEquals(1,requests.get());
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{session.discard();TmdbEpisodeMatchStore.clear(scope);});
        }
    }
    @Test public void missingCurrentHidesActionWithoutLosingRealRows() throws Exception {
        scope=new Scope(970704,"tmdb-ep02-missing-current","fixture","Missing current","missing#0");
        try(ActivityScenario<AppBrandingActivity> scenario=ActivityScenario.launch(AppBrandingActivity.class)) {
            scenario.onActivity(host->setup(host,season->List.of(new TmdbEpisode(1,"One actual","","","",0,0,0,season),
                new TmdbEpisode(120,"Actual one twenty","","","",0,0,0,season)),2,12));
            openFixtureMenu();click(label(R.string.tmdb_episode_match_manual));waitFor("One actual");
            assertNull(find(label(R.string.tmdb_episode_picker_current)));
            query("12");waitFor(label(R.string.tmdb_episode_picker_no_results));
            click(label(R.string.tmdb_episode_picker_clear));waitFor("Actual one twenty");
            capture("missing-current-after","Actual one twenty");
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            assertFalse(source.isManualTmdbEpisode());assertTrue(TmdbEpisodeMatchStore.load(scope,MEDIA,"tv").isEmpty());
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
            longPress();click(label(R.string.tmdb_episode_match_manual));
            assertTrue(entered.await(5,TimeUnit.SECONDS));capture("loading-after",label(R.string.tmdb_episode_match_loading));
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            release.countDown();InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertFalse(source.isManualTmdbEpisode());assertTrue(TmdbEpisodeMatchStore.load(scope,MEDIA,"tv").isEmpty());
        } finally {release.countDown();}
    }
}
