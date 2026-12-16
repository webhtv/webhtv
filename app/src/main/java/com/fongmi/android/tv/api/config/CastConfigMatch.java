package com.fongmi.android.tv.api.config;

import android.text.TextUtils;

import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.History;

/**
 * 投屏时判断接收端要不要跟着发送端切换接口，以及切换失败后还能不能播。
 *
 * <p>旧逻辑用 {@link Config#equals} 判等，而它只比数据库主键 id——id 是各端自增的本地号，
 * 同一份接口在两端必然不同，于是每次投屏都会把接收端配置重载一遍：先 clear 清空站点，
 * 再重新拉取，一旦这次拉取失败首页就被清空（实测现象就是投屏后「这里什么也没有」）。
 * 现在按接口地址（含地址别名）判等：同接口才不动配置。
 *
 * <p>跨接口默认跟着投屏端切换（发送端想用哪份接口就切过去）。但发送端的接口在接收端可能
 * 根本取不到（实测：手机是 {@code file://tvbox/xcat.json}，电视本地只有 {@code zy.json}），
 * 所以切换失败要能退回原接口继续播——不同接口里也可能有同一个站点 key，回滚成功即可继续播。
 */
public final class CastConfigMatch {

    private CastConfigMatch() {
    }

    /**
     * 要不要为这条投屏切换接收端接口。
     *
     * <p>自带地址的、没带接口的、与当前接口相同的一律不用切；发送端这份接口在本机加载失败过
     * 也不再切——否则每次投屏都要 clear→失败→回滚走一遍，页面跟着闪，还会在
     * 「回滚成功→重新判定→又要切」之间打转。
     */
    public static boolean needsSwitch(History history, Config source) {
        if (history == null) return false;
        if (history.isSelfContainedCast()) return false;
        if (source == null || TextUtils.isEmpty(source.getUrl())) return false;
        if (VodConfig.failedBefore(source.getUrl())) return false;
        return !sameInterface(VodConfig.get().getConfig(), source);
    }

    /** url 相同或互为地址别名即视为同一份接口。 */
    public static boolean sameInterface(Config current, Config source) {
        if (current == null || source == null) return false;
        String a = current.getUrl();
        String b = source.getUrl();
        if (TextUtils.isEmpty(a) || TextUtils.isEmpty(b)) return false;
        if (a.equals(b)) return true;
        return current.matchesAddress(b) || source.matchesAddress(a);
    }
}
