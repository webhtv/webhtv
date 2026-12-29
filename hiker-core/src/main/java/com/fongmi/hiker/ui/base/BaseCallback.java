package com.fongmi.hiker.ui.base;

import java.util.List;

/** 原 hiker 中由 Fragment/Activity 实现的回调；这里抽成纯接口，宿主实现后接自己的界面。 */
public interface BaseCallback<T> {

    void bindArrayToView(String action, List<T> data);

    void bindObjectToView(String action, Object data);

    void error(String title, String msg, String code, Exception e);
}
