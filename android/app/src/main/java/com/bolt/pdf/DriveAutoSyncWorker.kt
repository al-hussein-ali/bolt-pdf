package com.bolt.pdf

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.pdf_core.PageRotation
import uniffi.pdf_core.PdfEngine
import uniffi.pdf_core.ReadingProgress
import java.io.File
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Process-wide singleton holding the single PdfEngine (and its single rusqlite connection)
 * so UI ViewModel and background WorkManager never open competing SQLite connections.
 */
object BoltEngineHolder {
    @Volatile
    private var instance: PdfEngine? = null

    @Volatile
    var activeReadingFileHash: String? = null

    @Synchronized
    fun getOrCreate(context: Context): PdfEngine {
        instance?.let { return it }
        NativeZeroCopy
        val appCtx = context.applicationContext
        val newDb = File(appCtx.filesDir, "bolt_pdf.db")
        val oldDb = File(appCtx.filesDir, "velocity_pdf.db")
        if (!newDb.exists() && oldDb.exists()) {
            oldDb.renameTo(newDb)
            for (suffix in listOf("-wal", "-shm")) {
                val oldSide = File(appCtx.filesDir, "velocity_pdf.db$suffix")
                val newSide = File(appCtx.filesDir, "bolt_pdf.db$suffix")
                if (oldSide.exists() && !newSide.exists()) {
                    oldSide.renameTo(newSide)
                }
            }
        }
        val dbPath = newDb.absolutePath
        val pdfiumDir = appCtx.applicationInfo.nativeLibraryDir
        return PdfEngine(dbPath, pdfiumDir).also { instance = it }
    }
}

data class DriveAutoSyncSettings(
    val autoUploadEnabled: Boolean = false,
    val uploadHour: Int = 23,
    val uploadMinute: Int = 0,
    val wifiOnly: Boolean = true,
    val keepOldVersions: Boolean = true,
    val autoSyncEnabled: Boolean = false,
)

object DriveAutoSyncPrefs {
    private const val PREFS_NAME = "velocity_pdf_prefs"
    private const val KEY_AUTO_UPLOAD = "drive_auto_upload_enabled"
    private const val KEY_UPLOAD_HOUR = "drive_auto_upload_hour"
    private const val KEY_UPLOAD_MINUTE = "drive_auto_upload_minute"
    private const val KEY_WIFI_ONLY = "drive_auto_upload_wifi_only"
    private const val KEY_KEEP_OLD = "drive_auto_upload_keep_old_versions"
    private const val KEY_AUTO_SYNC = "drive_auto_sync_enabled"

    fun load(context: Context): DriveAutoSyncSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return DriveAutoSyncSettings(
            autoUploadEnabled = prefs.getBoolean(KEY_AUTO_UPLOAD, false),
            uploadHour = prefs.getInt(KEY_UPLOAD_HOUR, 23).coerceIn(0, 23),
            uploadMinute = prefs.getInt(KEY_UPLOAD_MINUTE, 0).coerceIn(0, 59),
            wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, true),
            keepOldVersions = prefs.getBoolean(KEY_KEEP_OLD, true),
            autoSyncEnabled = prefs.getBoolean(KEY_AUTO_SYNC, false),
        )
    }

    fun save(context: Context, settings: DriveAutoSyncSettings) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_UPLOAD, settings.autoUploadEnabled)
            .putInt(KEY_UPLOAD_HOUR, settings.uploadHour.coerceIn(0, 23))
            .putInt(KEY_UPLOAD_MINUTE, settings.uploadMinute.coerceIn(0, 59))
            .putBoolean(KEY_WIFI_ONLY, settings.wifiOnly)
            .putBoolean(KEY_KEEP_OLD, settings.keepOldVersions)
            .putBoolean(KEY_AUTO_SYNC, settings.autoSyncEnabled)
            .apply()
    }
}

object DriveAutoSyncScheduler {
    private const val WORK_NAME = "bolt_drive_auto_sync"

    fun scheduleOrCancel(context: Context) {
        val appContext = context.applicationContext
        val workManager = WorkManager.getInstance(appContext)
        val settings = DriveAutoSyncPrefs.load(appContext)
        val isSignedIn = GoogleDriveSyncManager(appContext).getLastSignedInEmail() != null

        if (!isSignedIn || (!settings.autoUploadEnabled && !settings.autoSyncEnabled)) {
            workManager.cancelUniqueWork(WORK_NAME)
            return
        }

        val initialDelayMs = computeInitialDelayMs(settings.uploadHour, settings.uploadMinute)
        val networkType = if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<DriveAutoSyncWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .build()

        workManager.enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    private fun computeInitialDelayMs(targetHour: Int, targetMinute: Int): Long {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, targetHour)
            set(Calendar.MINUTE, targetMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now.timeInMillis) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return (target.timeInMillis - now.timeInMillis).coerceAtLeast(60_000L)
    }
}

