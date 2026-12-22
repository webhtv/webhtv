package com.fongmi.android.tv.db.dao;

import androidx.room.Dao;
import androidx.room.Query;

import com.fongmi.android.tv.bean.History;

import java.util.List;

@Dao
public abstract class HistoryDao extends BaseDao<History> {

    @Query("SELECT * FROM History")
    public abstract List<History> findAll();

    @Query("SELECT * FROM History WHERE cid = :cid ORDER BY createTime DESC")
    public abstract List<History> find(int cid);

    @Query("SELECT * FROM History WHERE cid = :cid")
    public abstract List<History> findAll(int cid);

    @Query("UPDATE History SET vodPic = :pic WHERE cid = :cid AND `key` = :key AND (vodPic IS NULL OR vodPic = '')")
    public abstract int updateVodPicIfEmpty(int cid, String key, String pic);

    @Query("UPDATE History SET vodPic = :pic WHERE cid = :cid AND `key` = :key AND (vodPic IS NULL OR vodPic = '' OR vodPic = :placeholder OR vodPic LIKE 'file://%')")
    public abstract int updateVodPicIfEmptyOrPlaceholder(int cid, String key, String pic, String placeholder);

    @Query("SELECT * FROM History WHERE cid = :cid AND `key` = :key")
    public abstract History find(int cid, String key);

    @Query("SELECT * FROM History WHERE cid = :cid AND vodName = :vodName ORDER BY createTime DESC")
    public abstract List<History> findByName(int cid, String vodName);

    @Query("SELECT * FROM History WHERE cid = :cid AND `key` LIKE :keyPrefix || '%' ORDER BY createTime DESC")
    public abstract List<History> findByKeyPrefix(int cid, String keyPrefix);

    /**
     * 按 siteKey 精确取该站点的历史，最新的在前。
     *
     * <p>为什么用 {@code substr} 而不是 {@code LIKE}：`key` 是
     * {@code siteKey@@@vodId@@@cid}，而 siteKey 可能含 {@code %} 或 {@code _}
     * （SQL LIKE 的通配符）。用 {@code LIKE} 会让 {@code csp_a} 误命中
     * {@code csp_ab}，也会让含 {@code %} 的 siteKey 命中整个表。
     * {@code substr} 是精确前缀比较，无通配语义。
     *
     * <p>前缀必须由调用方带上分隔符（{@code siteKey + "@@@"}），否则
     * {@code csp_a} 仍会命中 {@code csp_ab@@@...}。
     */
    @Query("SELECT * FROM History WHERE cid = :cid AND substr(`key`, 1, length(:keyPrefix)) = :keyPrefix ORDER BY createTime DESC LIMIT :limit")
    public abstract List<History> findBySiteKey(int cid, String keyPrefix, int limit);

    @Query("SELECT * FROM History WHERE cid = :cid AND tmdbId = :tmdbId AND tmdbId > 0 ORDER BY createTime DESC")
    public abstract List<History> findByTmdbId(int cid, int tmdbId);

    @Query("SELECT * FROM History WHERE cid = :cid AND tmdbId = :tmdbId AND LOWER(TRIM(mediaType)) = :mediaType AND tmdbId > 0 ORDER BY createTime DESC")
    public abstract List<History> findByTmdbIdentity(int cid, String mediaType, int tmdbId);

    @Query("SELECT * FROM History WHERE tmdbId = :tmdbId AND LOWER(TRIM(mediaType)) = :mediaType AND tmdbId > 0 ORDER BY createTime DESC")
    public abstract List<History> findByTmdbIdentity(String mediaType, int tmdbId);

    @Query("UPDATE History SET locked = :locked WHERE `key` = :key")
    public abstract int updateLocked(String key, boolean locked);

    @Query("UPDATE History SET locked = :locked WHERE tmdbId = :tmdbId AND tmdbId > 0 AND LOWER(TRIM(mediaType)) = :mediaType AND tmdbSeasonNumber = :season")
    public abstract int updateLockedByTmdb(int tmdbId, String mediaType, int season, boolean locked);

    /**
     * 整行写入历史时保留数据库里已有的锁定标记。
     *
     * <p>播放进度、备份合并、季快照恢复都是整行 upsert：调用方通常是新建的 History，
     * 不带旧值就会把用户手动锁定的条目悄悄写回未锁定。锁定状态只由用户在列表页切换，
     * 所以这里永远以库里已有的值为准。</p>
     */
    public void insertOrUpdatePreservingLock(History item) {
        History stale = find(item.getCid(), item.getKey());
        if (stale != null) item.setLocked(stale.isLocked());
        insertOrUpdate(item);
    }

    /** 批量版：备份恢复等整表写入逐条保留锁定标记。 */
    public void insertOrUpdatePreservingLock(List<History> items) {
        for (History item : items) insertOrUpdatePreservingLock(item);
    }

    @Query("DELETE FROM History WHERE cid = :cid AND `key` = :key")
    public abstract int delete(int cid, String key);

    @Query("DELETE FROM History WHERE cid = :cid AND `key` LIKE :keyPrefix || '%'")
    public abstract int deleteByKeyPrefix(int cid, String keyPrefix);

    @Query("DELETE FROM History WHERE cid = :cid")
    public abstract int delete(int cid);

    @Query("DELETE FROM History")
    public abstract int delete();
}
