package com.fongmi.android.tv.reader.source;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 整本缓存的跨界面进度。
 *
 * 缓存跑在后台线程里，缓存按钮上的进度必须能在「切走 App / 息屏后回来」时
 * 依然显示当前位置，因此进度不能只存在 Activity 的成员变量里（页面重建就丢了），
 * 这里用进程内的静态状态记录「哪些书正在缓存、各自缓存到第几章」。
 *
 * 支持多本并行，但并行度按「书源」控制：同一个书源同时只跑一个缓存任务（避免同站点并发被限速/封 IP），
 * 不同书源之间不限数量，各占一条线程。
 * 所有任务共用一条「阅读优先」的闸门：阅读侧正文请求在跑时，缓存线程在开下一章之前一律让路。
 */
public final class ReaderCacheSession {

    private static final Map<String, Task> TASKS = new LinkedHashMap<>();
    /** 正在进行的「阅读侧正文请求」数量：所有缓存任务每章之前都要让路给它。 */
    private static int readers;

    private static final class Task {
        String sourceId;
        int done;
        int total;
        boolean stop;
    }

    private ReaderCacheSession() {
    }

    /**
     * 起一个整本缓存任务。
     *
     * <p>并行规则按「书源」来：同一个书源同时只允许一个缓存任务——同一个站点上并发刷章节很容易被限速甚至封 IP；
     * 不同书源之间没有数量限制，各占一条线程，互不排队。<p>
     *
     * @return false 表示这本书已在缓存，或它所属的书源已经有一个缓存任务在跑。
     */
    public static synchronized boolean start(String id, String sourceId, int count) {
        if (id == null || TASKS.containsKey(id)) return false;
        String source = sourceId == null ? "" : sourceId;
        for (Task task : TASKS.values()) {
            if (task.sourceId != null && task.sourceId.equals(source)) return false;
        }
        Task task = new Task();
        task.sourceId = source;
        task.total = Math.max(0, count);
        TASKS.put(id, task);
        return true;
    }

    public static synchronized void update(String id, int finished, int count) {
        Task task = TASKS.get(id);
        if (task == null) return;
        task.done = Math.max(0, finished);
        task.total = Math.max(0, count);
    }

    public static synchronized void finish(String id) {
        TASKS.remove(id);
        ReaderCacheSession.class.notifyAll();
    }

    public static synchronized List<String> runningBookIds() {
        return new ArrayList<>(TASKS.keySet());
    }

    public static synchronized boolean isRunning() {
        return !TASKS.isEmpty();
    }

    public static synchronized boolean isRunning(String id) {
        return id != null && TASKS.containsKey(id);
    }

    public static synchronized int done(String id) {
        Task task = TASKS.get(id);
        return task == null ? 0 : task.done;
    }

    public static synchronized int total(String id) {
        Task task = TASKS.get(id);
        return task == null ? 0 : task.total;
    }

    /**
     * 阅读侧正文请求开始/结束。
     *
     * 缓存循环和阅读走的是两条线程，代码里没有共同锁，真正会被抢的是同一个 OkHttp 连接池和同一个书源站点：
     * 缓存会一章接一章不停地发请求，阅读请求挤在同一通道里就会排队甚至超时，表现成「一缓存就没法看别的书」。
     * 所以让缓存主动避让：每个请求边界上打标记，缓存线程在开下一章前等阅读请求全部落地。
     */
    public static synchronized void beginRead() {
        readers++;
    }

    public static synchronized void endRead() {
        if (readers > 0) readers--;
        if (readers == 0) ReaderCacheSession.class.notifyAll();
    }

    /** 用户点了某本书的缓存按钮：那本书把当前这一章缓存完就停。 */
    public static synchronized void requestStop(String id) {
        Task task = TASKS.get(id);
        if (task == null) return;
        task.stop = true;
        ReaderCacheSession.class.notifyAll();
    }

    public static synchronized boolean stopRequested(String id) {
        Task task = TASKS.get(id);
        return task != null && task.stop;
    }

    /**
     * 缓存线程的开章闸门：等阅读请求全部结束再动手；返回 false 表示不要继续缓存
     * （用户要求停止，或这个任务已被别处结束）。
     */
    public static synchronized boolean awaitReaderIdle(String id) {
        while (true) {
            Task task = TASKS.get(id);
            if (task == null || task.stop) return false;
            if (readers <= 0) return true;
            try {
                ReaderCacheSession.class.wait(200L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }
}
