package com.fongmi.android.tv.reader.source;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 进程内搜索会话。
 *
 * 行为按 Legado SearchModel：启用源并发搜索，哪个源先返回就先刷新；同书名 + 同作者合并，
 * 角标显示来源数，来源多的排前面。搜索只跑第一页，没有“加载更多”，停止后保留已有结果。
 * 结果缓存在进程内，退出找书页再回来不会重搜。
 */
public final class LegadoSearchSession {

    public interface Listener {
        void onSearchChanged(Snapshot snapshot);
    }

    private static final LegadoSearchSession INSTANCE = new LegadoSearchSession();
    private static final int THREADS = 24;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Object lock = new Object();

    private volatile Snapshot snapshot = Snapshot.empty();
    private volatile int generation;
    private volatile ExecutorService pool;
    private volatile List<Future<?>> futures = new ArrayList<>();
    private volatile Set<String> selectedSourceIds = new HashSet<>();
    private volatile long lastCacheSaveAt;

    private LegadoSearchSession() {
        // 上一次搜索结果持久化在磁盘：换源/找书页直接用，不必每次重启都重新搜。
        try {
            Snapshot cached = LegadoSearchCache.load();
            if (cached != null) {
                snapshot = cached;
                // matches() 用实例上的书源集合判断“同一关键词同一批源”，复原时一并对齐
                selectedSourceIds = new HashSet<>(cached.selectedSourceIds);
            }
        } catch (Throwable ignore) {
        }
    }

