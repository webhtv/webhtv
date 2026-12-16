package com.fongmi.android.tv.bean;

import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.following.FollowingSettings;
import com.fongmi.android.tv.impl.Diffable;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.ResUtil;
import com.github.catvod.utils.Prefers;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class HomeButton implements Diffable<HomeButton> {

    private static final String KEY_BUTTON = "home_button";
    private static final String KEY_SORTED = "home_button_sorted";
    private static final String KEY_MIGRATED = "home_button_lan_entries";
    /** 目录顺序（首页按钮管理里从上到下）；最后两个是并入统一入口的本地 SMB 与多仓。 */
    private static final String ALL = "0,1,2,3,8,4,5,6,7,9,10,11,12";
    /** 本地 SMB */
    private static final int ID_SMB = 10;
    /** 多仓 */
    private static final int ID_MULTI_REPO = 11;
    /** 书架 */
    private static final int ID_READER = 12;
    private static List<HomeButton> buttons;

    private final int id;
    private final int resId;

    public static List<HomeButton> all() {
        if (buttons != null) return buttons;
        buttons = new ArrayList<>();
        buttons.add(new HomeButton(0, R.string.home_vod));
        buttons.add(new HomeButton(1, R.string.home_live));
        buttons.add(new HomeButton(2, R.string.home_search));
        buttons.add(new HomeButton(3, R.string.home_keep));
        buttons.add(new HomeButton(8, R.string.home_following));
        buttons.add(new HomeButton(4, R.string.home_push));
        buttons.add(new HomeButton(5, R.string.home_cast));
        buttons.add(new HomeButton(6, R.string.home_history_button));
        buttons.add(new HomeButton(7, R.string.home_setting));
        buttons.add(new HomeButton(9, R.string.home_custom_csp));
        buttons.add(new HomeButton(ID_SMB, R.string.home_smb_order));
        buttons.add(new HomeButton(ID_MULTI_REPO, R.string.multi_repo));
        buttons.add(new HomeButton(ID_READER, R.string.home_reader));
        return buttons;
    }

    @Nullable
    private static HomeButton find(int id) {
        for (HomeButton button : all()) if (button.getId() == id) return button;
        return null;
    }

    public static List<HomeButton> getButtons() {
        return migrate(parse(Prefers.getString(KEY_BUTTON, getDefaultButtons())));
    }

    /**
     * 老配置只存过 0..9：把并入统一入口的本地 SMB、多仓补进已保存列表一次。
     *
     * <p>只补一次并落标记，之后用户在按钮管理里把它们去掉就是真的去掉，不会被每次读取再塞回来。
     */
    private static List<HomeButton> migrate(List<HomeButton> items) {
        if (Prefers.getBoolean(KEY_MIGRATED, false)) return items;
        Map<Integer, HomeButton> map = getMap(items);
        for (int id : new int[]{ID_SMB, ID_MULTI_REPO}) {
            if (map.containsKey(id)) continue;
            HomeButton button = find(id);
            if (button != null) items.add(button);
        }
        save(KEY_BUTTON, getMap(items));
        Prefers.put(KEY_MIGRATED, true);
        return items;
    }

    public static List<HomeButton> getVisibleButtons() {
        List<HomeButton> items = new ArrayList<>();
        for (HomeButton button : getButtons()) {
            if (button.getResId() == R.string.home_live && !LiveConfig.hasUrl()) continue;
            if (button.getResId() == R.string.home_following && !FollowingSettings.isEnabled()) continue;
            if (button.getId() == ID_SMB && !Setting.isSmbEntryEnabled()) continue;
            if (button.getId() == ID_READER && !Setting.isReaderEntryEnabled()) continue;
            items.add(button);
        }
        // 开关是后打开的，而保存的按钮列表里还没有书架：补在设置之前，保证开关一开就能看到。
        if (Setting.isReaderEntryEnabled() && !containsId(items, ID_READER)) {
            HomeButton reader = find(ID_READER);
            if (reader != null) {
                int setting = indexOfId(items, 7);
                items.add(setting >= 0 ? setting : items.size(), reader);
            }
        }
        return items;
    }

    private static boolean containsId(List<HomeButton> items, int id) {
        for (HomeButton button : items) if (button.getId() == id) return true;
        return false;
    }

    private static int indexOfId(List<HomeButton> items, int id) {
        for (int i = 0; i < items.size(); i++) if (items.get(i).getId() == id) return i;
        return -1;
    }

    /** 首页菜单（下拉 / 菜单键弹窗）里与首页按钮同源的那组标签，顺序即用户配置顺序。 */
    public static String[] labels() {
        List<HomeButton> buttons = getVisibleButtons();
        String[] out = new String[buttons.size()];
        for (int i = 0; i < out.length; i++) out[i] = ResUtil.getString(buttons.get(i).getResId());
        return out;
    }

    /** 该按钮 id 对应的可点动作项；菜单按位置反查时用。 */
    public static HomeButton at(int index) {
        List<HomeButton> buttons = getVisibleButtons();
        return index >= 0 && index < buttons.size() ? buttons.get(index) : null;
    }

    public static List<HomeButton> sortedAll() {
        List<HomeButton> items = parse(Prefers.getString(KEY_SORTED, ALL));
        if (items.size() == all().size()) return items;
        Map<Integer, HomeButton> map = getMap(items);
        for (HomeButton button : all()) if (!map.containsKey(button.getId())) insertMissing(items, button);
        return items;
    }

    private static void insertMissing(List<HomeButton> items, HomeButton missing) {
        int missingIndex = all().indexOf(missing);
        for (int i = 0; i < items.size(); i++) {
            if (all().indexOf(items.get(i)) > missingIndex) {
                items.add(i, missing);
                return;
            }
        }
        items.add(missing);
    }

    public static Map<Integer, HomeButton> getButtonsMap() {
        return getMap(getButtons());
    }

    public static Map<Integer, HomeButton> getMap(List<HomeButton> list) {
        Map<Integer, HomeButton> map = new LinkedHashMap<>();
        for (HomeButton button : list) map.put(button.getId(), button);
        return map;
    }

    public static void save(Map<Integer, HomeButton> map) {
        save(KEY_BUTTON, map);
    }

    public static void saveSorted(Map<Integer, HomeButton> map) {
        save(KEY_SORTED, map);
    }

    public static void reset() {
        Prefers.remove(KEY_BUTTON);
        Prefers.remove(KEY_SORTED);
    }

    private static void save(String key, Map<Integer, HomeButton> map) {
        List<String> ids = new ArrayList<>();
        for (Integer id : map.keySet()) ids.add(String.valueOf(id));
        Prefers.put(key, TextUtils.join(",", ids));
    }

    private static String getDefaultButtons() {
        List<String> ids = new ArrayList<>();
        if (!Setting.isHomeVodAutoLoad()) ids.add("0");
        ids.add("1");
        ids.add("2");
        ids.add("3");
        ids.add("8");
        ids.add("4");
        if (!Setting.isHomeHistory()) ids.add("6");
        if (Setting.isSmbEntryEnabled()) ids.add(String.valueOf(ID_SMB));
        ids.add(String.valueOf(ID_MULTI_REPO));
        if (Setting.isReaderEntryEnabled()) ids.add(String.valueOf(ID_READER));
        // 设置固定排在功能按钮最后：按钮行默认顺序里它是收尾项，不再夹在中间。
        ids.add("7");
        // 站点注入（id 9）默认不开启：仍保留在 all()/sortedAll() 目录中，由用户在“个性设置 → 首页按钮”内手动启用。
        return TextUtils.join(",", ids);
    }

    private static List<HomeButton> parse(String value) {
        List<HomeButton> items = new ArrayList<>();
        Map<Integer, HomeButton> map = getMap(all());
        if (TextUtils.isEmpty(value)) return items;
        for (String part : value.split(",")) {
            try {
                HomeButton button = map.get(Integer.parseInt(part.trim()));
                if (button != null && !items.contains(button)) items.add(button);
            } catch (NumberFormatException ignored) {
            }
        }
        return items;
    }

    public HomeButton(int id, int resId) {
        this.id = id;
        this.resId = resId;
    }

    public int getId() {
        return id;
    }

    public int getResId() {
        return resId;
    }

    public String getName() {
        return ResUtil.getString(resId);
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof HomeButton)) return false;
        HomeButton it = (HomeButton) obj;
        return getId() == it.getId();
    }

    @Override
    public boolean isSameItem(HomeButton other) {
        return equals(other);
    }

    @Override
    public boolean isSameContent(HomeButton other) {
        return equals(other);
    }
}
