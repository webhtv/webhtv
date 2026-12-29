package com.fongmi.android.tv.setting;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Style;
import com.github.catvod.utils.Prefers;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 按源的海报形态（「视图设置」）。
 *
 * <p>只覆盖列表卡片的宽高比，不动列表类型：列表型（文件夹）与圆形条目原样保留。
 * 随源是默认值，也是"没有设置"本身——选回随源会把该源的记录直接删掉，
 * 因此被删掉的源不会在本地留下孤儿配置。
 *
 * <p>存储编码：标准档存 {@code "1"/"2"/"3"}，自定义存 {@code "4:<宽高比>"}。
 * 旧版本只写过数字 1~3，Gson 读成字符串后正好落进同一套编码，不需要迁移。
 *
 * <p>分类级设置：源级的选项是该源所有分类的默认值，用户单独设过的分类才另存一条，
 * 键是 {@code 源键 + '\u0001' + 分类标识}。随源是总开关——源级选随源时整源连同
 * 全部分类记录一起删掉，因此不会留下任何持久化数据。
 */
public final class SiteViewSetting {

    public static final int FOLLOW_SOURCE = 0;
    public static final int PORTRAIT = 1;
    public static final int LANDSCAPE = 2;
    public static final int SQUARE = 3;
    public static final int CUSTOM = 4;
    /**
     * 海阔视图：不是一种海报形态，而是「这个源整站交给海阔页面自己渲染」。
     *
     * <p>选中它时列表/分类/筛选/详情全部由 hiker 规则脚本自己画，宿主不再拆解规则，
     * 所以分类级设置没有意义（对话框里整块置灰）；换回随源/竖图/横图/方图/自定义
     * 就回到原生列表，所以它和其余档位是互斥的一组单选。
     */
    public static final int HIKER = 5;

    /** 竖图就是源默认的海报比例；横图与方图沿用 CMS 里约定的比例。 */
    private static final float PORTRAIT_RATIO = Style.rect().getRatio();
    private static final float LANDSCAPE_RATIO = 1.5f;
    private static final float SQUARE_RATIO = 1f;

    /** 自定义比例的上下限，与 {@link Style#getRatio()} 的上限对齐，避免存进去再被截断。 */
    private static final float MIN_RATIO = 0.1f;
    private static final float MAX_RATIO = 4f;

    /** 分类级「跟随源默认」，不是可存储的取值：它等价于删除该分类那条记录。 */
    public static final int INHERIT = -1;

    /** 源键与分类标识的分隔符：源键里不会出现控制字符，天然不冲突。 */
    private static final char CATEGORY_SEPARATOR = '\u0001';

    private static final String KEY = "site_view_choice";
    private static final Type MAP_TYPE = new TypeToken<LinkedHashMap<String, String>>() {
    }.getType();

    private SiteViewSetting() {
    }

    public static int get(@Nullable String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return FOLLOW_SOURCE;
        String value = read().get(siteKey);
        return value == null ? FOLLOW_SOURCE : choiceOf(value);
    }

    /** 该源当前生效的宽高比；没有设置（随源）时返回 {@code 0}，调用方应保留源自身比例。 */
    public static float getRatio(@Nullable String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return 0;
        String value = read().get(siteKey);
        return value == null ? 0 : ratioOf(value);
    }

    /**
     * 某个分类当前生效的宽高比：分类自己设过就用它，否则回落到源默认。
     *
     * @param category 分类标识；为空时等同于 {@link #getRatio(String)}
     */
    public static float getRatio(@Nullable String siteKey, @Nullable String category) {
        // 源级是随源（总开关）时分类一律不生效，脏数据也不认。
        if (!TextUtils.isEmpty(siteKey) && !TextUtils.isEmpty(category)
                && get(siteKey) != FOLLOW_SOURCE) {
            String value = read().get(categoryKey(siteKey, category));
            if (value != null) return ratioOf(value);
        }
        return getRatio(siteKey);
    }

    /** 分类自己的选择；未单独设置（跟随源默认）返回 {@link #INHERIT}。 */
    public static int getCategory(@Nullable String siteKey, @Nullable String category) {
        if (TextUtils.isEmpty(siteKey) || TextUtils.isEmpty(category)) return INHERIT;
        if (get(siteKey) == FOLLOW_SOURCE) return INHERIT;
        String value = read().get(categoryKey(siteKey, category));
        return value == null ? INHERIT : choiceOf(value);
    }

