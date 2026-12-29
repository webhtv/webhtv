package com.fongmi.android.tv.ui.custom;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.bean.Result;
import com.github.catvod.crawler.SpiderDebug;
import com.fongmi.android.tv.utils.PageTracker;

public class CustomScroller extends RecyclerView.OnScrollListener {

    private final Callback callback;
    /** 只认「这一页和之前某一页完全一样」为到底：站点把 pagecount 写成无穷大也翻不出去。 */
    private final PageTracker tracker = new PageTracker();
    private boolean loading;
    private boolean enable;
    private int page;

    public CustomScroller(Callback callback) {
        this.callback = callback;
        this.enable = true;
        this.page = 1;
    }

    @Override
    public void onScrollStateChanged(@NonNull RecyclerView view, int newState) {
        if (newState != RecyclerView.SCROLL_STATE_IDLE || !isBottom(view)) return;
        loadMore();
    }

    private boolean isBottom(RecyclerView view) {
        if (view == null || view.getLayoutManager() == null || view.getLayoutManager().getItemCount() == 0) return false;
        View lastChild = view.getLayoutManager().getChildAt(view.getLayoutManager().getChildCount() - 1);
        return lastChild != null && view.getLayoutManager().getPosition(lastChild) == view.getLayoutManager().getItemCount() - 1;
    }

    public void checkMore() {
        loadMore();
    }

    private void loadMore() {
        if (isDisable() || isLoading() || callback == null) return;
        if (callback.onLoadMore(String.valueOf(page + 1))) {
            page++;
            setLoading(true);
        }
    }

    public void reset() {
        loading = false;
        enable = true;
        page = 1;
        tracker.reset();
    }

    public boolean first() {
        return page == 1;
    }

    public void setPage(int page) {
        this.page = page;
    }

    public boolean isLoading() {
        return loading;
    }

    private void setLoading(boolean loading) {
        this.loading = loading;
    }

    public boolean isDisable() {
        return !enable;
    }

    public void setEnable(int pageCount) {
        this.enable = page < pageCount || pageCount == 0;
    }

    public void endLoading(Result result) {
        // 站点给的 pagecount 不能当准：很多源把它写成很大或固定值，滚动到底就会不停要下一页，
        // 拿到的是同一批海报（页面上表现为重复追加），最后一页只剩少量条目时还会连着补请求。
        // 这里以「内容是否与已加载过的页完全一致 / 是否为空」为准，一旦命中就直接关掉翻页。
        if (tracker.isEnd(result.getList())) {
            page--;
            enable = false;
            SpiderDebug.log("CustomScroller", "翻页到底：第 %d 页为空或与已加载页重复，停止继续请求 pagecount=%s",
                    page + 1, String.valueOf(result.getPageCount()));
        } else {
            setEnable(result.getPageCount());
        }
        setLoading(false);
    }

    public interface Callback {
        boolean onLoadMore(String page);
    }
}
