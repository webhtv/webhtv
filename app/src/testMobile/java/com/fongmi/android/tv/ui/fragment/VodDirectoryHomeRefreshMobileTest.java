package com.fongmi.android.tv.ui.fragment;

import android.view.View;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager.widget.ViewPager;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.ui.adapter.CategoryPagerAdapter;
import com.fongmi.android.tv.ui.adapter.TypeAdapter;
import com.github.catvod.Init;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.HashMap;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = VodDirectoryHomeRefreshMobileTest.TestApp.class)
public class VodDirectoryHomeRefreshMobileTest {

    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Test public void replacesCategoriesAndResetsSelectionEvenForEmptyLists() {
        TypeAdapter adapter = new TypeAdapter((position, item) -> {});
        Class first = new Class(), second = new Class();
        Result result = Result.empty();
        result.setTypes(List.of(first, second));
        adapter.setItems(result);
        assertTrue(first.isSelected());
        adapter.setSelected(1);
        assertFalse(first.isSelected());
        assertTrue(second.isSelected());
        result.setList(List.of(new Vod()));
        adapter.setItems(result);
        assertEquals(3, adapter.getItemCount());
        assertEquals("home", adapter.get(0).getTypeId());
        assertTrue(adapter.get(0).isSelected());
        assertFalse(second.isSelected());
        adapter.setItems(Result.empty());
        adapter.setSelected(0);
        assertEquals(0, adapter.getItemCount());
    }

    @Test public void filtersReflectOnlyTheCurrentChildAndKeepParentState() {
        var controller = Robolectric.buildActivity(FragmentActivity.class).create();
        Filter shared = App.gson().fromJson("{\"key\":\"year\",\"init\":\"a\",\"value\":[{\"v\":\"a\"},{\"v\":\"b\"}]}", Filter.class);
        Class type = new Class();
        type.setFilters(List.of(shared));
        FolderFragment folder = FolderFragment.newInstance("site", type, 0);
        controller.get().getSupportFragmentManager().beginTransaction().add(folder, "folder").commitNow();
        ReflectionHelpers.setField(folder, "mType", type);
        HashMap<String, String> initial = ReflectionHelpers.callInstanceMethod(folder, "getExtend");
        assertEquals("a", initial.get("year"));
        assertFalse(shared.getValue().get(0).isSelected());
        assertTrue(new TypeFragment().getFilters().isEmpty());
        folder.openFolder("child", initial);
        folder.getChildFragmentManager().executePendingTransactions();
        TypeFragment child = (TypeFragment) folder.getChildFragmentManager().getFragments().get(0);
        HashMap<String, String> state = ReflectionHelpers.callInstanceMethod(child, "getExtend");
        ReflectionHelpers.setField(child, "mExtends", state);
        state.put("year", "b");
        Filter copy = folder.getFilters().get(0);
        assertNotSame(shared, copy);
        assertFalse(copy.getValue().get(0).isSelected());
        assertTrue(copy.getValue().get(1).isSelected());
        assertFalse(shared.getValue().get(1).isSelected());
        assertEquals("a", initial.get("year"));
        state.clear();
        assertFalse(child.getFilters().get(0).getValue().get(1).isSelected());
        assertTrue(copy.getValue().get(1).isSelected());
        controller.destroy();
    }

    @Test public void openFolderPreservesHistoryResumeArguments() {
        var controller = Robolectric.buildActivity(FragmentActivity.class).create();
        Class type = new Class();
        FolderFragment folder = FolderFragment.newInstance("site", type, 0, 7, "resume", 9);
        controller.get().getSupportFragmentManager().beginTransaction().add(folder, "folder").commitNow();
        ReflectionHelpers.setField(folder, "mType", type);
        folder.openFolder("child", new HashMap<>());
        folder.getChildFragmentManager().executePendingTransactions();
        TypeFragment child = (TypeFragment) folder.getChildFragmentManager().getFragments().get(0);
        assertEquals(Integer.valueOf(7), ReflectionHelpers.callInstanceMethod(child, "getHistoryResumeCid"));
        assertEquals("resume", ReflectionHelpers.callInstanceMethod(child, "getHistoryResumeKey"));
        assertEquals(Integer.valueOf(9), ReflectionHelpers.callInstanceMethod(child, "getHistoryResumeTargetCid"));
        controller.destroy();
    }

    @Test public void clearPagesDetachesAdapterAndRemovesOnlyFoldersInThisPager() {
        var controller = Robolectric.buildActivity(FragmentActivity.class).create();
        var manager = controller.get().getSupportFragmentManager();
        ViewPager pager = new ViewPager(controller.get());
        pager.setId(View.generateViewId());
        CategoryPagerAdapter adapter = new CategoryPagerAdapter(manager) {
            @Override public Fragment getItem(int position) { throw new AssertionError(); }
            @Override public int getCount() { return 0; }
        };
        pager.setAdapter(adapter);
        FolderFragment page = new FolderFragment(), other = new FolderFragment();
        Fragment unrelated = new Fragment();
        manager.beginTransaction().add(pager.getId(), page).add(pager.getId(), unrelated)
                .add(View.generateViewId(), other).commitNow();
        adapter.clearPages(pager);
        assertNull(pager.getAdapter());
        assertFalse(page.isAdded());
        assertTrue(other.isAdded());
        assertTrue(unrelated.isAdded());
        controller.destroy();
    }
}
