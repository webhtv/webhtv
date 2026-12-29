package com.fongmi.android.tv.plugin.hiker;

import android.text.TextUtils;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.setting.SiteViewSetting;

/**
 * 「海阔视图」的入口判断：哪些源能进、当前配的是不是它。
 *
 * <p>两端（手机首页、电视首页）都只调这里，判据只有一份：
 * <ol>
 *   <li>这个源的 api 必须是 hiker 规则（{@link HikerSpider#matches(String)}）；</li>
 *   <li>这个源在「视图设置 · 源默认」里选的是 {@link SiteViewSetting#HIKER}。</li>
 * </ol>
 * 两个条件缺一个就走原生列表——用户改选竖图/横图/方图/自定义之后，
 * 第二个条件自然不成立，等于自动切回原生，不需要另外记状态。
 *
 * <p>海阔视图只有一个形态：内嵌在首页的列表区域里（{@link HikerViewPanel}）。
 * 以前这里还负责「startActivity 打开整页壳」，那份壳已经删了——同一份页面开在两个
 * 地方时，返回要按两次、顶栏与工具条也是另一套，没有必要。
 */
public final class HikerViewEntry {

    private HikerViewEntry() {
    }

    public static boolean isHikerSite(String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return false;
        Site site = VodConfig.get().getSite(siteKey);
        return site != null && HikerSpider.matches(site.getApi());
    }

    /** 这个源现在该不该由海阔页面渲染。 */
    public static boolean enabled(String siteKey) {
        return SiteViewSetting.isHiker(siteKey) && isHikerSite(siteKey);
    }
}
