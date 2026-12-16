package com.fongmi.android.tv.reader.source;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 整本缓存的进程内状态：谁在缓存、各自缓存到第几章、谁在同源队列里等着。
 *
 * <p>缓存跑在后台线程里，缓存按钮上的进度必须能在「切走 App / 息屏后回来」时依然显示当前位置，
 * 因此进度不能只存在 Activity 的成员变量里（页面重建就丢了）。</p>
 *
 * <p>并行度按<b>书源</b>控制：同一个书源同时只跑一个任务（同站点并发刷章节容易被限速甚至封 IP），
 * 后点的那本书不提示、也不反复重试，而是排到该书源队尾等前一本跑完；不同书源之间不限数量。</p>
 *
 * <p>所有正在跑的任务共用一条「阅读优先」的闸门：阅读侧正文请求在跑时，缓存线程在开下一章前一律让路。</p>
 */
public final class ReaderCacheSession {

    /** 这本书已经在队列里（正在缓存或排队中），调用方什么都不用做。 */
    public static final int STATE_EXISTS = 0;
    /** 已经开跑，调用方负责提交 worker。 */
    public static final int STATE_RUNNING = 1;
    /** 同一书源已有任务在跑，本书排在它后面，调用方不需要提交 worker。 */
    public static final int STATE_WAITING = 2;

    private static final class Item {
        String sourceId;
        int done;
        int total;
        boolean running;
        boolean stop;
    }

    private static final Map<String, Item> ITEMS = new LinkedHashMap<>();
    /** 后台缓存结束时留给界面的提示（已停止 / 中断原因），界面取走一次就清掉，避免反复弹。 */
    private static final List<String> NOTICES = new ArrayList<>();
    /** 正在进行的「阅读侧正文请求」数量：所有缓存任务每章之前都要让路给它。 */
    private static int readers;

    private ReaderCacheSession() {
    }

    /**
     * 把一本书加入缓存队列。
     *
     * <p>同一书源已经有任务在跑时不报错、不拒绝，只把这本书排到该源队尾（{@link #STATE_WAITING}），
     * 等前面那本结束后由 {@link ReaderCacheRunner} 自动接棒。</p>
     *
     * @return {@link #STATE_EXISTS}（已在队列中）、{@link #STATE_RUNNING}（可以立即开跑）、
     * {@link #STATE_WAITING}（同一书源在忙，排队等待）
     */
    public static synchronized int enqueue(String id, String sourceId, int count) {
        if (id == null || ITEMS.containsKey(id)) return STATE_EXISTS;
        String source = sourceId == null ? "" : sourceId;
        Item item = new Item();
        item.sourceId = source;
        item.total = Math.max(0, count);
        item.running = !sourceBusy(source);
        ITEMS.put(id, item);
        return item.running ? STATE_RUNNING : STATE_WAITING;
    }

    private static boolean sourceBusy(String source) {
        for (Item item : ITEMS.values()) {
            if (item.running && item.sourceId != null && item.sourceId.equals(source)) return true;
        }
        return false;
    }

    /**
     * 取走同源队首的等待任务并标记为运行中；返回 null 表示该源没有排队的了。
     * 调用方负责把返回的书 id 提交给 worker。
     */
    public static synchronized String promote(String sourceId) {
        String source = sourceId == null ? "" : sourceId;
        for (Map.Entry<String, Item> entry : ITEMS.entrySet()) {
            Item item = entry.getValue();
            if (!item.running && !item.stop && item.sourceId != null && item.sourceId.equals(source)) {
                item.running = true;
                return entry.getKey();
            }
        }
        return null;
    }

    public static synchronized void update(String id, int finished, int count) {
        Item item = ITEMS.get(id);
        if (item == null) return;
        item.done = Math.max(0, finished);
        item.total = Math.max(0, count);
    }

    /** 结束这本书的任务（无论成功、失败还是被停止）。 */
    public static synchronized void finish(String id) {
        ITEMS.remove(id);
        ReaderCacheSession.class.notifyAll();
    }

    /** 这本书所属的书源；任务已被移除时返回 null。 */
    public static synchronized String sourceId(String id) {
        Item item = ITEMS.get(id);
        return item == null ? null : item.sourceId;
    }

    /** 队列里所有书 id（运行中 + 排队中），界面用它逐行刷新。 */
    public static synchronized List<String> bookIds() {
        return new ArrayList<>(ITEMS.keySet());
    }

    public static synchronized List<String> runningBookIds() {
        List<String> ids = new ArrayList<>();
        for (Map.Entry<String, Item> entry : ITEMS.entrySet()) {
            if (entry.getValue().running) ids.add(entry.getKey());
        }
        return ids;
    }

    public static synchronized boolean hasTasks() {
        return !ITEMS.isEmpty();
    }

    public static synchronized boolean isRunning(String id) {
        Item item = id == null ? null : ITEMS.get(id);
        return item != null && item.running;
    }

    /** 排队中：同源前面还有任务在跑，这本书还没开始。 */
    public static synchronized boolean isQueued(String id) {
        Item item = id == null ? null : ITEMS.get(id);
        return item != null && !item.running;
    }

    public static synchronized int done(String id) {
        Item item = ITEMS.get(id);
        return item == null ? 0 : item.done;
    }

    public static synchronized int total(String id) {
        Item item = ITEMS.get(id);
        return item == null ? 0 : item.total;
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

    /**
     * 停止：运行中的任务把当前这一章缓存完就停；还在排队的直接撤掉，不占队列。
     */
    public static synchronized void requestStop(String id) {
        Item item = ITEMS.get(id);
        if (item == null) return;
        if (!item.running) {
            ITEMS.remove(id);
        } else {
            item.stop = true;
        }
        ReaderCacheSession.class.notifyAll();
    }

    public static synchronized boolean stopRequested(String id) {
        Item item = ITEMS.get(id);
        return item != null && item.stop;
    }

    /** 后台缓存结束（被停止 / 连续无进展放弃）时留一句话给界面，界面回到前台后提示一次。 */
    public static synchronized void addNotice(String message) {
        if (message == null || message.isEmpty()) return;
        NOTICES.add(message);
        // 用户可能一直不在书架页，别让提示无限堆积
        while (NOTICES.size() > 8) NOTICES.remove(0);
    }

    /** 取走所有待提示的消息，取一次即清。 */
    public static synchronized List<String> drainNotices() {
        if (NOTICES.isEmpty()) return new ArrayList<>();
        List<String> list = new ArrayList<>(NOTICES);
        NOTICES.clear();
        return list;
    }

    /**
     * 缓存线程的开章闸门：等阅读请求全部结束再动手；返回 false 表示不要继续缓存
     * （用户要求停止，或这个任务已被别处结束）。
     */
    public static synchronized boolean awaitReaderIdle(String id) {
        while (true) {
            Item item = ITEMS.get(id);
            if (item == null || !item.running || item.stop) return false;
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
