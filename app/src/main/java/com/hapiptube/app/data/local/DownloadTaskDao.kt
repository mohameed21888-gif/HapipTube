package com.hapiptube.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadTaskDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(task: DownloadTaskEntity): Long

    @Update
    suspend fun update(task: DownloadTaskEntity)

    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE status NOT IN ('Completed', 'Cancelled')")
    suspend fun getActive(): List<DownloadTaskEntity>

    /** Atomic: marks the task Cancelled only if it is still unfinished, so a concurrent worker write cannot race a stale copy over it. */
    @Query("UPDATE download_tasks SET status = 'Cancelled', errorCode = NULL, updatedAt = :now WHERE id = :id AND status NOT IN ('Completed', 'Cancelled')")
    suspend fun cancelIfActive(id: Long, now: Long): Int

    /** Atomic pause: only a task that is still waiting/running can be paused (the worker's next save() sees Paused and stops). */
    @Query("UPDATE download_tasks SET status = 'Paused', errorCode = NULL, updatedAt = :now WHERE id = :id AND status IN ('Queued', 'Resolving', 'Downloading', 'Retrying')")
    suspend fun pauseIfActive(id: Long, now: Long): Int

    @Query("SELECT * FROM download_tasks WHERE id = :id")
    suspend fun getById(id: Long): DownloadTaskEntity?

    /** Batch 1: an earlier task for the same link and kind that is still running or finished (used to warn about duplicates). */
    @Query("SELECT * FROM download_tasks WHERE sourceUrl = :url AND mediaType = :mediaType AND status NOT IN ('Cancelled', 'Failed') ORDER BY createdAt DESC LIMIT 1")
    suspend fun findExisting(url: String, mediaType: String): DownloadTaskEntity?

    /** Playlist items download one after another: how many items of the batch are being worked on right now (a Paused item also holds the chain until the user resumes it). */
    @Query("SELECT COUNT(*) FROM download_tasks WHERE batchId = :batchId AND status IN ('Resolving', 'Downloading', 'Verifying', 'Retrying', 'Paused')")
    suspend fun countRunningInBatch(batchId: String): Int

    @Query("SELECT * FROM download_tasks WHERE batchId = :batchId AND status = 'Queued' ORDER BY playlistIndex ASC, id ASC LIMIT 1")
    suspend fun nextQueuedInBatch(batchId: String): DownloadTaskEntity?

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE download_tasks SET thumbnailUrl = :url WHERE id = :id AND thumbnailUrl IS NULL")
    suspend fun setThumbnailIfMissing(id: Long, url: String)

    @Query("DELETE FROM download_tasks WHERE id IN (:ids)")
    suspend fun deleteMany(ids: List<Long>)

    @Query("UPDATE download_tasks SET title = :title, updatedAt = :now WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String, now: Long)

    @Query("DELETE FROM download_tasks WHERE status IN ('Cancelled', 'Failed')")
    suspend fun clearFinished()
}
