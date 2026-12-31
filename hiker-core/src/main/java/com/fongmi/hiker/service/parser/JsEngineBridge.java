package com.fongmi.hiker.service.parser;

import android.os.Looper;
import android.text.TextUtils;

import com.alibaba.fastjson.JSON;
import com.fongmi.hiker.constants.ArticleColTypeEnum;
import com.fongmi.hiker.model.MovieRule;
import com.fongmi.hiker.ui.base.BaseCallback;
import com.fongmi.hiker.ui.home.enums.HomeActionEnum;
import com.fongmi.hiker.ui.home.model.ArticleList;
import com.fongmi.hiker.ui.home.model.ArticleListRule;

import java.util.List;

/**
 * 引擎与解析器之间的线程桥（照搬 hiker 的 JsEngineBridge，去掉搜索/章节更新两段）。
 *
 * <p>原实现是在主线程就另起线程、在子线程就同步执行；这里保持同样的行为，
 * 因为 hiker 的 JS 规则里存在依赖调用顺序的写法。
 */
public class JsEngineBridge {

    public static void parseCallBack(String input, String js, MovieRule movieRule, JSEngine.OnFindCallBack<String> callBack) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            JSEngine.getInstance().parseStr(input, js, movieRule, callBack);
        } else {
            new Thread(() -> JSEngine.getInstance().parseStr(input, js, movieRule, callBack)).start();
        }
    }

    public static void parseHomeCallBack(String url, String colType, ArticleListRule rule, String js, String s, boolean newLoad, BaseCallback<ArticleList> callback) {
        parsePageCallBack(false, url, colType, rule, js, s, newLoad, callback);
    }

    /** 搜索页解析：与首页同一套规则，但 MY_TYPE=search、MY_KEYWORD 生效。 */
    public static void parseSearchCallBack(String url, String colType, ArticleListRule rule, String js, String s, boolean newLoad, BaseCallback<ArticleList> callback) {
        parsePageCallBack(true, url, colType, rule, js, s, newLoad, callback);
    }

    private static void parsePageCallBack(boolean search, String url, String colType, ArticleListRule rule, String js, String s, boolean newLoad, BaseCallback<ArticleList> callback) {
        JSEngine.OnFindCallBack<List<ArticleList>> findCallBack = new JSEngine.OnFindCallBack<List<ArticleList>>() {
            @Override
            public void onSuccess(List<ArticleList> data) {
                if (data == null) return;
                for (int i = 0; i < data.size(); i++) {
                    if ("*".equals(data.get(i).getPic())) {
                        data.get(i).setType(ArticleColTypeEnum.TEXT_1.getCode());
                    } else if (TextUtils.isEmpty(data.get(i).getType())) {
                        data.get(i).setType(TextUtils.isEmpty(colType) ? ArticleColTypeEnum.MOVIE_3.getCode() : colType);
                    }
                }
                // 把本页条目表登记给引擎：updateItem / addItemAfter / deleteItem 这些
                // 「动态刷新界面元素」接口操作的就是这份表，改完按整表回推给列表。
                // 主人 = 规则名：单例引擎里只有一份条目表，不带主人就分不清
                // 「本页脚本改了条目」和「另一个站/另一条规则的解析把表换了」。
                // 只认规则名不带页面地址：同一页的宿主与解析桥拿到的地址写法不一致，带上会误判成别人的表。
                String owner = rule == null || rule.getTitle() == null ? "" : rule.getTitle();
                JSEngine.getInstance().setPageItems(data, () -> {
                    // 回推时表已经被别的页换掉就别推：推上去的是别人的条目（串站就是这么发生的）。
                    java.util.List<ArticleList> now = JSEngine.getInstance().getPageItemsIfOwner(owner);
                    if (now != null) callback.bindArrayToView(HomeActionEnum.ARTICLE_LIST_NEW, now);
                }, owner);
                callback.bindArrayToView(newLoad ? HomeActionEnum.ARTICLE_LIST_NEW : HomeActionEnum.ARTICLE_LIST, data);
            }

            @Override
            public void onUpdate(String action, String data) {
                ArticleList item = new ArticleList();
                item.setTitle(data);
                callback.bindObjectToView(action, item);
            }

            @Override
            public void showErr(String msg) {
                callback.error("JS解析失败", msg, "404", null);
                JSEngine.getInstance().log(msg, JSON.toJSON(rule));
            }
        };
        if (Looper.myLooper() != Looper.getMainLooper()) {
            if (search) JSEngine.getInstance().parseSearch(url, s, rule, js, new java.util.HashMap<>(), findCallBack);
            else JSEngine.getInstance().parseHome(url, s, rule, js, new java.util.HashMap<>(), findCallBack);
        } else {
            new Thread(() -> {
                if (search) JSEngine.getInstance().parseSearch(url, s, rule, js, new java.util.HashMap<>(), findCallBack);
                else JSEngine.getInstance().parseHome(url, s, rule, js, new java.util.HashMap<>(), findCallBack);
            }).start();
        }
    }
}