internal object DriveSyncNotificationHelper {
    private const val CHANNEL_ID = "bolt_drive_sync"
    private const val PROGRESS_NOTIFICATION_ID = 4102
    private const val DONE_NOTIFICATION_ID = 4103

    private fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Google Drive Sync",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows progress and completion while PDFs sync or upload"
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    fun showProgress(context: Context, title: String, content: String, progress: Int = -1, max: Int = 0) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        if (progress >= 0 && max > 0) {
            builder.setProgress(max, progress.coerceIn(0, max), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        runCatching {
            NotificationManagerCompat.from(context).notify(PROGRESS_NOTIFICATION_ID, builder.build())
        }
    }

    fun showComplete(context: Context, title: String, content: String) {
        dismiss(context)
        if (!canNotify(context)) return
        ensureChannel(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title)
            .setContentText(content)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
        runCatching {
            NotificationManagerCompat.from(context).notify(DONE_NOTIFICATION_ID, builder.build())
        }
    }

    fun dismiss(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(PROGRESS_NOTIFICATION_ID)
        }
    }
}

class DriveAutoSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val settings = DriveAutoSyncPrefs.load(applicationContext)
        if (!settings.autoUploadEnabled && !settings.autoSyncEnabled) {
            return@withContext Result.success()
        }

        val syncManager = GoogleDriveSyncManager(applicationContext)
        if (syncManager.getLastSignedInEmail() == null) {
            return@withContext Result.success()
        }
        if (!syncManager.isOnline()) {
            return@withContext Result.retry()
        }

        return@withContext try {
            DriveSyncNotificationHelper.showProgress(
                context = applicationContext,
                title = "Google Drive Sync",
                content = "Checking Google Drive…"
            )
            val engine = BoltEngineHolder.getOrCreate(applicationContext)
            val token = syncManager.fetchAccessToken()
            val (manifestId, remoteItems) = syncManager.loadManifest(token)
            val manifestMap = remoteItems.associateBy { it.fileHash }.toMutableMap()
            var manifestChanged = false

            val localRows = engine.getRecentFiles(200u)
            val localByHash = localRows.associateBy { it.fileHash }
            var uploadedCount = 0
            var downloadedCount = 0

            // 1. Always upload/push BEFORE fetching so newer local progress is never overwritten
            if (settings.autoUploadEnabled && localRows.isNotEmpty()) {
                val totalUpload = localRows.size
                localRows.forEachIndexed { idx, row ->
                    DriveSyncNotificationHelper.showProgress(
                        context = applicationContext,
                        title = "Uploading to Google Drive",
                        content = "${row.displayName} (${idx + 1}/$totalUpload)",
                        progress = idx,
                        max = totalUpload
                    )
                    val (resolvedFile, isTemp) = resolveLocalFile(row) ?: return@forEachIndexed
                    try {
                        val existingRemote = manifestMap[row.fileHash]
                        val driveId = existingRemote?.driveFileId?.takeIf { it.isNotBlank() }
                            ?: syncManager.findAppDataFileByHash(token, row.fileHash)
                            ?: run {
                                val quota = runCatching { syncManager.getRemainingStorageBytes(token) }.getOrNull()
                                if (quota != null && quota < resolvedFile.length()) {
                                    return@run null
                                }
                                syncManager.ensurePdfUploaded(
                                    accessToken = token,
                                    fileHash = row.fileHash,
                                    displayName = row.displayName,
                                    localFile = resolvedFile
                                ).also { uploadedCount++ }
                            } ?: return@forEachIndexed

                        if (!settings.keepOldVersions) {
                            val olderSameName = manifestMap.values.filter { old ->
                                old.displayName == row.displayName &&
                                    old.fileHash != row.fileHash &&
                                    old.lastOpenedUnix < row.lastOpenedUnix
                            }
                            for (old in olderSameName) {
                                old.driveFileId.takeIf { it.isNotBlank() }?.let { oldId ->
                                    runCatching { syncManager.deleteAppDataFile(token, oldId) }
                                }
                                manifestMap.remove(old.fileHash)
                                manifestChanged = true
                            }
                        }

                        if (existingRemote == null || row.lastOpenedUnix >= existingRemote.lastOpenedUnix) {
                            manifestMap[row.fileHash] = DriveManifestItem(
                                fileHash = row.fileHash,
                                displayName = row.displayName,
                                lastPageIndex = row.lastPageIndex.toInt(),
                                totalPages = row.totalPages.toInt(),
                                pageOffsetFraction = row.pageOffsetFraction,
                                zoomScale = row.zoomScale,
                                panOffsetXFraction = row.panOffsetXFraction,
                                manualRotation = row.manualRotation.name,
                                darkModeEnabled = row.darkModeEnabled,
                                lastOpenedUnix = row.lastOpenedUnix,
                                isFavorite = existingRemote?.isFavorite ?: false,
                                inRecent = true,
                                driveFileId = driveId,
                                fileSizeBytes = resolvedFile.length()
                            )
                            manifestChanged = true
                        }
                    } finally {
                        if (isTemp) {
                            runCatching { resolvedFile.delete() }
                        }
                    }
                }
                if (manifestChanged) {
                    syncManager.saveManifest(token, manifestId, manifestMap.values.toList())
                }
            }

            // 2. Auto-sync (fetch from Drive) after upload completes
            if (settings.autoSyncEnabled) {
                val remoteValues = manifestMap.values.toList()
                remoteValues.forEachIndexed { idx, remote ->
                    DriveSyncNotificationHelper.showProgress(
                        context = applicationContext,
                        title = "Syncing from Google Drive",
                        content = "${remote.displayName} (${idx + 1}/${remoteValues.size})",
                        progress = idx,
                        max = remoteValues.size
                    )
                    // Never overwrite the book the user is currently reading
                    if (remote.fileHash == BoltEngineHolder.activeReadingFileHash) return@forEachIndexed

                    val local = localByHash[remote.fileHash]
                    if (local == null) {
                        val driveId = remote.driveFileId.takeIf { it.isNotBlank() }
                            ?: syncManager.findAppDataFileByHash(token, remote.fileHash)
                            ?: return@forEachIndexed
                        val (newUri, newFallback) = runCatching {
                            syncManager.downloadPdfToDevice(
                                accessToken = token,
                                driveFileId = driveId,
                                displayName = remote.displayName,
                                fileHash = remote.fileHash
                            )
                        }.getOrNull() ?: return@forEachIndexed
                        downloadedCount++

                        val rotation = runCatching {
                            PageRotation.valueOf(remote.manualRotation)
                        }.getOrDefault(PageRotation.DEG0)
                        engine.saveProgress(
                            ReadingProgress(
                                fileHash = remote.fileHash,
                                fileUri = newUri.toString(),
                                fallbackCachePath = newFallback,
                                displayName = remote.displayName,
                                lastPageIndex = remote.lastPageIndex.coerceAtLeast(0).toUInt(),
                                pageOffsetFraction = remote.pageOffsetFraction,
                                zoomScale = remote.zoomScale,
                                panOffsetXFraction = remote.panOffsetXFraction,
                                manualRotation = rotation,
                                darkModeEnabled = remote.darkModeEnabled,
                                lastOpenedUnix = remote.lastOpenedUnix,
                                totalPages = remote.totalPages.coerceAtLeast(1).toUInt()
                            )
                        )
                    } else if (remote.lastOpenedUnix > local.lastOpenedUnix) {
                        // Only update local progress if remote is strictly newer
                        val rotation = runCatching {
                            PageRotation.valueOf(remote.manualRotation)
                        }.getOrDefault(local.manualRotation)
                        engine.saveProgress(
                            local.copy(
                                lastPageIndex = remote.lastPageIndex.coerceAtLeast(0).toUInt(),
                                pageOffsetFraction = remote.pageOffsetFraction,
                                zoomScale = remote.zoomScale,
                                panOffsetXFraction = remote.panOffsetXFraction,
                                manualRotation = rotation,
                                darkModeEnabled = remote.darkModeEnabled,
                                lastOpenedUnix = remote.lastOpenedUnix,
                                totalPages = remote.totalPages.coerceAtLeast(local.totalPages.toInt()).toUInt()
                            )
                        )
                    }
                }
            }
            if (uploadedCount > 0 || downloadedCount > 0) {
                val summary = buildList {
                    if (uploadedCount > 0) add("$uploadedCount uploaded")
                    if (downloadedCount > 0) add("$downloadedCount downloaded")
                }.joinToString(", ")
                DriveSyncNotificationHelper.showComplete(
                    context = applicationContext,
                    title = "Google Drive Sync Complete",
                    content = summary
                )
            }
            Result.success()
        } catch (_: DriveAuthResolutionException) {
            Result.failure()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            DriveSyncNotificationHelper.dismiss(applicationContext)
        }
    }

    private fun resolveLocalFile(row: ReadingProgress): Pair<File, Boolean>? {
        val fb = row.fallbackCachePath?.let(::File)
        if (fb != null && fb.exists() && fb.length() > 0L) {
            return fb to false
        }
        val uri = runCatching { Uri.parse(row.fileUri) }.getOrNull() ?: return null
        if (uri.scheme == "file") {
            val f = uri.path?.let(::File)
            if (f != null && f.exists() && f.length() > 0L) return f to false
        }
        val tmp = File(applicationContext.cacheDir, "autosync_${row.fileHash}.pdf")
        val copied = runCatching {
            applicationContext.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
                true
            } ?: false
        }.getOrDefault(false)
        return if (copied && tmp.exists() && tmp.length() > 0L) tmp to true else {
            runCatching { tmp.delete() }
            null
        }
    }
}