    /** 分类自定义档填过的比例值，没有时返回空串；用于回填输入框。 */
    @NonNull
    public static String getCategoryCustomText(@Nullable String siteKey, @Nullable String category) {
        float ratio = getRatio(siteKey, category);
        if (getCategory(siteKey, category) != CUSTOM || ratio <= 0) return "";
        return formatRatio(ratio);
    }

    /** 自定义档填过的比例值，没有自定义时返回空串；用于回填输入框。 */
    @NonNull
    public static String getCustomText(@Nullable String siteKey) {
        float ratio = getRatio(siteKey);
        if (get(siteKey) != CUSTOM || ratio <= 0) return "";
        return formatRatio(ratio);
    }

    public static void put(@Nullable String siteKey, int choice) {
        if (TextUtils.isEmpty(siteKey)) return;
        if (normalize(choice) == FOLLOW_SOURCE) {
            // 随源是总开关：源级记录与全部分类记录一起删掉，不留任何持久化数据。
            update(siteKey, null);
            removeCategories(siteKey);
            return;
        }
        if (normalize(choice) == HIKER) {
            // 海阔视图下分类级设置不生效（整站由规则自己渲染），顺手清掉旧记录：
            // 否则用户从「竖图 + 某分类横图」切到海阔视图再切回来，会莫名其妙变回横图。
            update(siteKey, Integer.toString(HIKER));
            removeCategories(siteKey);
            return;
        }
        // 自定义档没有比例可存，只能走 {@link #putCustom}；单独选档不该覆盖已存的自定义值。
        if (normalize(choice) == CUSTOM) return;
        update(siteKey, Integer.toString(normalize(choice)));
    }

    /** 这个源是不是「整站交给海阔页面渲染」。 */
    public static boolean isHiker(@Nullable String siteKey) {
        return get(siteKey) == HIKER;
    }

    public static void putCustom(@Nullable String siteKey, float ratio) {
        if (TextUtils.isEmpty(siteKey) || ratio <= 0) return;
        update(siteKey, CUSTOM + ":" + String.format(Locale.US, "%.4f", clamp(ratio)));
    }

    /**
     * 单独给某个分类设一档；{@link #INHERIT}（或随源）表示取消单独设置。
     *
     * <p>源级还是随源时直接忽略：那种状态下整源都不落盘，分类级也不该有记录。
     */
    public static void putCategory(@Nullable String siteKey, @Nullable String category, int choice) {
        if (TextUtils.isEmpty(siteKey) || TextUtils.isEmpty(category)) return;
        if (get(siteKey) == FOLLOW_SOURCE || get(siteKey) == HIKER) return;
        if (choice == INHERIT || normalize(choice) == FOLLOW_SOURCE) {
            update(categoryKey(siteKey, category), null);
            return;
        }
        // 自定义档必须带比例，走 {@link #putCustomCategory}；单独选档不应覆盖已存的自定义值。
        if (normalize(choice) == CUSTOM) return;
        update(categoryKey(siteKey, category), Integer.toString(normalize(choice)));
    }

    public static void putCustomCategory(@Nullable String siteKey, @Nullable String category, float ratio) {
        if (TextUtils.isEmpty(siteKey) || TextUtils.isEmpty(category) || ratio <= 0) return;
        if (get(siteKey) == FOLLOW_SOURCE || get(siteKey) == HIKER) return;
        update(categoryKey(siteKey, category), CUSTOM + ":" + String.format(Locale.US, "%.4f", clamp(ratio)));
    }

    /**
     * 把「x:y」或「x」解析成宽高比；两个数都必须是正小数，只写 x 时 y 取 1。
     * 解析失败（格式不对、零、负数、超出上下限）返回 {@code 0}。
     */
    public static float parseRatio(@Nullable String input) {
        String text = input == null ? "" : input.trim();
        if (TextUtils.isEmpty(text)) return 0;
        String[] parts = text.split(":", -1);
        if (parts.length > 2) return 0;
        float width = parsePositive(parts[0]);
        if (width <= 0) return 0;
        float height = parts.length == 2 ? parsePositive(parts[1]) : 1f;
        if (height <= 0) return 0;
        // 超出上下限按非法处理并提示，不静默改成边界值，免得用户以为填了 5:1 却按 4 显示。
        float ratio = width / height;
        return ratio < MIN_RATIO || ratio > MAX_RATIO ? 0 : ratio;
    }

    /** 按当前源的设置改写海报比例；随源、列表型、圆形一律原样返回。 */
    @NonNull
    public static Style apply(@Nullable String siteKey, @Nullable Style style) {
        return applyRatio(getRatio(siteKey), style);
    }

