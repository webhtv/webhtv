package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

import androidx.appcompat.app.AlertDialog;

import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.AdapterRelateGridBinding;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.google.android.flexbox.AlignItems;
import com.google.android.flexbox.FlexDirection;
import com.google.android.flexbox.FlexWrap;
import com.google.android.flexbox.FlexboxLayout;
import com.google.android.flexbox.JustifyContent;

import java.util.List;

/**
 * 相关作品超出一屏时的「更多」：整份列出来，一格一张小图标 + 全名。
 *
 * <p>不固定列数：用 Flexbox 自动换行，一行能塞几格就塞几格；名字按整名撑开、不省略截断。
 * 点哪一格就走哪一条（folder 进目录，否则开新详情页）。
 */
public class RelateGridDialog {

    public interface OnClickListener {

        void onItemClick(Vod item);
    }

    public static void show(Activity activity, List<Vod> items, String currentId, OnClickListener listener) {
        if (activity == null || items == null || items.isEmpty()) return;
        int pad = ResUtil.dp2px(12);
        int gap = ResUtil.dp2px(6);
        FlexboxLayout flex = new FlexboxLayout(activity);
        flex.setFlexWrap(FlexWrap.WRAP);
        flex.setFlexDirection(FlexDirection.ROW);
        flex.setJustifyContent(JustifyContent.FLEX_START);
        flex.setAlignItems(AlignItems.CENTER);
        flex.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(flex, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog[] holder = new AlertDialog[1];
        for (Vod item : items) {
            AdapterRelateGridBinding cell = AdapterRelateGridBinding.inflate(activity.getLayoutInflater(), flex, false);
            cell.text.setText(item.getName());
            ImgUtil.load(item.getName(), item.getPic(), cell.icon, true, ResUtil.dp2px(28), ResUtil.dp2px(38));
            boolean current = currentId != null && !currentId.isEmpty() && currentId.equals(item.getId());
            cell.getRoot().setActivated(current);
            cell.getRoot().setSelected(current);
            cell.getRoot().setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                listener.onItemClick(item);
            });
            FlexboxLayout.LayoutParams params = new FlexboxLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(gap, gap, gap, gap);
            flex.addView(cell.getRoot(), params);
        }
        holder[0] = new AlertDialog.Builder(activity)
            .setTitle("相关作品")
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        holder[0].show();
        // 电视端默认焦点落在第一格上，不用先摸方向键找位置。
        flex.post(() -> {
            View first = flex.getChildAt(0);
            if (first != null) first.requestFocus();
            else flex.requestFocus();
        });
    }
}
