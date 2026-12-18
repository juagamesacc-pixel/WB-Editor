package com.jua.wbeditor.audio

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale

data class DownloadAudioEntry(
    val name: String,
    val path: String,
    val uri: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val mimeType: String
)

/**
 * Scans the public Downloads directory for audio files (.mp3, .wav, .m4a, .aac, .ogg)
 * via MediaStore and direct directory listing, and resolves/caches them for MediaExtractor.
 */
object DownloadsAudioScanner {

    private val AUDIO_EXTENSIONS = setOf("mp3", "wav", "m4a", "aac", "ogg")
    private const val MAX_AUDIO_BYTES = 30L * 1024L * 1024L

    fun requiredAudioPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun hasAudioReadPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, requiredAudioPermission()) == PackageManager.PERMISSION_GRANTED

    fun downloadsDirectory(): File =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    fun listDownloadsAudio(
        context: Context,
        extensionFilter: String? = "mp3",
        query: String? = null
    ): List<DownloadAudioEntry> {
        val allowedExts = when (val ext = extensionFilter?.trim()?.lowercase(Locale.US)?.removePrefix(".")) {
            null, "", "all", "*" -> AUDIO_EXTENSIONS
            else -> setOf(ext)
        }
        val needle = query?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
        val results = LinkedHashMap<String, DownloadAudioEntry>()

        // 1. Query MediaStore.Downloads (API 29+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStoreUri(
                context = context,
                collectionUri = MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                allowedExts = allowedExts,
                needle = needle,
                requireDownloadFolder = false,
                out = results
            )
        }

        // 2. Query MediaStore.Audio.Media filtered to Download folder
        queryMediaStoreUri(
            context = context,
            collectionUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            allowedExts = allowedExts,
            needle = needle,
            requireDownloadFolder = true,
            out = results
        )

        // 3. Direct filesystem scan of public Downloads directory (if readable)
        val dir = downloadsDirectory()
        if (dir.exists() && dir.isDirectory && dir.canRead()) {
            scanDirectoryRecursive(dir, depth = 0, maxDepth = 2, allowedExts = allowedExts, needle = needle, out = results)
        }

        return results.values.sortedBy { it.name.lowercase(Locale.US) }
    }

    private fun queryMediaStoreUri(
        context: Context,
        collectionUri: Uri,
        allowedExts: Set<String>,
        needle: String?,
        requireDownloadFolder: Boolean,
        out: MutableMap<String, DownloadAudioEntry>
    ) {
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.MIME_TYPE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
                add(MediaStore.MediaColumns.DURATION)
            }
            @Suppress("DEPRECATION")
            add(MediaStore.MediaColumns.DATA)
        }.toTypedArray()

        try {
            context.contentResolver.query(
                collectionUri,
                projection,
                null,
                null,
                "${MediaStore.MediaColumns.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val mimeCol = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val relCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                } else -1
                val durCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)
                } else -1
                @Suppress("DEPRECATION")
                val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)

                while (cursor.moveToNext()) {
                    val name = if (nameCol >= 0) cursor.getString(nameCol) ?: continue else continue
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                    if (ext !in allowedExts) continue

                    val relPath = if (relCol >= 0) cursor.getString(relCol).orEmpty() else ""
                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                    if (requireDownloadFolder) {
                        val inDownload = relPath.contains("Download", ignoreCase = true) ||
                            dataPath.contains("/Download", ignoreCase = true)
                        if (!inDownload) continue
                    }

                    if (needle != null &&
                        !name.lowercase(Locale.US).contains(needle) &&
                        !dataPath.lowercase(Locale.US).contains(needle)
                    ) {
                        continue
                    }

                    val id = if (idCol >= 0) cursor.getLong(idCol) else -1L
                    val contentUri = if (id >= 0L) ContentUris.withAppendedId(collectionUri, id).toString() else ""
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    val dur = if (durCol >= 0) cursor.getLong(durCol) else 0L
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) ?: guessMime(ext) else guessMime(ext)
                    val bestPath = dataPath.ifBlank {
                        val cleanRel = relPath.trimEnd('/')
                        if (cleanRel.isNotBlank()) "${Environment.getExternalStorageDirectory().path}/$cleanRel/$name"
                        else File(downloadsDirectory(), name).absolutePath
                    }

                    val key = name.lowercase(Locale.US)
                    if (!out.containsKey(key)) {
                        out[key] = DownloadAudioEntry(
                            name = name,
                            path = bestPath,
                            uri = contentUri.ifBlank { Uri.fromFile(File(bestPath)).toString() },
                            sizeBytes = size,
                            durationMs = dur,
                            mimeType = mime
                        )
                    }
                }
            }
        } catch (_: SecurityException) {
            // Permission not granted yet; direct folder scan or user picker still works
        } catch (_: Exception) {
        }
    }

    private fun scanDirectoryRecursive(
        dir: File,
        depth: Int,
        maxDepth: Int,
        allowedExts: Set<String>,
        needle: String?,
        out: MutableMap<String, DownloadAudioEntry>
    ) {
        val children = dir.listFiles() ?: return
        for (f in children) {
            if (f.isDirectory && depth < maxDepth) {
                scanDirectoryRecursive(f, depth + 1, maxDepth, allowedExts, needle, out)
            } else if (f.isFile) {
                val ext = f.extension.lowercase(Locale.US)
                if (ext !in allowedExts) continue
                if (needle != null && !f.name.lowercase(Locale.US).contains(needle)) continue
                val key = f.name.lowercase(Locale.US)
                if (!out.containsKey(key)) {
                    out[key] = DownloadAudioEntry(
                        name = f.name,
                        path = f.absolutePath,
                        uri = Uri.fromFile(f).toString(),
                        sizeBytes = f.length(),
                        durationMs = 0L,
                        mimeType = guessMime(ext)
                    )
                }
            }
        }
    }

    fun readAudioBytes(context: Context, pathOrUriOrName: String): Result<Pair<String, ByteArray>> {
        val trimmed = pathOrUriOrName.trim()
        if (trimmed.isBlank()) return Result.failure(IllegalArgumentException("Audio path/name is blank"))

        if (trimmed.startsWith("content://", ignoreCase = true)) {
            val uri = Uri.parse(trimmed)
            return readFromUri(context, uri, trimmed.substringAfterLast('/'))
        }

        val normalized = stripDownloadsPrefix(trimmed)
        val directCandidates = buildList {
            val asFile = File(trimmed)
            if (asFile.isAbsolute) add(asFile)
            add(File(downloadsDirectory(), normalized))
            add(File(downloadsDirectory(), trimmed.substringAfterLast('/')))
        }
        for (cand in directCandidates) {
            if (cand.exists() && cand.isFile && cand.canRead()) {
                if (cand.length() > MAX_AUDIO_BYTES) {
                    return Result.failure(IllegalArgumentException("Audio file exceeds 30 MB limit"))
                }
                return Result.success(cand.name to cand.readBytes())
            }
        }

        // Fall back to MediaStore entry matching filename
        val targetName = normalized.substringAfterLast('/').substringAfterLast('\\')
        val match = listDownloadsAudio(context, extensionFilter = "all", query = null)
            .firstOrNull {
                it.name.equals(targetName, ignoreCase = true) ||
                    it.path.equals(trimmed, ignoreCase = true) ||
                    it.uri.equals(trimmed, ignoreCase = true)
            }
        if (match != null) {
            val f = File(match.path)
            if (f.exists() && f.isFile && f.canRead()) {
                if (f.length() > MAX_AUDIO_BYTES) {
                    return Result.failure(IllegalArgumentException("Audio file exceeds 30 MB limit"))
                }
                return Result.success(f.name to f.readBytes())
            }
            if (match.uri.startsWith("content://")) {
                return readFromUri(context, Uri.parse(match.uri), match.name)
            }
        }

        return Result.failure(IllegalArgumentException("Audio file '$pathOrUriOrName' not found or not readable in Downloads"))
    }

    fun resolveDownloadAudioFile(context: Context, requested: String): File? {
        val trimmed = requested.trim()
        if (trimmed.isBlank()) return null

        val normalized = stripDownloadsPrefix(trimmed)
        val leafName = normalized.substringAfterLast('/').substringAfterLast('\\')

        // 1. Direct readable file path (inside Downloads or explicitly provided absolute path)
        if (trimmed.startsWith("/")) {
            val f = File(trimmed)
            if (f.exists() && f.isFile && f.canRead()) return f
        }
        val inDownloads = File(downloadsDirectory(), normalized)
        if (inDownloads.exists() && inDownloads.isFile && inDownloads.canRead()) return inDownloads
        val leafInDownloads = File(downloadsDirectory(), leafName)
        if (leafInDownloads.exists() && leafInDownloads.isFile && leafInDownloads.canRead()) return leafInDownloads

        // 2. Cached copy from a previous MediaStore resolution
        val cacheDir = File(context.cacheDir, "downloads_audio").apply { mkdirs() }
        val cleanLeaf = leafName.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        if (cleanLeaf.isNotBlank()) {
            val cached = File(cacheDir, cleanLeaf)
            if (cached.exists() && cached.isFile && cached.length() > 0L) return cached
        }

        // 3. Resolve via MediaStore and cache locally for MediaExtractor
        val bytesResult = readAudioBytes(context, trimmed)
        val (name, bytes) = bytesResult.getOrNull() ?: return null
        val safeName = name.replace(Regex("[^A-Za-z0-9_.-]"), "_").ifBlank { "download_audio.mp3" }
        val outFile = File(cacheDir, safeName)
        outFile.writeBytes(bytes)
        return outFile
    }

    private fun readFromUri(context: Context, uri: Uri, fallbackName: String): Result<Pair<String, ByteArray>> {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return Result.failure(IllegalStateException("Could not open audio stream"))
            if (bytes.size > MAX_AUDIO_BYTES) {
                return Result.failure(IllegalArgumentException("Audio file exceeds 30 MB limit"))
            }
            val safeName = fallbackName.ifBlank { "audio_${System.currentTimeMillis() % 10000}.mp3" }
            Result.success(safeName to bytes)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun stripDownloadsPrefix(raw: String): String {
        val lower = raw.lowercase(Locale.US)
        return when {
            lower.startsWith("downloads/") -> raw.substring("downloads/".length)
            lower.startsWith("download/") -> raw.substring("download/".length)
            lower.startsWith("downloads:") -> raw.substring("downloads:".length)
            else -> raw
        }
    }

    fun guessMime(ext: String): String = when (ext.lowercase(Locale.US)) {
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg" -> "audio/ogg"
        else -> "audio/*"
    }
}