    /** 按「源 + 分类」的设置改写海报比例：分类没单独设过就沿用源默认。 */
    @NonNull
    public static Style apply(@Nullable String siteKey, @Nullable String category, @Nullable Style style) {
        return applyRatio(getRatio(siteKey, category), style);
    }

    /**
     * 已经拿到比例时的同一份改写逻辑。
     *
     * <p>批量构建列表（一页几十张卡片）时先取一次比例再逐项应用，避免每张卡片都读一趟
     * SharedPreferences 并反序列化一遍 JSON。
     */
    @NonNull
    public static Style applyRatio(float ratio, @Nullable Style style) {
        Style base = style == null ? Style.rect() : style;
        if (ratio <= 0 || base.isList() || base.isOval()) return base;
        return new Style("rect", ratio);
    }

    public static float ratio(int choice) {
        return switch (normalize(choice)) {
            case LANDSCAPE -> LANDSCAPE_RATIO;
            case SQUARE -> SQUARE_RATIO;
            default -> PORTRAIT_RATIO;
        };
    }

    private static String categoryKey(String siteKey, String category) {
        return siteKey + CATEGORY_SEPARATOR + category;
    }

    /** 删掉某个源下所有分类记录（随源总开关用）。 */
    private static void removeCategories(String siteKey) {
        String prefix = siteKey + CATEGORY_SEPARATOR;
        LinkedHashMap<String, String> values = read();
        boolean changed = false;
        for (java.util.Iterator<String> iterator = values.keySet().iterator(); iterator.hasNext(); ) {
            if (iterator.next().startsWith(prefix)) {
                iterator.remove();
                changed = true;
            }
        }
        if (changed) write(values);
    }

    @NonNull
    private static String formatRatio(float ratio) {
        String text = String.format(Locale.US, "%.2f", ratio);
        if (!text.contains(".")) return text;
        return text.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static void update(@Nullable String siteKey, @Nullable String encoded) {
        if (TextUtils.isEmpty(siteKey)) return;
        LinkedHashMap<String, String> values = read();
        if (encoded == null) values.remove(siteKey);
        else values.put(siteKey, encoded);
        write(values);
    }

    private static void write(@NonNull LinkedHashMap<String, String> values) {
        if (values.isEmpty()) Prefers.remove(KEY);
        else Prefers.put(KEY, App.gson().toJson(values));
    }

    private static int normalize(int choice) {
        return choice >= FOLLOW_SOURCE && choice <= HIKER ? choice : FOLLOW_SOURCE;
    }

    private static int choiceOf(String encoded) {
        if (TextUtils.isEmpty(encoded)) return FOLLOW_SOURCE;
        int colon = encoded.indexOf(':');
        String head = colon < 0 ? encoded : encoded.substring(0, colon);
        try {
            return normalize(Integer.parseInt(head.trim()));
        } catch (NumberFormatException e) {
            return FOLLOW_SOURCE;
        }
    }

    private static float ratioOf(String encoded) {
        int choice = choiceOf(encoded);
        if (choice == FOLLOW_SOURCE || choice == HIKER) return 0;
        if (choice != CUSTOM) return ratio(choice);
        int colon = encoded.indexOf(':');
        if (colon < 0) return 0;
        try {
            float value = Float.parseFloat(encoded.substring(colon + 1).trim());
            return value > 0 ? clamp(value) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static float parsePositive(String text) {
        String value = text.trim();
        if (TextUtils.isEmpty(value)) return 0;
        int dots = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '.') {
                if (++dots > 1) return 0;
                continue;
            }
            if (c < '0' || c > '9') return 0;
        }
        try {
            return Float.parseFloat(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static float clamp(float ratio) {
        return Math.max(MIN_RATIO, Math.min(MAX_RATIO, ratio));
    }

    private static LinkedHashMap<String, String> read() {
        String json = Prefers.getString(KEY, "");
        if (TextUtils.isEmpty(json)) return new LinkedHashMap<>();
        try {
            Map<String, String> parsed = App.gson().fromJson(json, MAP_TYPE);
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            if (parsed == null) return values;
            for (Map.Entry<String, String> entry : parsed.entrySet()) {
                if (TextUtils.isEmpty(entry.getKey()) || TextUtils.isEmpty(entry.getValue())) continue;
                String encoded = entry.getValue().trim();
                int choice = choiceOf(encoded);
                // 随源不落盘：读到脏数据里的 0 也当作没有设置。
                if (choice == FOLLOW_SOURCE) continue;
                if (choice == CUSTOM && ratioOf(encoded) <= 0) continue;
                values.put(entry.getKey(), encoded);
            }
            return values;
        } catch (Throwable ignored) {
            return new LinkedHashMap<>();
        }
    }
}
