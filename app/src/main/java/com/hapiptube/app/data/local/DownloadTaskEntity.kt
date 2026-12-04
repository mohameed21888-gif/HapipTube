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
    /** Label of the quality actually being downloaded ("1080p", "720p60"); shown in the UI and in the file name. Added in DB v3. */
    val quality: String? = null,
    /** Which exact streams were chosen (see QualityPlanner.Plan.streamKey); lets a paused task continue the same bytes. Added in DB v3. */
    val streamKey: String? = null,
    /** A direct media file link found by the in-app browser (skips the extractors). Added in DB v4. */
    val directUrl: String? = null,
    /** Request headers for [directUrl] (Referer, User-Agent, Cookie) as a JSON object string. Added in DB v4. */
    val directHeaders: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    /** Picture shown in the lists (the source's thumbnail link). Filled by the worker after the link is read. Added in DB v5. */
    val thumbnailUrl: String? = null
)
