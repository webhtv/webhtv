package com.fongmi.android.tv.db.dao;

import androidx.room.Dao;
import androidx.room.Query;

import com.fongmi.android.tv.bean.Keep;

import java.util.List;

@Dao
public abstract class KeepDao extends BaseDao<Keep> {

    @Query("SELECT * FROM Keep")
    public abstract List<Keep> findAll();

    @Query("SELECT * FROM Keep WHERE type = 0 ORDER BY createTime DESC")
    public abstract List<Keep> getVod();

    @Query("SELECT * FROM Keep WHERE type = 1 ORDER BY createTime DESC")
    public abstract List<Keep> getLive();

    @Query("SELECT * FROM Keep WHERE type = 0 AND cid = :cid AND `key` = :key")
    public abstract Keep find(int cid, String key);

    @Query("SELECT * FROM Keep WHERE type = 1 AND `key` = :key")
    public abstract Keep find(String key);

    /** 收藏整行写入时保留已有锁定标记，理由同 HistoryDao。 */
    public void insertOrUpdatePreservingLock(Keep item) {
        Keep stale = find(item.getCid(), item.getKey());
        if (stale != null) item.setLocked(stale.isLocked());
        insertOrUpdate(item);
    }

    /** 批量版：备份恢复等整表写入逐条保留锁定标记。 */
    public void insertOrUpdatePreservingLock(List<Keep> items) {
        for (Keep item : items) insertOrUpdatePreservingLock(item);
    }

    @Query("DELETE FROM Keep WHERE type = 1 AND `key` = :key")
    public abstract void delete(String key);

    @Query("DELETE FROM Keep WHERE type = 0 AND cid = :cid AND `key` = :key")
    public abstract void delete(int cid, String key);

    @Query("DELETE FROM Keep WHERE type = 0 AND cid = :cid")
    public abstract void delete(int cid);

    @Query("DELETE FROM Keep WHERE type = 0")
    public abstract void delete();

    @Query("DELETE FROM Keep")
    public abstract void deleteAll();
}