    public static LegadoSearchSession get() {
        return INSTANCE;
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    /** 浏览列表的单本书也包成 Group，列表/详情共用一套点击逻辑。 */
    public static Group groupOf(LegadoBookService.BookItem item) {
        String name = item == null ? "" : clean(item.name);
        String author = item == null ? "" : clean(item.author);
        Group group = new Group(name + "\n" + author, name, author);
        if (item != null) group.add(item);
        return group;
    }

    public Group findGroup(String key) {
        Snapshot s = snapshot;
        if (s == null || TextUtils.isEmpty(key)) return null;
        synchronized (lock) {
            return s.groupsByKey.get(key);
        }
    }

    public Group findGroup(String name, String author) {
        Snapshot s = snapshot;
        if (s == null) return null;
        String key = clean(name) + "\n" + clean(author);
        synchronized (lock) {
            Group group = s.groupsByKey.get(key);
            if (group != null) return group;
            for (Group g : s.groups) {
                if (clean(name).equals(g.name)) return g;
            }
            return null;
        }
    }

    /**
     * 换源是否可以直接用已有结果（含上次启动前落盘的结果）。
     * 条件只有一条：这次要搜的关键词和已有结果的关键词一致，且确实找到了书。
     */
    public boolean reusable(String query) {
        Snapshot s = snapshot;
        if (s == null || s.groups.isEmpty()) return false;
        String q = clean(query);
        if (TextUtils.isEmpty(q)) return false;
        return q.equals(clean(s.query));
    }

    public boolean hasAnyGroup() {
        Snapshot s = snapshot;
        return s != null && !s.groups.isEmpty();
    }

    /** 同一关键词、同一批书源且已有结果时直接复用，不再发请求。 */
    public boolean matches(String query, Set<String> sourceIds) {
        Snapshot s = snapshot;
        if (s == null || TextUtils.isEmpty(query) || !query.equals(s.query)) return false;
        return selectedSourceIds.equals(sourceIds == null ? new HashSet<>() : sourceIds);
    }

    public void search(String query, List<LegadoSource> sources) {
        if (TextUtils.isEmpty(query)) return;
        List<LegadoSource> usable = sources == null ? new ArrayList<>() : new ArrayList<>(sources);
        Set<String> ids = new HashSet<>();
        for (LegadoSource source : usable) if (source != null) ids.add(source.id());
        stopInternal(false);
        int gen = ++generation;
        selectedSourceIds = ids;
        // 新的搜索就替换掉上一次的磁盘缓存，不留两套互相矛盾的结果。
        LegadoSearchCache.clear();

        Snapshot state = new Snapshot();
        state.query = query;
        state.running = true;
        state.selectedSourceIds = new HashSet<>(ids);
        state.total = usable.size();
        snapshot = state;
        publish();

        if (usable.isEmpty()) {
            state.running = false;
            state.finished = true;
            snapshot = state;
            publish();
            return;
        }

        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        pool = executor;
        List<Future<?>> running = new ArrayList<>();
        futures = running;
        List<LegadoSource> finalSources = usable;
        new Thread(() -> runSearch(gen, query, finalSources, executor, running), "legado-search").start();
    }

    public void stop() {
        stopInternal(true);
    }

    private void stopInternal(boolean publish) {
        generation++;
        ExecutorService executor = pool;
        pool = null;
        if (executor != null) executor.shutdownNow();
        List<Future<?>> running = futures;
        futures = new ArrayList<>();
        for (Future<?> future : running) {
            if (future != null) future.cancel(true);
        }
        Snapshot s = snapshot;
        if (s != null && s.running) {
            s.running = false;
            s.stopped = true;
            snapshot = s;
            if (publish) publish();
            // 停止后保留已有结果，换源下一次直接能用
            LegadoSearchCache.save(s);
        }
    }

    private void runSearch(int gen, String query, List<LegadoSource> sources,
                           ExecutorService executor, List<Future<?>> running) {
        ExecutorCompletionService<SourceResult> completion = new ExecutorCompletionService<>(executor);
        int skipped = 0;
        for (LegadoSource source : sources) {
            if (gen != generation) break;
            if (source == null || TextUtils.isEmpty(source.searchUrl)) {
                skipped++;
                continue;
            }
            running.add(completion.submit(() -> {
                try {
                    return new SourceResult(source, LegadoBookService.search(source, query, 1), null);
                } catch (Throwable e) {
                    return new SourceResult(source, new ArrayList<>(), e);
                }
            }));
        }
        Snapshot s = snapshot;
        s.skipped = skipped;
        snapshot = s;

        int done = 0;
        int failed = 0;
        List<Future<?>> submitted = new ArrayList<>(running);
        while (done < submitted.size()) {
            if (gen != generation) return;
            Future<SourceResult> future;
            try {
                future = completion.poll(1, TimeUnit.SECONDS);
            } catch (Throwable e) {
                break;
            }
            if (future == null) continue;
            done++;
            SourceResult result = null;
            try {
                result = future.get();
            } catch (Throwable e) {
                failed++;
            }
            if (result == null) continue;
            if (result.error != null) {
                failed++;
                LegadoTrace.fail("search-source", result.source, null, result.error);
            }
            merge(query, result.items);
            Snapshot now = snapshot;
            now.completed = done;
            now.failed = failed;
            snapshot = now;
            publish();
        }
        if (gen != generation) return;
        Snapshot doneState = snapshot;
        doneState.running = false;
        doneState.finished = true;
        snapshot = doneState;
        executor.shutdown();
        publish();
        LegadoSearchCache.save(doneState);
    }

    private void merge(String query, List<LegadoBookService.BookItem> items) {
        if (items == null || items.isEmpty()) return;
        synchronized (lock) {
            Snapshot s = snapshot;
            for (LegadoBookService.BookItem item : items) {
                if (item == null || TextUtils.isEmpty(item.name) || TextUtils.isEmpty(item.bookUrl)) continue;
                String name = clean(item.name);
                String author = clean(item.author);
                String key = name + "\n" + author;
                Group group = s.groupsByKey.get(key);
                if (group == null) {
                    group = new Group(key, name, author);
                    s.groupsByKey.put(key, group);
                    s.groups.add(group);
                }
                group.add(item);
            }
            sort(s.groups, query);
            s.groups = new ArrayList<>(s.groups);
            snapshot = s;
        }
        scheduleCacheSave();
    }

    /** 边搜边落盘：保证进程被杀也有结果；节流成最多 1.5 秒一次，收尾时再强制写一次。 */
    private void scheduleCacheSave() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastCacheSaveAt < 1500L) return;
        lastCacheSaveAt = now;
        LegadoSearchCache.save(snapshot);
    }

    private static String clean(String value) {
        return value == null ? "" : value.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
    }

    private static void sort(List<Group> groups, String query) {
        String q = clean(query);
        Collections.sort(groups, (a, b) -> {
            int ra = a.rank(q), rb = b.rank(q);
            if (ra != rb) return Integer.compare(ra, rb);
            int c = Integer.compare(b.sourceCount(), a.sourceCount());
            if (c != 0) return c;
            return a.name.compareTo(b.name);
        });
    }

    private void publish() {
        Snapshot s = snapshot();
        main.post(() -> {
            for (Listener listener : listeners) {
                try {
                    listener.onSearchChanged(s);
                } catch (Throwable ignore) {
                }
            }
        });
    }

    private static final class SourceResult {
        final LegadoSource source;
        final List<LegadoBookService.BookItem> items;
        final Throwable error;

        SourceResult(LegadoSource source, List<LegadoBookService.BookItem> items, Throwable error) {
            this.source = source;
            this.items = items == null ? new ArrayList<>() : items;
            this.error = error;
        }
    }

    /** 复原磁盘缓存的空快照骨架；内容由调用方逐个 Group 填回去。 */
    static Snapshot restored(String query) {
        Snapshot snapshot = new Snapshot();
        snapshot.query = clean(query);
        return snapshot;
    }

    public static final class Group {
        public final String key;
        public final String name;
        public final String author;
        private final List<LegadoBookService.BookItem> sources = new ArrayList<>();
        private final Map<String, LegadoBookService.BookItem> bySource = new LinkedHashMap<>();

        Group(String key, String name, String author) {
            this.key = key;
            this.name = name;
            this.author = author;
        }

        /** 从磁盘缓存复原的结果：同名同源直接覆盖，不去重逻辑以外再做匹配。 */
        void restoredAdd(LegadoBookService.BookItem item) {
            if (item == null) return;
            add(item);
        }

        void add(LegadoBookService.BookItem item) {
            synchronized (this) {
                if (bySource.containsKey(item.sourceId)) return;
                bySource.put(item.sourceId, item);
                sources.add(item);
            }
        }

        public List<LegadoBookService.BookItem> sources() {
            synchronized (this) {
                return new ArrayList<>(sources);
            }
        }

        public LegadoBookService.BookItem primary() {
            synchronized (this) {
                return sources.isEmpty() ? null : sources.get(0);
            }
        }

        public int sourceCount() {
            synchronized (this) {
                return sources.size();
            }
        }

        int rank(String query) {
            if (query.isEmpty()) return 2;
            if (name.equals(query) || author.equals(query)) return 0;
            if (name.contains(query) || author.contains(query)) return 1;
            return 2;
        }
    }

    public static final class Snapshot {
        public String query = "";
        public boolean running;
        public boolean finished;
        public boolean stopped;
        public int total;
        public int completed;
        public int failed;
        public int skipped;
        public List<Group> groups = new ArrayList<>();
        public Set<String> selectedSourceIds = new HashSet<>();
        private Map<String, Group> groupsByKey = new LinkedHashMap<>();

        static Snapshot empty() {
            return new Snapshot();
        }

        /** 复原缓存时按分组名/作者重建一个可继续合并的 Group。 */
        Group restoredGroup(String name, String author) {
            String cleanName = clean(name);
            String cleanAuthor = clean(author);
            String key = cleanName + "\n" + cleanAuthor;
            Group group = groupsByKey.get(key);
            if (group == null) {
                group = new Group(key, cleanName, cleanAuthor);
                groupsByKey.put(key, group);
                groups.add(group);
            }
            return group;
        }

        public List<Group> groups() {
            return new ArrayList<>(groups);
        }

        public int bookCount() {
            int count = 0;
            for (Group group : groups) count += group.sourceCount();
            return count;
        }
    }
}
