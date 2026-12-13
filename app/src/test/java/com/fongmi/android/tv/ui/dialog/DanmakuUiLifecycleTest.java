package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.*;
import android.os.Bundle;
import android.view.View;
import android.graphics.Typeface;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentFactory;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.danmaku.DanmakuFonts;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.utils.Prefers;
import com.google.android.material.textfield.TextInputEditText;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.concurrent.atomic.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28,application=DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class DanmakuUiLifecycleTest {
    @Test public void bothNewContentSheetsHaveRestorablePublicConstructors() throws Exception {
        for(Class<?> type : new Class[]{DanmakuContentDialog.BottomSheet.class,DanmakuContentDialog.SideSheet.class}) {
            var fragment=new FragmentFactory().instantiate(type.getClassLoader(),type.getName());
            assertNotNull(fragment);
            assertTrue(java.lang.reflect.Modifier.isPublic(type.getDeclaredConstructor().getModifiers()));
        }
    }
    @Test public void searchRebindAndBlankQueryRetireOldCallBeforeChangingOwner() throws Exception {
        var first=player("A"); var next=player("B");
        for(Object dialog : new Object[]{DanmakuSearchDialog.create().player(first),DanmakuSearchInputDialog.create().player(first)}) {
            Call old=new OkHttpClient().newCall(new Request.Builder().url("https://example.com/a").build());
            ReflectionHelpers.setField(dialog,"activeCall",old);
            Map<String,Object> groups=ReflectionHelpers.getField(dialog,"groups"); groups.put("old",List.of());
            dialog.getClass().getMethod("player",PlayerManager.class).invoke(dialog,next);
            assertTrue(old.isCanceled()); assertNull(ReflectionHelpers.getField(dialog,"activeCall")); assertTrue(groups.isEmpty());
        }
        var activity=Robolectric.buildActivity(FragmentActivity.class).create().get(); activity.setTheme(R.style.Theme_App);
        var inputDialog=DanmakuSearchInputDialog.create().player(first); inputDialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(inputDialog,"query").commitNow();
        TextInputEditText text=new TextInputEditText(activity); text.setText(""); ReflectionHelpers.setField(inputDialog,"input",text);
        Call old=new OkHttpClient().newCall(new Request.Builder().url("https://example.com/a").build()); ReflectionHelpers.setField(inputDialog,"activeCall",old); first.trace="B";
        var search=DanmakuSearchInputDialog.class.getDeclaredMethod("search"); search.setAccessible(true); search.invoke(inputDialog);
        assertTrue(old.isCanceled()); assertNull(ReflectionHelpers.getField(inputDialog,"activeCall"));
        var grouped = DanmakuSearchDialog.create().player(first); grouped.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(grouped,"grouped-search").commitNow();
        grouped.onCreateDialog(null);
        var bindEvents=DanmakuSearchDialog.class.getDeclaredMethod("bindEvents");bindEvents.setAccessible(true);bindEvents.invoke(grouped);
        TextInputEditText groupedKeyword=ReflectionHelpers.getField(grouped,"keywordView");
        TextInputEditText groupedEpisode=ReflectionHelpers.getField(grouped,"episodeView");
        assertEquals(groupedEpisode.getId(),groupedKeyword.getNextFocusDownId());
        assertTrue(groupedEpisode.isFocusable());assertTrue(groupedEpisode.getNextFocusDownId()!=0);
        Call groupedOld=new OkHttpClient().newCall(new Request.Builder().url("https://example.com/a").build()); ReflectionHelpers.setField(grouped,"activeCall",groupedOld);
        groupedKeyword.setText(""); first.trace="C";
        var groupedSearch=DanmakuSearchDialog.class.getDeclaredMethod("search");groupedSearch.setAccessible(true);groupedSearch.invoke(grouped);
        assertTrue(groupedOld.isCanceled());assertNull(ReflectionHelpers.getField(grouped,"activeCall"));
    }
    @Test public void restoredFontSettingSheetsRebindOnlyToSavedPlaybackOwner() throws Exception {
        DanmakuManualSelectionTest.ManualPlayer owner = player("saved-owner");
        DanmakuManualSelectionTest.RestorableHost activity=Robolectric.buildActivity(DanmakuManualSelectionTest.RestorableHost.class).create().start().resume().get();
        activity.manager=owner;
        androidx.fragment.app.FragmentFactory factory=new FragmentFactory();
        for(Class<?> type:new Class[]{DanmakuSettingDialog.BottomSheet.class,DanmakuSettingDialog.SideSheet.class}) {
            DialogFragment original=(DialogFragment)type.getDeclaredConstructor(PlayerManager.class,boolean.class,Runnable.class).newInstance(owner,true,(Runnable)()->{});
            Bundle state=original.getArguments();
            DialogFragment restored=(DialogFragment)factory.instantiate(type.getClassLoader(),type.getName());
            restored.setArguments(state); restored.setShowsDialog(false);
            activity.getSupportFragmentManager().beginTransaction().add(restored,type.getSimpleName()).commitNow();
            assertSame(owner,ReflectionHelpers.getField(restored,"player"));
            activity.getSupportFragmentManager().beginTransaction().remove(restored).commitNow();
        }
    }
    @Test public void lateHostBindingRebuildsBothSettingsPanelsAndRejectsChangedMedia() throws Exception {
        var owner=player("late-owner");
        var host=Robolectric.buildActivity(DanmakuManualSelectionTest.RestorableHost.class).create().start().resume().get();
        host.setTheme(R.style.Theme_App);
        for(Class<?> type:new Class[]{DanmakuSettingDialog.BottomSheet.class,DanmakuSettingDialog.SideSheet.class}) {
            owner.trace="late-owner";host.manager=null;
            DialogFragment original=(DialogFragment)type.getDeclaredConstructor(PlayerManager.class,boolean.class,Runnable.class).newInstance(owner,false,null);
            DialogFragment restored=(DialogFragment)new FragmentFactory().instantiate(type.getClassLoader(),type.getName());
            restored.setArguments(original.getArguments());restored.setShowsDialog(false);
            host.getSupportFragmentManager().beginTransaction().add(restored,type.getName()).commitNow();
            assertNull(ReflectionHelpers.getField(restored,"player"));
            Object oldPanel=ReflectionHelpers.getField(restored,"panel");
            host.manager=owner;restored.onResume();
            assertSame(owner,ReflectionHelpers.getField(restored,"player"));
            assertNotSame(oldPanel,ReflectionHelpers.getField(restored,"panel"));
            assertEquals(1,owner.offsetListeners.size());
            owner.trace="different-media";restored.onResume();
            assertNull(ReflectionHelpers.getField(restored,"player"));assertTrue(owner.offsetListeners.isEmpty());
            host.getSupportFragmentManager().beginTransaction().remove(restored).commitNow();
        }
    }

    @Test @Config(sdk=28,application=DanmakuSettingTest.TestApp.class,qualifiers="w800dp")
    public void groupedSearchKeepsKeywordEpisodeAndActionInOneWideRow() throws Exception {
        var activity=Robolectric.buildActivity(FragmentActivity.class).create().get();activity.setTheme(R.style.Theme_App);
        var dialog=DanmakuSearchDialog.create().player(player("wide-search"));dialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(dialog,"wide-search").commitNow();
        dialog.onCreateDialog(null);
        var bind=DanmakuSearchDialog.class.getDeclaredMethod("bindEvents");bind.setAccessible(true);bind.invoke(dialog);
        android.widget.LinearLayout row=ReflectionHelpers.getField(dialog,"searchRow");
        TextInputEditText keyword=ReflectionHelpers.getField(dialog,"keywordView");
        TextInputEditText episode=ReflectionHelpers.getField(dialog,"episodeView");
        View action=ReflectionHelpers.getField(dialog,"searchView");
        assertSame(row,keyword.getParent());
        assertSame(row,episode.getParent());
        assertSame(row,action.getParent());
        assertNotEquals(keyword.getId(),episode.getId());
        assertEquals(1f,((android.widget.LinearLayout.LayoutParams)keyword.getLayoutParams()).weight,0.01f);
    }

    @Test @Config(sdk=28,application=DanmakuSettingTest.TestApp.class,qualifiers="w390dp")
    public void groupedSearchSeparatesEpisodeFieldBelowKeywordActionRowOnCompactWidth() throws Exception {
        var activity=Robolectric.buildActivity(FragmentActivity.class).create().get();activity.setTheme(R.style.Theme_App);
        var dialog=DanmakuSearchDialog.create().player(player("compact-search"));dialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(dialog,"compact-search").commitNow();
        dialog.onCreateDialog(null);
        android.widget.LinearLayout row=ReflectionHelpers.getField(dialog,"searchRow");
        TextInputEditText episode=ReflectionHelpers.getField(dialog,"episodeView");
        if (Util.isLeanback()) {
            assertSame(row,episode.getParent());
        } else {
            assertNotSame(row,episode.getParent());
            assertEquals(Math.round(12*activity.getResources().getDisplayMetrics().density),((android.widget.LinearLayout.LayoutParams)episode.getLayoutParams()).topMargin);
        }
    }
    @Test @Config(sdk=28,application=DanmakuSettingTest.TestApp.class,qualifiers="zh-rCN-w800dp-h300dp-night-420dpi") @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void groupedSearchCapturesGroupedDarkForm() throws Exception {
        var activity=Robolectric.buildActivity(FragmentActivity.class).create().get();activity.setTheme(R.style.Theme_App);
        var dialog=DanmakuSearchDialog.create().player(player("search-capture"));dialog.setShowsDialog(false);
        activity.getSupportFragmentManager().beginTransaction().add(dialog,"search-capture").commitNow();
        android.app.Dialog window=dialog.onCreateDialog(null);
        ((TextInputEditText)ReflectionHelpers.getField(dialog,"keywordView")).setText("藏海传");
        ((TextInputEditText)ReflectionHelpers.getField(dialog,"episodeView")).setText("21");
        View content=window.getWindow().getDecorView().findViewById(android.R.id.content);
        View root=((android.view.ViewGroup)content).getChildAt(0);
        float density=root.getResources().getDisplayMetrics().density;
        int width=Math.round(800*density),height=Math.round(300*density);
        root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
        root.layout(0,0,width,height);
        android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(width,height,android.graphics.Bitmap.Config.ARGB_8888);
        try {
            root.draw(new android.graphics.Canvas(bitmap));
            java.io.File dir=new java.io.File("build/reports/danmaku-ui");assertTrue(dir.isDirectory()||dir.mkdirs());
            java.io.File file=new java.io.File(dir,"danmaku-search-"+(Util.isLeanback()?"leanback":"mobile")+"-zh-night.png");
            try(java.io.FileOutputStream stream=new java.io.FileOutputStream(file)){assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,stream));}
            assertTrue(file.length()>0);
        } finally { bitmap.recycle(); }
    }
    @Test public void standaloneInputCanSearchWithoutAnAttachedPlayer() {
        var host = Robolectric.buildActivity(FragmentActivity.class).create().get();
        host.setTheme(R.style.Theme_App);
        var dialog = DanmakuSearchInputDialog.create();
        dialog.setShowsDialog(false);
        host.getSupportFragmentManager().beginTransaction().add(dialog, "standalone-search").commitNow();
        dialog.onCreateDialog(null);
        TextInputEditText input = ReflectionHelpers.getField(dialog, "input");
        input.setText("  ");
        ReflectionHelpers.callInstanceMethod(dialog, "search");
        assertNotNull(input.getError());
        assertNull(ReflectionHelpers.getField(dialog, "activeCall"));
        ReflectionHelpers.callInstanceMethod(dialog, "onSuccess",
                ReflectionHelpers.ClassParameter.from(List.class, Collections.emptyList()));
        android.widget.TextView status = ReflectionHelpers.getField(dialog, "statusText");
        assertEquals(host.getString(R.string.danmaku_search_empty), status.getText().toString());
    }

    @Test public void displayedInputSearchKeepsDpadDownRoutedToEpisodeField() throws Exception {
        var host=Robolectric.buildActivity(FragmentActivity.class).create().get();host.setTheme(R.style.Theme_App);
        var dialog=DanmakuSearchInputDialog.create().player(player("query"));dialog.setShowsDialog(false);
        host.getSupportFragmentManager().beginTransaction().add(dialog,"input-navigation").commitNow();
        dialog.onCreateDialog(null);
        var episode=new EpisodeFocusProbe(host);episode.setId(android.view.View.generateViewId());
        ReflectionHelpers.setField(dialog,"episodeView",episode);
        var events=DanmakuSearchInputDialog.class.getDeclaredMethod("bindEvents");events.setAccessible(true);events.invoke(dialog);
        android.view.View input=ReflectionHelpers.getField(dialog,"input");
        Object info=ReflectionHelpers.callInstanceMethod(input,"getListenerInfo");
        android.view.View.OnKeyListener listener=ReflectionHelpers.getField(info,"mOnKeyListener");
        assertTrue(listener.onKey(input,android.view.KeyEvent.KEYCODE_DPAD_DOWN,new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_DPAD_DOWN)));
        assertEquals(1,episode.focusRequests);
    }

    private static final class EpisodeFocusProbe extends TextInputEditText {
        int focusRequests;EpisodeFocusProbe(android.content.Context context){super(context);}
        @Override public boolean requestFocus(int direction,android.graphics.Rect previouslyFocusedRect){focusRequests++;return true;}
    }

    @Test public void fontDeliveryReadsCurrentFaceAndRemovedListenerNeverReceivesQueuedEvent() throws Exception {
        Prefers.put("danmaku_font","");
        List<Typeface> values=new ArrayList<>(); java.util.function.BiConsumer<String,Typeface> callback=(key,face)->values.add(face);
        DanmakuSetting.addFontTypefaceListener(callback);
        ReflectionHelpers.setStaticField(DanmakuSetting.class,"resolvedTypeface",Typeface.MONOSPACE);
        ShadowLooper.idleMainLooper(); assertFalse(values.isEmpty()); assertSame(Typeface.MONOSPACE,values.get(values.size()-1));
        DanmakuSetting.removeFontTypefaceListener(callback);
        int count=values.size(); ShadowLooper.idleMainLooper(); assertEquals(count,values.size());
        ReflectionHelpers.setStaticField(DanmakuSetting.class,"resolvedTypeface",Typeface.DEFAULT);
    }
    @Test public void fontCancellationClosesAttachedProviderStreamAndRejectsCanceledRead() throws Exception {
        AtomicBoolean closed=new AtomicBoolean();
        ByteArrayInputStream stream=new ByteArrayInputStream(new byte[]{1}) { @Override public void close(){closed.set(true);} };
        DanmakuFonts.ImportCancellation cancellation=new DanmakuFonts.ImportCancellation();
        var attach=cancellation.getClass().getDeclaredMethod("attach",java.io.InputStream.class); attach.setAccessible(true); attach.invoke(cancellation,stream);
        cancellation.cancel(); cancellation.cancel(); assertTrue(closed.get());
        var check=cancellation.getClass().getDeclaredMethod("check"); check.setAccessible(true);
        try {check.invoke(cancellation);fail("canceled import");} catch(java.lang.reflect.InvocationTargetException e){assertTrue(e.getCause() instanceof java.io.InterruptedIOException);}
    }
    static DanmakuManualSelectionTest.ManualPlayer player(String trace) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        var field = unsafe.getDeclaredField("theUnsafe"); field.setAccessible(true);
        DanmakuManualSelectionTest.ManualPlayer player = (DanmakuManualSelectionTest.ManualPlayer) unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), DanmakuManualSelectionTest.ManualPlayer.class);
        player.trace = trace; player.events = new ArrayList<>(); return player;
    }
}
