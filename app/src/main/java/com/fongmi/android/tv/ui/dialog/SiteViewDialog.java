package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.text.InputType;
import android.text.TextUtils;
import android.text.method.DigitsKeyListener;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.core.widget.TextViewCompat;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.plugin.hiker.HikerSpider;
import com.fongmi.android.tv.setting.SiteViewSetting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.web.WebExtractSpider;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 「视图设置」：先选当前源的默认海报形态，再按分类单独覆盖，手机与电视共用同一份界面。
 *
 * <p>构建方式与 {@link WebHomeThemeDialog} 等首页级选择弹窗保持一致：走
 * {@link WebHtvAlertDialogBuilder} + {@code Theme_WebHTV_Dialog}，使用共享的
 * {@code dialog_negative} 取消按钮，并在 {@code show()} 之后调用 {@link LightDialog#apply}
 * 让面板跟随主题底色。
 *
 * <p>标题下面那行说明不能用 {@code setMessage}：{@code AlertController} 只要看到 message
 * 就把 {@code ListView} 丢掉（只有 message 为空时才把列表换进来），结果是一条提示把选项
 * 全吞了。这里改用自定义标题，列表与选项不受影响；那一行不参与焦点，电视端方向键仍然
 * 直接落到选项和取消键上。
 *
 * <p>上半部分选源默认，下半部分按分类单独覆盖：源默认是随源时所有分类都随源、不写任何
 * 记录，所以这时分类列表整体置灰不可点；源默认选了形态之后，没单独设过的分类直接用它，
 * 列表里标「跟随默认」。分类标识用分类请求用的 type_id（多数源就是分类名），改了显示名
 * 也不会丢设置。
 *
 * <p>两级的自定义比例共用同一套格式校验（{@link SiteViewSetting#parseRatio}），不合法
 * 就地提示、不关窗，输入保留在框里继续改。
 */
public final class SiteViewDialog {

    /** 分类列表最多占几行，超出的在列表内部滚动，避免弹窗比屏幕还高。 */
    private static final int MAX_CATEGORY_ROWS = 4;

    private SiteViewDialog() {
    }

    /**
     * @param categories 该源的类型表（首页结果里的 types）；为空时退回源配置里勾选的分类名
     */
    public static void show(Activity activity, String siteKey, @Nullable List<Class> categories, Runnable onChanged) {
        final AlertDialog[] holder = new AlertDialog[1];
        // 改完一项就重建弹窗：源默认从随源切到某个形态时，下面的分类列表要从「置灰」变可点。
        Runnable refresh = () -> {
            if (holder[0] != null) holder[0].dismiss();
            show(activity, siteKey, categories, onChanged);
        };
        // 用户点了「海阔视图」这一档：档位已经写进配置、onChanged 也已经把首页重载了，
        // 面板由首页挂在列表区域里，这里只需收掉弹窗。以前这里会 startActivity 一个整页的
        // 海阔视图，等于「内嵌一份 + 又开一份整页」，返回还得按两次。
        Runnable openHiker = () -> {
            if (holder[0] != null) holder[0].dismiss();
        };
        // 切回「随配置」也是「关掉就走」，不是又开一层：以前这里走 refresh（关掉后立刻重开），
        // 选了随配置弹窗还停在原处，看着像没生效。档位已写进配置、onChanged 也已经把首页重载了。
        Runnable close = () -> {
            if (holder[0] != null) holder[0].dismiss();
        };
        holder[0] = new WebHtvAlertDialogBuilder(activity, R.style.Theme_WebHTV_Dialog)
                .setCustomTitle(buildTitle(activity))
                .setView(wrapScrollable(activity, buildBody(activity, siteKey, categories, onChanged, refresh, openHiker, close)))
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
        LightDialog.apply(holder[0]);
    }

    /**
     * 标题 + 副行提示：以标准标题模板为骨架，字号、字色、左右内缩都与其它弹窗一致。
     */
    private static View buildTitle(Activity activity) {
        ViewGroup top = (ViewGroup) activity.getLayoutInflater()
                .inflate(androidx.appcompat.R.layout.abc_alert_dialog_title_material, null);
        ViewGroup template = top.findViewById(androidx.appcompat.R.id.title_template);
        TextView title = top.findViewById(androidx.appcompat.R.id.alertTitle);
        if (template != null && title != null) {
            title.setText(R.string.site_view);
            // 模板自带的标题下分隔（原来留给列表与标题之间的间距）不要带进窗口：
            // 同一套 id 出现两次会让 AlertController 找错那个 Space。
            View divider = top.findViewById(androidx.appcompat.R.id.titleDividerNoCustom);
            if (divider != null) top.removeView(divider);
            // 提示行接在标题模板之后（模板是 top 的直接子视图，标题本身还在模板里面）。
            addHint(activity, top, template, template.getPaddingLeft(), template.getPaddingRight());
            return top;
        }
        return buildFallbackTitle(activity);
    }

    /** 标题模板取不到时的兜底：只保证有标题和提示，不让弹窗缺标题或崩掉。 */
    private static View buildFallbackTitle(Activity activity) {
        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        TextView title = new TextView(activity);
        TextViewCompat.setTextAppearance(title, R.style.TextAppearance_WebHTV_DialogTitle);
        title.setText(R.string.site_view);
        top.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addHint(activity, top, title, padding, padding);
        return top;
    }

    private static void addHint(Activity activity, ViewGroup top, View anchor,
                                int paddingLeft, int paddingRight) {
        TextView hint = new TextView(activity);
        TextViewCompat.setTextAppearance(hint, R.style.TextAppearance_WebHTV_DialogBody);
        hint.setText(R.string.site_view_hint);
        // 左对齐标题：沿用标题模板解析后的左右内缩，不另猜一套间距。
        hint.setPadding(paddingLeft, 0, paddingRight, 0);
        // 只作说明，不参与焦点：电视端方向键直接落到选项与取消键。
        hint.setFocusable(false);
        hint.setClickable(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(4 * activity.getResources().getDisplayMetrics().density);
        int index = top.indexOfChild(anchor);
        top.addView(hint, index < 0 ? top.getChildCount() : index + 1, lp);
    }

    /**
     * 整块内容放进 ScrollView：手机上「源默认 5 行 + 分类 4 行」叠起来可能超出窗口高度，
     * 不套滚动就会被裁掉。ScrollView 自己不参与焦点，电视端方向键仍然落进两个列表里。
     */
    private static View wrapScrollable(Activity activity, View content) {
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.setFocusable(false);
        scroll.setFillViewport(false);
        scroll.addView(content, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private static View buildBody(Activity activity, String siteKey, @Nullable List<Class> categories,
                                  Runnable onChanged, Runnable refresh, Runnable openHiker, Runnable close) {
        Context themed = new ContextThemeWrapper(activity, R.style.Theme_WebHTV_Dialog);
        int choice = SiteViewSetting.get(siteKey);
        boolean hiker = choice == SiteViewSetting.HIKER;
        boolean locked = choice == SiteViewSetting.FOLLOW_SOURCE || hiker;

        LinearLayout body = new LinearLayout(themed);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(section(activity, themed, R.string.site_view_default));
        body.addView(defaultList(activity, themed, siteKey, onChanged, refresh, openHiker, close));

        List<Class> classes = classesOf(siteKey, categories);
        body.addView(section(activity, themed, R.string.site_view_by_category));
        if (classes.isEmpty()) {
            body.addView(note(activity, themed, R.string.site_view_no_category));
            return body;
        }
        if (hiker) body.addView(note(activity, themed, R.string.site_view_hiker_category_locked));
        else if (locked) body.addView(note(activity, themed, R.string.site_view_category_locked));
        body.addView(categoryList(activity, themed, siteKey, classes, locked, onChanged, refresh));
        return body;
    }

    private static TextView section(Activity activity, Context themed, int textRes) {
        TextView view = new TextView(themed);
        TextViewCompat.setTextAppearance(view, R.style.TextAppearance_WebHTV_DialogBody);
        view.setText(textRes);
        int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        view.setPadding(padding,
                Math.round(12 * activity.getResources().getDisplayMetrics().density), padding, 0);
        view.setFocusable(false);
        view.setClickable(false);
        return view;
    }

    private static TextView note(Activity activity, Context themed, int textRes) {
        TextView view = new TextView(themed);
        TextViewCompat.setTextAppearance(view, R.style.TextAppearance_WebHTV_DialogBody);
        view.setText(textRes);
        int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        view.setPadding(padding, 0, padding,
                Math.round(8 * activity.getResources().getDisplayMetrics().density));
        view.setFocusable(false);
        view.setClickable(false);
        return view;
    }

    private static ListView defaultList(Activity activity, Context themed, String siteKey,
                                        Runnable onChanged, Runnable refresh, Runnable openHiker, Runnable close) {
        String[] labels = defaultLabels(activity, siteKey);
        ListView list = newList(themed, labels);
        list.setItemChecked(SiteViewSetting.get(siteKey), true);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position == SiteViewSetting.CUSTOM) {
                showRatioInput(activity, R.string.site_view_custom,
                        SiteViewSetting.getCustomText(siteKey), ratio -> {
                            SiteViewSetting.putCustom(siteKey, ratio);
                            if (onChanged != null) onChanged.run();
                            refresh.run();
                        });
                return;
            }
            SiteViewSetting.put(siteKey, position);
            if (onChanged != null) onChanged.run();
            if (position == SiteViewSetting.HIKER) {
                // 选了「海阔视图」就直接进去：这一档不是一种排版偏好，而是「用海阔视图打开这个源」。
                openHiker.run();
                return;
            }
            if (position == SiteViewSetting.FOLLOW_SOURCE) {
                // 切回「随配置」= 收起弹窗收工：档位已写进配置、首页已经按源重载，
                // 留在弹窗里继续改只会和刚重载的首页错位（以前这里 refresh 关掉又立刻重开）。
                close.run();
                return;
            }
            refresh.run();
        });
        sizeToRows(list, Integer.MAX_VALUE);
        return list;
    }

    /**
     * 源默认的可选档位：竖图/横图/方图/自定义，海阔小程序源再追加末位「海阔视图」。
     *
     * <p>顺序必须与 {@link SiteViewSetting} 的档位常量一一对应（下标即档位值），
     * 所以「海阔视图」只能追加在最后一位，不能插在中间。
     */
    private static String[] defaultLabels(Activity activity, String siteKey) {
        String[] base = activity.getResources().getStringArray(R.array.select_site_view);
        if (!isHikerSite(siteKey)) return base;
        String[] labels = java.util.Arrays.copyOf(base, base.length + 1);
        labels[labels.length - 1] = activity.getString(R.string.site_view_hiker);
        return labels;
    }

    /**
     * 当前源是不是海阔小程序（只有这类源才有「海阔视图」这一档）。
     *
     * <p>网址站/WebHome 抽取站点即使 api 形态变化也一律不给这一档：它们本来就不是海阔视图渲染的。
     */
    private static boolean isHikerSite(String siteKey) {
        Site site = VodConfig.get().getSite(siteKey);
        if (site == null || WebExtractSpider.matches(site.getApi())) return false;
        return HikerSpider.matches(site.getApi());
    }

    private static ListView categoryList(Activity activity, Context themed, String siteKey,
                                         List<Class> classes, boolean locked,
                                         Runnable onChanged, Runnable refresh) {
        String inherit = activity.getString(R.string.site_view_category_inherit);
        String[] shapes = activity.getResources().getStringArray(R.array.select_site_view);
        String[] labels = new String[classes.size()];
        for (int i = 0; i < classes.size(); i++) {
            Class item = classes.get(i);
            int choice = SiteViewSetting.getCategory(siteKey, item.getTypeId());
            labels[i] = nameOf(item) + " · " + (choice == SiteViewSetting.INHERIT ? inherit : shapes[choice]);
        }
        ListView list = newList(themed, labels);
        // 随源是总开关：这时每个分类都是随源，列表整体置灰、点了也不响应。
        list.setEnabled(!locked);
        list.setAlpha(locked ? 0.5f : 1f);
        if (!locked) {
            list.setOnItemClickListener((parent, view, position, id) ->
                    showCategoryOptions(activity, siteKey, classes.get(position), onChanged, refresh));
        }
        sizeToRows(list, MAX_CATEGORY_ROWS);
        return list;
    }

    private static ListView newList(Context themed, String[] labels) {
        ListView list = new ListView(themed);
        list.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        list.setAdapter(new ArrayAdapter<>(themed,
                androidx.appcompat.R.layout.select_dialog_singlechoice_material, labels));
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        // 行内自带左侧圆点与左右留白，不需要列表分隔线。
        list.setDivider(null);
        return list;
    }

    /** 列表高度按行数固定：放在自定义面板里没有父级列表替它撑高。 */
    private static void sizeToRows(ListView list, int maxRows) {
        ListAdapter adapter = list.getAdapter();
        if (adapter == null || adapter.getCount() == 0) return;
        View probe = adapter.getView(0, null, list);
        probe.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int rowHeight = Math.max(1, probe.getMeasuredHeight());
        int rows = Math.min(adapter.getCount(), maxRows);
        ViewGroup.LayoutParams lp = list.getLayoutParams();
        lp.height = rowHeight * rows;
        list.setLayoutParams(lp);
    }

    /** 分类自己的选项：跟随默认，或与源默认相同的四档。 */
    private static void showCategoryOptions(Activity activity, String siteKey, Class item,
                                            Runnable onChanged, Runnable refresh) {
        String[] shapes = activity.getResources().getStringArray(R.array.select_site_view);
        String[] labels = new String[]{
                activity.getString(R.string.site_view_category_inherit),
                shapes[SiteViewSetting.PORTRAIT],
                shapes[SiteViewSetting.LANDSCAPE],
                shapes[SiteViewSetting.SQUARE],
                shapes[SiteViewSetting.CUSTOM]};
        int checked = SiteViewSetting.getCategory(siteKey, item.getTypeId());
        // INHERIT(-1) 落在第 0 项；其余档位正好是 choice 本身（1~4）。
        AlertDialog dialog = new WebHtvAlertDialogBuilder(activity, R.style.Theme_WebHTV_Dialog)
                .setTitle(nameOf(item))
                .setSingleChoiceItems(labels, Math.max(0, checked), (alert, which) -> {
                    alert.dismiss();
                    if (which == 0) {
                        SiteViewSetting.putCategory(siteKey, item.getTypeId(), SiteViewSetting.INHERIT);
                        if (onChanged != null) onChanged.run();
                        refresh.run();
                        return;
                    }
                    if (which == SiteViewSetting.CUSTOM) {
                        showRatioInput(activity, R.string.site_view_custom,
                                SiteViewSetting.getCategoryCustomText(siteKey, item.getTypeId()), ratio -> {
                                    SiteViewSetting.putCustomCategory(siteKey, item.getTypeId(), ratio);
                                    if (onChanged != null) onChanged.run();
                                    refresh.run();
                                });
                        return;
                    }
                    SiteViewSetting.putCategory(siteKey, item.getTypeId(), which);
                    if (onChanged != null) onChanged.run();
                    refresh.run();
                })
                .setNegativeButton(R.string.dialog_negative, null)
                .show();
        LightDialog.apply(dialog);
    }

    private static void showRatioInput(Activity activity, int titleRes, String initial,
                                       RatioCallback callback) {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setTypeface(Typeface.MONOSPACE);
        // 既要能打小数点，也要能打冒号：数字键盘上没有冒号，所以用文本键盘 + 字符白名单。
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_NORMAL
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setKeyListener(DigitsKeyListener.getInstance("0123456789.:"));
        input.setHint(R.string.site_view_custom_hint);
        input.setText(initial);
        input.setSelection(input.length());

        FrameLayout container = new FrameLayout(activity);
        int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        container.setPadding(padding, 0, padding, 0);
        container.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog alert = new WebHtvAlertDialogBuilder(activity, R.style.Theme_WebHTV_Dialog)
                .setTitle(titleRes)
                .setView(container)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, null)
                .show();
        LightDialog.apply(alert);
        // show() 之后接管确定键：格式不对就提示并留在窗口里改，而不是关窗丢弃输入。
        // 不动 OnShowListener——它归 MaterialAlertDialogBuilder 所有，抢过来会丢窗口内边距。
        alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String text = input.getText() == null ? "" : input.getText().toString();
            float ratio = SiteViewSetting.parseRatio(text);
            if (ratio <= 0) {
                Notify.show(R.string.site_view_custom_invalid);
                input.requestFocus();
                return;
            }
            alert.dismiss();
            callback.onRatio(ratio);
        });
        input.requestFocus();
    }

    /**
     * 该源可用于单独设置的分类。
     *
     * <p>首选调用方传进来的类型表（首页结果里的 types，名字与标识最全）；没拿到时退回
     * 源配置里勾选的分类名单，这时标识就是分类名本身。取不到标识的一律跳过，避免写进
     * 无主的键。
     */
    private static List<Class> classesOf(String siteKey, @Nullable List<Class> categories) {
        if (TextUtils.isEmpty(siteKey)) return Collections.emptyList();
        List<Class> classes = new ArrayList<>();
        if (categories != null) {
            for (Class item : categories) {
                if (item == null || TextUtils.isEmpty(item.getTypeId())) continue;
                classes.add(item);
            }
        }
        if (!classes.isEmpty()) return classes;
        for (String name : VodConfig.get().getSite(siteKey).getCategories()) {
            if (TextUtils.isEmpty(name)) continue;
            Class item = new Class();
            item.setTypeId(name);
            item.setTypeName(name);
            classes.add(item);
        }
        return classes;
    }

    private static String nameOf(Class item) {
        return TextUtils.isEmpty(item.getTypeName()) ? item.getTypeId() : item.getTypeName();
    }

    private interface RatioCallback {
        void onRatio(float ratio);
    }
}
