package com.fongmi.android.tv.ui.dialog;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.fongmi.android.tv.reader.source.LegadoBookService;
import com.fongmi.android.tv.reader.source.LegadoSearchSession;
import com.fongmi.android.tv.reader.source.LegadoSourceStore;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 换源搜索窗口。
 *
 * 和找书页的聚合搜索不同：这里展示的是“书源”本身，某个源一返回就立刻出现在列表里，
 * 可以马上点它换源，不需要等所有源跑完。搜索仍在后台继续，停止按钮只停止剩余请求。
 */
public final class LegadoSourceSwitchDialog implements LegadoSearchSession.Listener {

    public interface Callback {
        void onSource(LegadoBookService.BookItem item);
    }

    private final Context context;
    private final String bookName;
    private final String currentBookUrl;
    private final Callback callback;
    private final LegadoSearchSession session;
    private final List<LegadoBookService.BookItem> entries = new ArrayList<>();

    private AlertDialog dialog;
    private ListView list;
    private TextView status;
    private SourceAdapter adapter;
    private boolean closed;

    public LegadoSourceSwitchDialog(Context context, String bookName, String currentBookUrl, Callback callback) {
        this.context = context;
        this.bookName = bookName == null ? "" : bookName;
        this.currentBookUrl = currentBookUrl == null ? "" : currentBookUrl;
        this.callback = callback;
        this.session = LegadoSearchSession.get();
    }

    public void show() {
        if (TextUtils.isEmpty(bookName)) return;
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, dp(8), pad, 0);

