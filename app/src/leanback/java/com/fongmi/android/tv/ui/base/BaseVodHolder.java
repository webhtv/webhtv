package com.fongmi.android.tv.ui.base;

import android.view.View;

import androidx.leanback.widget.Presenter;

import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.ui.presenter.VodPresenter;

public abstract class BaseVodHolder extends Presenter.ViewHolder {

    private final View.OnClickListener click;
    private final View.OnLongClickListener longClick;
    private Vod clickItem;

    protected BaseVodHolder(View view, VodPresenter.OnClickListener listener) {
        super(view);
        click = v -> {
            if (clickItem != null) listener.onItemClick(clickItem);
        };
        longClick = v -> clickItem != null && listener.onLongClick(clickItem);
    }

    protected final void bindClickItem(Vod item) {
        clickItem = item;
        view.setOnClickListener(click);
        view.setOnLongClickListener(longClick);
    }

    protected final void clearClickItem() {
        clickItem = null;
    }

    public abstract void initView(Vod item);

    public abstract void unbind();
}
