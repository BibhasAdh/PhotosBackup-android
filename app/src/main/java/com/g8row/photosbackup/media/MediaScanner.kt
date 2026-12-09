package com.g8row.photosbackup.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.g8row.photosbackup.data.BackupSettings
import com.g8row.photosbackup.data.MediaFilter
import com.g8row.photosbackup.gpmc.UploadSource
import java.io.FileNotFoundException
import java.io.InputStream

class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val size: Long,
    val modifiedSeconds: Long,
    val takenMillis: Long,
    val isVideo: Boolean,
    val bucketId: Long,
    val bucketName: String,
) {
    /** When the photo was taken, falling back to the file's modification time. */
    val timestampMillis: Long get() = if (takenMillis > 0) takenMillis else modifiedSeconds * 1000
    val timestampSeconds: Long get() = timestampMillis / 1000
}

class MediaFolder(val id: Long, val name: String, val count: Int)

object MediaScanner {
    private val PROJECTION = arrayOf(
        "_id", "_display_name", "_size", "date_modified", "datetaken", "bucket_id", "bucket_display_name",
    )

    private fun query(context: Context, isVideo: Boolean): List<MediaItem> {
        val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val items = ArrayList<MediaItem>()
        context.contentResolver.query(base, PROJECTION, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                items += MediaItem(
                    id = id,
                    uri = ContentUris.withAppendedId(base, id),
                    name = c.getString(1) ?: "media-$id",
                    size = c.getLong(2),
                    modifiedSeconds = c.getLong(3),
                    takenMillis = c.getLong(4),
                    isVideo = isVideo,
                    bucketId = c.getLong(5),
                    bucketName = c.getString(6) ?: "Unknown",
                )
            }
        }
        return items
    }

    /** Every image and video on the device that the [filter] allows. */
    fun all(context: Context, filter: MediaFilter = MediaFilter.ALL): List<MediaItem> {
        val result = ArrayList<MediaItem>()
        if (filter != MediaFilter.VIDEOS) result += query(context, isVideo = false)
        if (filter != MediaFilter.PHOTOS) result += query(context, isVideo = true)
        return result
    }

    fun folders(context: Context): List<MediaFolder> =
        all(context).groupBy { it.bucketId }
            .map { (id, items) -> MediaFolder(id, items.first().bucketName, items.size) }
            .sortedBy { it.name.lowercase() }

    /** Items that match the folder, media type and cutoff-date settings. */
    fun eligible(context: Context, settings: BackupSettings): List<MediaItem> {
        val cutoff = settings.cutoff
        return all(context, settings.mediaFilter).filter { item ->
            (settings.selectedBuckets.isEmpty() || item.bucketId in settings.selectedBuckets) &&
                (cutoff == null || item.timestampMillis >= cutoff)
        }
    }

    /** Eligible items that are new or changed since they were last backed up, newest first. */
    fun pending(context: Context, settings: BackupSettings, done: Map<Long, Long>): List<MediaItem> =
        eligible(context, settings)
            .filter { done[it.id] != it.modifiedSeconds }
            .sortedByDescending { it.timestampMillis }

    /**
     * Opens the original bytes. On Android 10+ photo EXIF location is redacted
     * unless the original is explicitly requested, and the permission to do so
     * (ACCESS_MEDIA_LOCATION) may have been denied, in which case the redacted
     * stream is the best available.
     */
    fun source(context: Context, item: MediaItem): UploadSource {
        val resolver: ContentResolver = context.contentResolver
        val open: () -> InputStream = {
            val original = if (!item.isVideo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    MediaStore.setRequireOriginal(item.uri)
                } catch (_: Exception) {
                    item.uri
                }
            } else {
                item.uri
            }
            try {
                resolver.openInputStream(original)
            } catch (_: SecurityException) {
                resolver.openInputStream(item.uri)
            } ?: throw FileNotFoundException("${item.name} is no longer available")
        }
        return UploadSource(item.size, open)
    }
}
