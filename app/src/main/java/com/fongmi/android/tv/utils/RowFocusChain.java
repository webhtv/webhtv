package com.fongmi.android.tv.utils;

import android.view.KeyEvent;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

/**
 * 列表行的方向键通路。
 *
 * <p><b>为什么需要它。</b>这些"整行可点 + 行内还有按钮"的条目（书架、书源、替换规则）里，
 * 整行和行内按钮是父子关系。安卓的方向键搜索是<b>先找兄弟</b>：从整行按右键，框架只会去
 * 找这一行的兄弟（下一条目、下一个容器），永远不会往下钻到自己的子按钮里，所以"整行聚焦后
 * 右键进不去停用/删除"；反过来从行内按钮按左，框架同样只找兄弟行，回不到自己所属的整行。
 * 这不是布局缺属性，而是 focusSearch 的固有行为，只能显式补一条通路。</p>
 *
 * <p><b>为什么不用 nextFocusRight/Left。</b>nextFocus 是 id 引用，解析时在整个窗口里
 * findViewById，而 RecyclerView 每个条目都 inflate 同一份布局、id 完全重复；一旦把
 * {@code nextFocusRight=@id/toggle} 写进 item 布局，按右键会跳到"窗口里第一个 id 为 toggle 的
 * 视图"，也就是列表第一条的按钮，而不是当前这一条的。所以这里按实例绑定按键，不碰 id。</p>
 *
 * <p><b>只接管左右 + 列表第一行的上键。</b>上下的默认语义（上一行/下一行、行内按钮回到行）由
 * 框架按几何处理得足够好，硬接管反而会让纵向滚动落到奇怪的位置。唯一例外是列表第一行按上：
 * 框架会跳过顶部第二行（过滤/选择）直接落到顶部按钮行，这里显式把它拉回第二行。</p>
 */
public final class RowFocusChain {

    private RowFocusChain() {
    }

    /**
     * 让"整行 ↔ 行内动作按钮"形成确定的左右通路：
     * 整行右键 → 第一个可见按钮；按钮左键 → 前一个按钮，最左的那个回整行；按钮右键 → 后一个按钮
     * （最右的交给框架，通常是下一条目的按钮或出列表）。
     *
     * <p>按钮允许为 {@code null} 或 {@code GONE}（书架的选择态会隐藏缓存/删除按钮），
     * 每次按键时按当前可见性重新取目标，不会指向看不见的控件。</p>
     *
     * @param upTarget 该行是列表第一条时要覆盖的"上键"目标（通常是第二行的"选择"按钮）；
     *                 为 {@code null} 表示上键交给框架（走上一行）。列表第一行必须指定，
     *                 否则几何搜索会跳过第二行直接落到顶部按钮行。
     */
    public static void bind(View row, View upTarget, View... actions) {
        if (row == null) return;
        View[] list = actions == null ? new View[0] : actions;
        row.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP && upTarget != null) return upTarget.requestFocus();
            if (keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            View first = find(list, 0, 1);
            return first != null && first.requestFocus();
        });
        for (int i = 0; i < list.length; i++) {
            View action = list[i];
            if (action == null) continue;
            final int index = i;
            action.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    View prev = find(list, index - 1, -1);
                    return prev != null ? prev.requestFocus() : row.requestFocus();
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    View next = find(list, index + 1, 1);
                    return next != null && next.requestFocus();
                }
                return false;
            });
        }
    }

    /**
     * 顶部<b>第二行</b>控件（过滤框/"选择"、书架的"缓存全部"）按 ↓ 直接落到列表第一条的"整行"。
     *
     * <p>默认的几何搜索会落到"离顶部按钮最近的那一行、并且离得最近的那个子控件"——这些控件都在
     * 右侧，所以结果就是第一条目最右边的"删除"，跳过整行本身。这里显式改成进列表第一行。</p>
     *
     * <p><b>只挂在第二行控件上。</b>顶部第一行（返回/替换净化/导入书源）按 ↓ 必须先经过第二行，
     * 挂了本方法会直接跳过第二行进列表，上下顺序就断了。</p>
     */
    public static void bindEntry(View from, RecyclerView list) {
        if (from == null || list == null) return;
        from.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN || keyCode != KeyEvent.KEYCODE_DPAD_DOWN) return false;
            View first = firstRow(list);
            return first != null && first.requestFocus();
        });
    }

    private static View firstRow(RecyclerView list) {
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child != null && child.getVisibility() == View.VISIBLE && child.isFocusable()) return child;
        }
        return null;
    }

    private static View find(View[] actions, int start, int step) {
        for (int i = start; i >= 0 && i < actions.length; i += step) {
            View view = actions[i];
            if (view != null && view.getVisibility() == View.VISIBLE && view.isFocusable()) return view;
        }
        return null;
    }
}
