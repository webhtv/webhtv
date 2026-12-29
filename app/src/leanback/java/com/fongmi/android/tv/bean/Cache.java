package com.fongmi.android.tv.bean;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Cache {

    private final Map<String, List<Filter>> cache;

    private static class Loader {
        static volatile Cache INSTANCE = new Cache();
    }

    private static Cache get() {
        return Loader.INSTANCE;
    }

    public Cache() {
        cache = new HashMap<>();
    }

    public void put(Result result) {
        if (result == null) return;
        result.getTypes().forEach(type -> get().cache.put(type.getTypeId(), type.getFilters()));
    }

    /** 分类页自己 push 出来的筛选：按分类写回，下一次渲染筛选行和这次刷新都用它。 */
    public static void put(String typeId, List<Filter> filters) {
        if (typeId == null || filters == null) return;
        get().cache.put(typeId, filters);
    }

    public static List<Filter> get(Class type) {
        return get(type.getTypeId());
    }

    public static List<Filter> get(String typeId) {
        List<Filter> filters = get().cache.get(typeId);
        return filters == null ? Collections.emptyList() : filters;
    }

    public static boolean contains(String typeId) {
        return get().cache.containsKey(typeId);
    }

    public static List<Filter> copy(String typeId) {
        List<Filter> filters = get().cache.get(typeId);
        if (filters == null) return Collections.emptyList();
        return filters.stream().map(Filter::copy).toList();
    }

    public static Cache clear() {
        get().cache.clear();
        return get();
    }
}
