package com.fongmi.android.tv.utils;

import com.fongmi.android.tv.bean.Vod;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 翻页「到底」判定：同一个分类下，只要某一页的内容和之前任何一页完全相同，就认为没有下一页了。
 *
 * <p>为什么需要它：分类列表的翻页开关原本只看站点返回的 {@code pagecount}。可这类值不可信——
 * 大量源把它写成常数或极大值（9999 / 999999），甚至每页都回同一个数，于是滚到底会一直要
 * 「下一页」，站点不认页码时每次都回同一批数据，页面上就是同一批海报被反复追加；
 * 最后一页只剩少量条目、一屏铺不满时，客户端还会连着补请求，等于对同一个地址连续打。
 *
 * <p>判据只用「本页条目 id 序列」：与站点实现无关，因此对所有类型的源都成立。
 * 只看已出现过的签名，不做「相似度」之类的模糊判断——宁可早一页停，也不要误判成到底。
 */
public class PageTracker {

    private final Set<String> seen = new HashSet<>();

    /** 换分类、刷新、换源时必须清掉，否则第一页就会被判成重复。 */
    public synchronized void reset() {
        seen.clear();
    }

    public synchronized boolean isEmpty() {
        return seen.isEmpty();
    }

    /**
     * 记下这一页并判断是不是「没有下一页」。
     *
     * @return true 表示这一页为空、或与之前某一页完全相同，应当判定到底、不再请求下一页。
     */
    public synchronized boolean isEnd(List<Vod> list) {
        if (list == null || list.isEmpty()) return true;
        String signature = signatureOf(list);
        if (!seen.add(signature)) return true;
        return false;
    }

    private static String signatureOf(List<Vod> list) {
        StringBuilder sb = new StringBuilder(list.size() * 16);
        for (Vod vod : list) {
            // id 是站点给的稳定标识：重排、换顺序都能分辨，而名字可能带集数后缀。
            sb.append(vod == null ? "" : vod.getId()).append('\n');
        }
        return list.size() + ":" + Integer.toHexString(sb.toString().hashCode());
    }
}
