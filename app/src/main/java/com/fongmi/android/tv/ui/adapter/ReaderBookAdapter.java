package com.fongmi.android.tv.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ItemReaderBookBinding;
import com.fongmi.android.tv.reader.ReaderBook;
import com.fongmi.android.tv.reader.source.ReaderCacheSession;
import com.fongmi.android.tv.utils.RowFocusChain;

import java.util.ArrayList;
import java.util.List;

public class ReaderBookAdapter extends RecyclerView.Adapter<ReaderBookAdapter.Holder> {

    public interface OnClickListener {
        void onItemClick(ReaderBook book);

        void onDeleteClick(ReaderBook book);

        void onCacheClick(ReaderBook book);

        void onSelectClick(ReaderBook book);
    }

    private final List<ReaderBook> items = new ArrayList<>();
    private final java.util.Set<String> selected = new java.util.LinkedHashSet<>();
    private final OnClickListener listener;
    private boolean selectionMode;
    /** 列表第一条按上键要落到的地方（顶部第二行的"选择"），由 Activity 注入。 */
    private View firstRowUpTarget;

    public ReaderBookAdapter(OnClickListener listener) {
        this.listener = listener;
    }

    public void setFirstRowUpTarget(View target) {
        this.firstRowUpTarget = target;
    }

    public void setItems(List<ReaderBook> books) {
        items.clear();
        if (books != null) items.addAll(books);
        notifyDataSetChanged();
    }

    public void setSelectionMode(boolean enabled) {
        if (selectionMode == enabled) return;
        selectionMode = enabled;
        notifyDataSetChanged();
    }

    public void setSelectedIds(java.util.Collection<String> ids) {
        selected.clear();
        if (ids != null) selected.addAll(ids);
        notifyDataSetChanged();
    }

    public int size() {
        return items.size();
    }

    /** 只重绑某一本书：缓存每完成一章就调一次，避免整表重绑打断滚动。 */
    public void notifyCache(String bookId) {
        if (bookId == null) return;
        for (int i = 0; i < items.size(); i++) {
            ReaderBook book = items.get(i);
            if (book != null && bookId.equals(book.id)) {
                notifyItemChanged(i);
                return;
            }
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemReaderBookBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    private int sourceLabel(ReaderBook book) {
        if (book.isLegado()) return R.string.reader_shelf_type_legado;
        if (book.isSite()) return R.string.reader_shelf_type_site;
        return R.string.reader_shelf_type_local;
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ReaderBook book = items.get(position);
        holder.binding.title.setText(book.title == null || book.title.isEmpty() ? "未命名" : book.title);
        StringBuilder meta = new StringBuilder();
        // 先标来源：本地导入 / 书源 / 站源，清书架时一眼能分清该删哪一类。
        meta.append(holder.binding.getRoot().getContext().getString(sourceLabel(book))).append("  ·  ");
        if (book.author != null && !book.author.isEmpty()) meta.append(book.author).append("  ·  ");
        int count = book.chapterCount();
        int at = Math.max(0, Math.min(book.lastChapter, count - 1));
        if (count > 0) meta.append("共 ").append(count).append(" 章  ·  读至第 ").append(at + 1).append(" 章");
        else meta.append("无目录");
        if (book.isLegado() && book.cachedChapters > 0) meta.append("  ·  缓存 ").append(Math.min(book.cachedChapters, count)).append("/").append(count);
        holder.binding.meta.setText(meta.toString());
        holder.binding.check.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        holder.binding.check.setChecked(selected.contains(book.id));
        holder.binding.getRoot().setOnClickListener(v -> {
            if (listener == null) return;
            if (selectionMode) listener.onSelectClick(book);
            else listener.onItemClick(book);
        });
        holder.binding.getRoot().setOnLongClickListener(v -> {
            if (listener == null) return false;
            listener.onSelectClick(book);
            return true;
        });
        holder.binding.check.setOnClickListener(v -> {
            if (listener != null) listener.onSelectClick(book);
        });
        holder.binding.delete.setOnClickListener(v -> {
            if (listener != null) listener.onDeleteClick(book);
        });
        boolean online = book.isLegado();
        holder.binding.cacheBox.setVisibility(online && !selectionMode ? View.VISIBLE : View.GONE);
        holder.binding.delete.setVisibility(selectionMode ? View.GONE : View.VISIBLE);
        // 与书源页同一条通路：整行右键进第一个可见按钮（缓存/删除），按钮左键回整行。
        // 第一条再额外接管上键：默认几何会跳过顶部第二行（过滤/选择）落到顶部按钮行。
        RowFocusChain.bind(holder.binding.getRoot(), position == 0 ? firstRowUpTarget : null,
                holder.binding.cacheBox, holder.binding.delete);
        bindCache(holder, book);
    }

    /**
     * 缓存按钮的几种状态：缓存中显示「细进度条 + 已缓存/总章节」，同源排队中显示「等待」，
     * 整本缓存完显示「已缓存」，其余显示「缓存 / 继续缓存」。
     * 进度取自进程内的会话状态，切走 App、息屏回来仍能续上。
     */
    private void bindCache(Holder holder, ReaderBook book) {
        int total = book.chapterCount();
        boolean running = ReaderCacheSession.isRunning(book.id);
        boolean queued = ReaderCacheSession.isQueued(book.id);
        int done = running ? ReaderCacheSession.done(book.id) : Math.min(book.cachedChapters, Math.max(0, total));
        int totalForBar = running ? Math.max(1, ReaderCacheSession.total(book.id)) : Math.max(0, total);
        holder.binding.cacheBar.setVisibility(running ? View.VISIBLE : View.GONE);
        if (running) {
            holder.binding.cacheBar.setMax(Math.max(1, totalForBar));
            holder.binding.cacheBar.setProgress(Math.min(done, Math.max(1, totalForBar)));
            // 用户已经要求收尾时把按钮文案切成「停止中」，不然进度一直涨会让人以为停不下来
            holder.binding.cache.setText(ReaderCacheSession.stopRequested(book.id)
                    ? holder.binding.cache.getContext().getString(R.string.reader_shelf_cache_stopping, done, totalForBar)
                    : done + "/" + totalForBar);
        } else if (queued) {
            // 同一书源前面还有任务在跑：按钮显示「等待」，不需要用户再点一次
            holder.binding.cache.setText(R.string.reader_shelf_cache_waiting);
        } else if (total > 0 && book.cachedChapters >= total) {
            holder.binding.cache.setText(R.string.reader_shelf_cached);
        } else if (book.cachedChapters > 0) {
            holder.binding.cache.setText(R.string.reader_shelf_cache_continue);
        } else {
            holder.binding.cache.setText(R.string.reader_shelf_cache);
        }
        holder.binding.cacheBox.setOnClickListener(v -> {
            if (listener != null && book.isLegado()) listener.onCacheClick(book);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ItemReaderBookBinding binding;

        Holder(ItemReaderBookBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