        status = new TextView(context);
        status.setTextSize(13);
        status.setTextColor(themeColor(android.R.attr.textColorSecondary));
        status.setPadding(0, 0, 0, dp(8));
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        list = new ListView(context);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        adapter = new SourceAdapter();
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));

        dialog = new WebHtvAlertDialogBuilder(context)
                .setTitle("换源")
                .setView(root)
                .setNegativeButton("取消", null)
                .setNeutralButton("停止", null)
                .setOnDismissListener(d -> close())
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(v -> onNeutral()));
        dialog.show();
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= entries.size()) return;
            LegadoBookService.BookItem item = entries.get(position);
            close();
            callback.onSource(item);
        });

        session.addListener(this);
        update(session.snapshot());
        // 上次搜索结果（含退出应用前落盘的那一份）里就有这本书时直接列出来，
        // 不必再等一轮全源搜索；用户想刷新结果可以点“重新搜索”。
        if (session.reusable(bookName)) {
            refreshButton();
            return;
        }
        search();
    }

    private void search() {
        session.search(bookName, LegadoSourceStore.get().enabled());
        refreshButton();
    }

    private void onNeutral() {
        if (closed) return;
        if (session.snapshot().running) {
            session.stop();
            refreshButton();
            return;
        }
        search();
    }

    /** 停止/重新搜索共用一个按钮：搜索中显示“停止”，停下来的状态显示“重新搜索”。 */
    private void refreshButton() {
        if (closed || dialog == null || !dialog.isShowing()) return;
        TextView button = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (button == null) return;
        button.setText(session.snapshot().running ? "停止" : "重新搜索");
    }

    @Override
    public void onSearchChanged(LegadoSearchSession.Snapshot snapshot) {
        update(snapshot);
    }

    private void update(LegadoSearchSession.Snapshot snapshot) {
        if (closed || snapshot == null) return;
        refreshButton();
        List<LegadoBookService.BookItem> next = new ArrayList<>();
        String wanted = clean(bookName);
        // 与 Legado 换源一致：源返回了结果就展示这个源，用最接近当前书名的一条作为换源目标；
        // 不再按书名相似度把源过滤掉，否则模糊搜索的书名和当前书名有出入时整张列表会是空的。
        java.util.LinkedHashMap<String, LegadoBookService.BookItem> best = new java.util.LinkedHashMap<>();
        for (LegadoSearchSession.Group group : snapshot.groups) {
            for (LegadoBookService.BookItem item : group.sources()) {
                if (item == null || TextUtils.isEmpty(item.sourceName)) continue;
                if (!TextUtils.isEmpty(currentBookUrl) && currentBookUrl.equals(item.bookUrl)) continue;
                LegadoBookService.BookItem old = best.get(item.sourceId);
                if (old == null || bestScore(item, wanted) > bestScore(old, wanted)) best.put(item.sourceId, item);
            }
        }
        final String wantedFinal = wanted;
        next.addAll(best.values());
        java.util.Collections.sort(next, (a, b) -> {
            int sa = bestScore(a, wantedFinal);
            int sb = bestScore(b, wantedFinal);
            if (sa != sb) return sb - sa;
            String na = a.sourceName == null ? "" : a.sourceName;
            String nb = b.sourceName == null ? "" : b.sourceName;
            return na.compareToIgnoreCase(nb);
        });
        entries.clear();
        entries.addAll(next);
        adapter.notifyDataSetChanged();

        StringBuilder text = new StringBuilder();
        text.append("已检查 ").append(snapshot.completed).append('/').append(snapshot.total).append(" 个源");
        if (entries.isEmpty()) {
            text.append(snapshot.running ? "\n暂未找到，可继续等待或停止" : "\n没有找到其他书源");
        } else {
            text.append("\n已找到 ").append(entries.size()).append(" 个源");
            if (snapshot.running) text.append("，可先点已出的源直接换");
            else text.append("，点一个源即可切换");
            if (!snapshot.running && session.reusable(bookName)) text.append("\n（上次搜索结果）");
        }
        status.setText(text.toString());
    }

    public void dismiss() {
        close();
    }

    private static int bestScore(LegadoBookService.BookItem item, String wanted) {
        if (item == null) return 0;
        if (TextUtils.isEmpty(wanted)) return 1;
        String name = clean(item.name);
        if (name.equals(wanted)) return 4;
        if (name.contains(wanted)) return 2;
        return 1;
    }

    private static String clean(String value) {
        return value == null ? "" : value.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
    }

    private void close() {
        if (closed) return;
        closed = true;
        session.removeListener(this);
        if (session.snapshot().running) session.stop();
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        dialog = null;
        list = null;
    }

    private int dp(int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    private android.content.res.ColorStateList themeColor(int attr) {
        android.content.res.TypedArray array = context.getTheme().obtainStyledAttributes(new int[]{attr});
        try {
            android.content.res.ColorStateList colors = array.getColorStateList(0);
            if (colors != null) return colors;
        } finally {
            array.recycle();
        }
        return android.content.res.ColorStateList.valueOf(
                attr == android.R.attr.textColorPrimary ? 0xFFFFFFFF : 0xFFAAAAAA);
    }

    private final class SourceAdapter extends ArrayAdapter<LegadoBookService.BookItem> {
        SourceAdapter() {
            super(context, android.R.layout.simple_list_item_2, entries);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            if (convertView instanceof LinearLayout) {
                row = (LinearLayout) convertView;
            } else {
                row = new LinearLayout(context);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(0, dp(10), 0, dp(10));

                TextView name = new TextView(context);
                name.setTextSize(16);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                name.setTextColor(themeColor(android.R.attr.textColorPrimary));
                row.addView(name, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                TextView detail = new TextView(context);
                detail.setTextSize(12);
                detail.setTextColor(themeColor(android.R.attr.textColorSecondary));
                detail.setPadding(0, dp(4), 0, 0);
                row.addView(detail, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            LegadoBookService.BookItem item = getItem(position);
            TextView name = (TextView) row.getChildAt(0);
            TextView detail = (TextView) row.getChildAt(1);
            name.setText(item == null ? "" : item.sourceName);
            if (item == null) {
                detail.setText("");
            } else {
                String meta = LegadoBookService.metaLine(item.wordCount, item.kind);
                String latest = TextUtils.isEmpty(item.lastChapter) ? "最新章节：暂无" : "最新章节：" + item.lastChapter;
                detail.setText(meta.isEmpty() ? latest : meta + "  ·  " + latest);
            }
            row.setGravity(Gravity.CENTER_VERTICAL);
            return row;
        }
    }
}
