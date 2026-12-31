package com.fongmi.hiker.constants;

import com.alibaba.fastjson.serializer.SimplePropertyPreFilter;

/**
 * 作者：By 15968
 * 日期：On 2019/11/5
 * 时间：At 21:14
 *
 * <p>逐条对齐 8.83 本体：三个过滤器都建立在同一个 {@link #filter0()} 之上，
 * 只差「是否再排除 storage / pageList」。清单只留一份，所有导出口径
 * （口令、分享文件、小程序包）都必须按 {@link #getShareFilter()} 的排除名单去掉私有状态，
 * 否则导入方会继承发送方的 storage（比如「今天已更新」这种时间戳，直接把对方规则锁死）。
 */
public class JSONPreFilter {

    /** 本体 getSimpleFilter：filter0 + 排除 storage（写进 my_rule 给 JS 的那份，不含私有状态）。 */
    public static SimplePropertyPreFilter getSimpleFilter() {
        SimplePropertyPreFilter filter = filter0();
        filter.getExcludes().add("storage");
        return filter;
    }

    public static SimplePropertyPreFilter getSimpleOnlyRulesFilter() {
        SimplePropertyPreFilter filter = new SimplePropertyPreFilter();
        filter.getExcludes().add("associatedModelsMapForJoinTable");
        filter.getExcludes().add("associatedModelsMapWithFK");
        filter.getExcludes().add("associatedModelsMapWithoutFK");
        filter.getExcludes().add("fieldsToSetToDefault");
        filter.getExcludes().add("listToClearAssociatedFK");
        filter.getExcludes().add("listToClearSelfFK");
        filter.getExcludes().add("saved");
        filter.getExcludes().add("order");
        filter.getExcludes().add("id");
        filter.getExcludes().add("pinYin");
        filter.getExcludes().add("firstHeader");
        return filter;
    }

    /** 本体 getShareFilter：filter0 + 排除 storage、pageList —— 分享/导出规则 JSON 时用。 */
    public static SimplePropertyPreFilter getShareFilter() {
        SimplePropertyPreFilter filter = filter0();
        filter.getExcludes().add("storage");
        filter.getExcludes().add("pageList");
        return filter;
    }

    /** 本体 filter0：LitePal 内部字段 + 库字段（id/gmt/lastUseTime/displayName）+ 规则私有字段。 */
    private static SimplePropertyPreFilter filter0() {
        SimplePropertyPreFilter filter = new SimplePropertyPreFilter();
        filter.getExcludes().add("associatedModelsMapForJoinTable");
        filter.getExcludes().add("associatedModelsMapWithFK");
        filter.getExcludes().add("associatedModelsMapWithoutFK");
        filter.getExcludes().add("fieldsToSetToDefault");
        filter.getExcludes().add("listToClearAssociatedFK");
        filter.getExcludes().add("listToClearSelfFK");
        filter.getExcludes().add("saved");
        filter.getExcludes().add("order");
        filter.getExcludes().add("id");
        filter.getExcludes().add("gmtCreate");
        filter.getExcludes().add("gmtModified");
        filter.getExcludes().add("lastUseTime");
        filter.getExcludes().add("displayName");
        return filter;
    }
}
