package com.hapiptube.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Local-only record of a download task. No cloud sync (HapipTube_SKILL.md §5 — D-003).
 *
 * Status values mirror the state machine documented in HapipTube_INSTRUCTIONS.md's merged
 * risk register (Queued / Resolving / Downloading / Paused / WaitingForNetwork / Retrying /
 * Verifying / Completed / Failed / Cancelled) — kept as a plain String here on purpose so the
 * enum can evolve in Phase 4 without a destructive Room migration.
 */
@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val sourceUrl: String,
    val title: String?,
    val mediaType: String,       // "video" | "audio"
    val requestedQuality: String?,
    val status: String,
    val destinationUri: String?,
    val bytesTotal: Long?,
    val bytesDownloaded: Long,
    val retryCount: Int = 0,
    val errorCode: String? = null,
    /** Groups the tasks created from one playlist paste (null for a single video). Added in DB v2. */
    val batchId: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)
