package com.jua.wbeditor.svg

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class LibraryItemKind(val subDir: String, val dslName: String) {
    ICON("icons", "icon"),
    SVG("svgs", "svg"),
    IMAGE("images", "image"),
    ITEM("items", "item"),
    SFX("SFX", "sfx"),
    AUDIO("Audio", "audio");

    companion object {
        fun parse(raw: String): LibraryItemKind? = entries.firstOrNull {
            it.dslName.equals(raw.trim(), ignoreCase = true) ||
                it.subDir.equals(raw.trim(), ignoreCase = true) ||
                (raw.trim().equals("music", ignoreCase = true) && it == AUDIO)
        }
    }
}

data class CustomLibraryItem(
    val name: String,
    val category: String,
    val description: String,
    val dsl: String
)

data class LibrarySyncSummary(
    val iconsCount: Int,
    val svgsCount: Int,
    val imagesCount: Int,
    val itemsCount: Int,
    val sfxCount: Int = 0,
    val audioCount: Int = 0,
    val restoredFromExternal: Int,
    val publicPath: String,
    val linkedFolderUri: String?
)

/**
 * Persistent user & AI asset library that mirrors items to:
 * 1) Fast local cache (`filesDir/library/...` & `filesDir/projects/shared/...`) for rendering,
 * 2) Public external storage (`Documents/ScribeForge/Library/...` via MediaStore / public dir)
 *    so uninstalling the app does NOT delete user/AI creations, and
 * 3) Optional user-linked SAF folder (`ACTION_OPEN_DOCUMENT_TREE`) for 1-tap restore after reinstall.
 */
class PersistentAssetLibrary(
    private val context: Context,
    private val svgRepo: SvgAssetRepository
) {
    private val prefs = context.getSharedPreferences("wbeditor_persistent_library", Context.MODE_PRIVATE)
    private val localRoot = File(context.filesDir, "library").apply { mkdirs() }
    private val sharedAssetsRoot = File(context.filesDir, "projects/shared").apply { mkdirs() }
    private val sharedSfxRoot = File(sharedAssetsRoot, "sfx").apply { mkdirs() }
    private val sharedAudioRoot = File(sharedAssetsRoot, "audio").apply { mkdirs() }

    private val customItems = ConcurrentHashMap<String, CustomLibraryItem>()
    private val librarySvgs = ConcurrentHashMap<String, String>() // name -> filename
    private val libraryImages = ConcurrentHashMap<String, String>() // name -> filename
    private val librarySfx = ConcurrentHashMap<String, String>() // lower filename -> filename
    private val libraryAudio = ConcurrentHashMap<String, String>() // lower filename -> filename

    val publicRelativeRoot: String = "${Environment.DIRECTORY_DOCUMENTS}/ScribeForge/Library"

    fun linkedTreeUri(): Uri? =
        prefs.getString(KEY_TREE_URI, null)?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }

    fun linkTreeUri(uri: Uri): LibrarySyncSummary {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: Exception) {
            // Some providers only grant read or already persisted
        }
        prefs.edit().putString(KEY_TREE_URI, uri.toString()).apply()
        return syncFromExternal()
    }

    fun syncLocalIntoCatalog() {
        loadFromLocalMirror()
    }

    fun syncFromExternal(): LibrarySyncSummary {
        var restored = 0
        restored += pullFromPublicDirectory()
        restored += pullFromMediaStore()
        linkedTreeUri()?.let { restored += pullFromSafTree(it) }
        loadFromLocalMirror()
        return LibrarySyncSummary(
            iconsCount = BundledIconCatalog.customIconsList().size,
            svgsCount = librarySvgs.size,
            imagesCount = libraryImages.size,
            itemsCount = customItems.size,
            sfxCount = librarySfx.size,
            audioCount = libraryAudio.size,
            restoredFromExternal = restored,
            publicPath = publicRelativeRoot,
            linkedFolderUri = linkedTreeUri()?.toString()
        )
    }

    fun addIcon(
        name: String,
        category: String = "Custom",
        paths: List<String> = emptyList(),
        svgContent: String? = null
    ): Result<BundledIcon> {
        val cleanName = sanitizeSlug(name)
        if (cleanName.isBlank()) return Result.failure(IllegalArgumentException("Icon name cannot be blank"))
        val resolvedPaths = paths.map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty {
            svgContent?.let { extractSvgPaths(it.toByteArray(Charsets.UTF_8)) }.orEmpty()
        }
        if (resolvedPaths.isEmpty()) {
            return Result.failure(IllegalArgumentException("Icon requires non-empty SVG 'paths' or valid <path d='...'> in 'svg'"))
        }
        val cleanCat = category.trim().ifBlank { "Custom" }
        val icon = BundledIcon(cleanName, cleanCat, resolvedPaths)
        val json = JSONObject().apply {
            put("name", icon.name)
            put("category", icon.category)
            put("paths", JSONArray(icon.paths))
        }.toString(2).toByteArray(Charsets.UTF_8)

        writeEverywhere(LibraryItemKind.ICON, "${icon.name}.json", "application/json", json)
        BundledIconCatalog.registerCustomIcon(icon)
        svgRepo.evictIcon(icon.name)
        return Result.success(icon)
    }

    fun addSvg(name: String, svgBytes: ByteArray): Result<String> {
        val report = SvgPreScanner.scan(svgBytes)
        if (!report.safe) {
            return Result.failure(IllegalArgumentException(report.reason ?: "Unsafe or invalid SVG"))
        }
        val cleanFile = sanitizeFileName(name, "svg")
        writeEverywhere(LibraryItemKind.SVG, cleanFile, "image/svg+xml", svgBytes)
        File(sharedAssetsRoot, cleanFile).writeBytes(svgBytes)
        librarySvgs[cleanFile.lowercase(Locale.US)] = cleanFile
        svgRepo.evictSvg(cleanFile)
        return Result.success(cleanFile)
    }

    fun addImage(name: String, imageBytes: ByteArray): Result<String> {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
            return Result.failure(IllegalArgumentException("Unsupported image bytes"))
        }
        var sample = 1
        while (boundsOpts.outWidth / sample > 1920 || boundsOpts.outHeight / sample > 1920) {
            sample *= 2
        }
        val bmp = BitmapFactory.decodeByteArray(
            imageBytes,
            0,
            imageBytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return Result.failure(IllegalStateException("Could not decode image"))

        val pngBytes = ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
            bmp.recycle()
            out.toByteArray()
        }
        val cleanFile = sanitizeFileName(name.substringBeforeLast('.'), "png")
        writeEverywhere(LibraryItemKind.IMAGE, cleanFile, "image/png", pngBytes)
        File(sharedAssetsRoot, cleanFile).writeBytes(pngBytes)
        libraryImages[cleanFile.lowercase(Locale.US)] = cleanFile
        return Result.success(cleanFile)
    }

    fun addDslItem(
        name: String,
        category: String = "Custom",
        description: String = "",
        dsl: String
    ): Result<CustomLibraryItem> {
        val cleanName = sanitizeSlug(name)
        if (cleanName.isBlank()) return Result.failure(IllegalArgumentException("Item name cannot be blank"))
        if (dsl.isBlank()) return Result.failure(IllegalArgumentException("Item 'dsl' snippet cannot be blank"))
        val item = CustomLibraryItem(
            name = cleanName,
            category = category.trim().ifBlank { "Custom" },
            description = description.trim(),
            dsl = dsl.trim()
        )
        val json = JSONObject().apply {
            put("name", item.name)
            put("category", item.category)
            put("description", item.description)
            put("dsl", item.dsl)
        }.toString(2).toByteArray(Charsets.UTF_8)

        writeEverywhere(LibraryItemKind.ITEM, "${item.name}.json", "application/json", json)
        customItems[item.name.lowercase(Locale.US)] = item
        return Result.success(item)
    }

    fun addSfx(name: String, audioBytes: ByteArray): Result<String> =
        addAudioAsset(LibraryItemKind.SFX, name, audioBytes, sharedSfxRoot, librarySfx)

    fun addAudio(name: String, audioBytes: ByteArray): Result<String> =
        addAudioAsset(LibraryItemKind.AUDIO, name, audioBytes, sharedAudioRoot, libraryAudio)

    private fun addAudioAsset(
        kind: LibraryItemKind,
        name: String,
        audioBytes: ByteArray,
        sharedDir: File,
        indexMap: ConcurrentHashMap<String, String>
    ): Result<String> {
        if (audioBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Audio bytes cannot be empty"))
        }
        if (audioBytes.size > 30 * 1024 * 1024) {
            return Result.failure(IllegalArgumentException("Audio file exceeds 30 MB limit"))
        }
        val cleanFile = sanitizeAudioFileName(name)
        val ext = cleanFile.substringAfterLast('.', "mp3").lowercase(Locale.US)
        val mime = com.jua.wbeditor.audio.DownloadsAudioScanner.guessMime(ext)
        writeEverywhere(kind, cleanFile, mime, audioBytes)
        File(sharedDir, cleanFile).writeBytes(audioBytes)
        indexMap[cleanFile.lowercase(Locale.US)] = cleanFile
        return Result.success(cleanFile)
    }

    fun removeItem(kind: LibraryItemKind, name: String): Boolean {
        val fileName = when (kind) {
            LibraryItemKind.ICON -> "${sanitizeSlug(name)}.json"
            LibraryItemKind.ITEM -> "${sanitizeSlug(name)}.json"
            LibraryItemKind.SVG -> sanitizeFileName(name, "svg")
            LibraryItemKind.IMAGE -> sanitizeFileName(name.substringBeforeLast('.'), "png")
            LibraryItemKind.SFX, LibraryItemKind.AUDIO -> sanitizeAudioFileName(name)
        }
        val localFile = File(File(localRoot, kind.subDir), fileName)
        var removed = localFile.exists() && localFile.delete()
        when (kind) {
            LibraryItemKind.SVG, LibraryItemKind.IMAGE -> {
                val shared = File(sharedAssetsRoot, fileName)
                if (shared.exists()) removed = shared.delete() || removed
            }
            LibraryItemKind.SFX -> {
                val shared = File(sharedSfxRoot, fileName)
                if (shared.exists()) removed = shared.delete() || removed
            }
            LibraryItemKind.AUDIO -> {
                val shared = File(sharedAudioRoot, fileName)
                if (shared.exists()) removed = shared.delete() || removed
            }
            else -> Unit
        }
        when (kind) {
            LibraryItemKind.ICON -> {
                val slug = sanitizeSlug(name)
                BundledIconCatalog.unregisterCustomIcon(slug)
                svgRepo.evictIcon(slug)
            }
            LibraryItemKind.SVG -> {
                librarySvgs.remove(fileName.lowercase(Locale.US))
                svgRepo.evictSvg(fileName)
            }
            LibraryItemKind.IMAGE -> libraryImages.remove(fileName.lowercase(Locale.US))
            LibraryItemKind.ITEM -> customItems.remove(sanitizeSlug(name).lowercase(Locale.US))
            LibraryItemKind.SFX -> librarySfx.remove(fileName.lowercase(Locale.US))
            LibraryItemKind.AUDIO -> libraryAudio.remove(fileName.lowercase(Locale.US))
        }
        deleteFromPublicExternal(kind, fileName)
        return removed
    }

    fun listCustomItems(): List<CustomLibraryItem> = customItems.values.sortedBy { it.name }
    fun listLibrarySvgs(): List<String> = librarySvgs.values.sorted()
    fun listLibraryImages(): List<String> = libraryImages.values.sorted()
    fun listLibrarySfx(): List<String> = librarySfx.values.sorted()
    fun listLibraryAudio(): List<String> = libraryAudio.values.sorted()

    private fun loadFromLocalMirror() {
        BundledIconCatalog.clearCustomIcons()
        customItems.clear()
        librarySvgs.clear()
        libraryImages.clear()
        librarySfx.clear()
        libraryAudio.clear()

        File(localRoot, LibraryItemKind.ICON.subDir).listFiles { f ->
            f.isFile && f.extension.equals("json", ignoreCase = true)
        }?.forEach { file ->
            parseIconJson(file)?.let { BundledIconCatalog.registerCustomIcon(it) }
        }

        File(localRoot, LibraryItemKind.ITEM.subDir).listFiles { f ->
            f.isFile && f.extension.equals("json", ignoreCase = true)
        }?.forEach { file ->
            parseItemJson(file)?.let { customItems[it.name.lowercase(Locale.US)] = it }
        }

        File(localRoot, LibraryItemKind.SVG.subDir).listFiles { f ->
            f.isFile && f.extension.equals("svg", ignoreCase = true)
        }?.forEach { file ->
            librarySvgs[file.name.lowercase(Locale.US)] = file.name
            val shared = File(sharedAssetsRoot, file.name)
            if (!shared.exists()) {
                try { file.copyTo(shared, overwrite = true) } catch (_: Exception) {}
            }
        }

        File(localRoot, LibraryItemKind.IMAGE.subDir).listFiles { f ->
            f.isFile && f.extension.lowercase(Locale.US) in setOf("png", "jpg", "jpeg", "webp")
        }?.forEach { file ->
            libraryImages[file.name.lowercase(Locale.US)] = file.name
            val shared = File(sharedAssetsRoot, file.name)
            if (!shared.exists()) {
                try { file.copyTo(shared, overwrite = true) } catch (_: Exception) {}
            }
        }

        val audioExts = setOf("mp3", "wav", "m4a", "aac", "ogg")
        File(localRoot, LibraryItemKind.SFX.subDir).listFiles { f ->
            f.isFile && f.extension.lowercase(Locale.US) in audioExts
        }?.forEach { file ->
            librarySfx[file.name.lowercase(Locale.US)] = file.name
            val shared = File(sharedSfxRoot, file.name)
            if (!shared.exists()) {
                try { file.copyTo(shared, overwrite = true) } catch (_: Exception) {}
            }
        }

        File(localRoot, LibraryItemKind.AUDIO.subDir).listFiles { f ->
            f.isFile && f.extension.lowercase(Locale.US) in audioExts
        }?.forEach { file ->
            libraryAudio[file.name.lowercase(Locale.US)] = file.name
            val shared = File(sharedAudioRoot, file.name)
            if (!shared.exists()) {
                try { file.copyTo(shared, overwrite = true) } catch (_: Exception) {}
            }
        }
    }

    private fun writeEverywhere(kind: LibraryItemKind, fileName: String, mimeType: String, bytes: ByteArray) {
        val localDir = File(localRoot, kind.subDir).apply { mkdirs() }
        File(localDir, fileName).writeBytes(bytes)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeToMediaStore(kind.subDir, fileName, mimeType, bytes)
        } else {
            try {
                @Suppress("DEPRECATION")
                val pubDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                    "ScribeForge/Library/${kind.subDir}"
                ).apply { mkdirs() }
                File(pubDir, fileName).writeBytes(bytes)
            } catch (_: Exception) {
                // Storage permission may not be granted on API < 29; local mirror still works
            }
        }

        linkedTreeUri()?.let { treeUri ->
            writeToSafTree(treeUri, kind.subDir, fileName, mimeType, bytes)
        }
    }

    private fun writeToMediaStore(subDir: String, fileName: String, mimeType: String, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val resolver = context.contentResolver
        val relPath = "$publicRelativeRoot/$subDir/"
        try {
            val collection = MediaStore.Files.getContentUri("external")
            // Remove previous copy owned by this app with same name + relative path
            resolver.delete(
                collection,
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf(fileName, relPath)
            )
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: return
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (_: Exception) {
            // Non-fatal: local mirror and SAF tree remain intact
        }
    }

    private fun deleteFromPublicExternal(kind: LibraryItemKind, fileName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val collection = MediaStore.Files.getContentUri("external")
                val relPath = "$publicRelativeRoot/${kind.subDir}/"
                context.contentResolver.delete(
                    collection,
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                    arrayOf(fileName, relPath)
                )
            } catch (_: Exception) {}
        } else {
            try {
                @Suppress("DEPRECATION")
                val pubFile = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                    "ScribeForge/Library/${kind.subDir}/$fileName"
                )
                pubFile.delete()
            } catch (_: Exception) {}
        }
    }

    private fun pullFromPublicDirectory(): Int {
        var count = 0
        try {
            @Suppress("DEPRECATION")
            val base = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                "ScribeForge/Library"
            )
            if (!base.exists() || !base.isDirectory) return 0
            for (kind in LibraryItemKind.entries) {
                val sub = File(base, kind.subDir)
                if (!sub.exists() || !sub.isDirectory) continue
                val targetDir = File(localRoot, kind.subDir).apply { mkdirs() }
                sub.listFiles { f -> f.isFile }?.forEach { f ->
                    val dst = File(targetDir, f.name)
                    if (!dst.exists() || dst.length() != f.length()) {
                        try {
                            val bytes = f.readBytes()
                            dst.writeBytes(bytes)
                            mirrorToShared(kind, f.name, bytes)
                            count++
                        } catch (_: Exception) {}
                    }
                }
            }
        } catch (_: Exception) {}
        return count
    }

    private fun pullFromMediaStore(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var count = 0
        try {
            val collection = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH
            )
            context.contentResolver.query(
                collection,
                projection,
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("%ScribeForge/Library/%"),
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val relCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    val rel = cursor.getString(relCol) ?: continue
                    val kind = LibraryItemKind.entries.firstOrNull { rel.contains("/${it.subDir}") } ?: continue
                    val dst = File(File(localRoot, kind.subDir).apply { mkdirs() }, name)
                    if (!dst.exists()) {
                        val uri = Uri.withAppendedPath(collection, id.toString())
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val bytes = input.readBytes()
                            dst.writeBytes(bytes)
                            mirrorToShared(kind, name, bytes)
                            count++
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return count
    }

    private fun writeToSafTree(treeUri: Uri, subDir: String, fileName: String, mimeType: String, bytes: ByteArray) {
        try {
            val resolver = context.contentResolver
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val subDocId = findOrCreateSafDir(treeUri, rootDocId, subDir) ?: return
            val existing = findSafChild(treeUri, subDocId, fileName)
            if (existing != null) {
                DocumentsContract.deleteDocument(resolver, existing)
            }
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, subDocId)
            val created = DocumentsContract.createDocument(resolver, parentUri, mimeType, fileName) ?: return
            resolver.openOutputStream(created)?.use { it.write(bytes) }
        } catch (_: Exception) {}
    }

    private fun pullFromSafTree(treeUri: Uri): Int {
        var count = 0
        try {
            val resolver = context.contentResolver
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            for (kind in LibraryItemKind.entries) {
                val subDocUri = findSafChild(treeUri, rootDocId, kind.subDir) ?: continue
                val subDocId = DocumentsContract.getDocumentId(subDocUri)
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, subDocId)
                resolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                    ),
                    null, null, null
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val docId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2) ?: ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                        val dst = File(File(localRoot, kind.subDir).apply { mkdirs() }, name)
                        if (!dst.exists()) {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                            resolver.openInputStream(fileUri)?.use { input ->
                                val bytes = input.readBytes()
                                dst.writeBytes(bytes)
                                mirrorToShared(kind, name, bytes)
                                count++
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return count
    }

    private fun mirrorToShared(kind: LibraryItemKind, fileName: String, bytes: ByteArray) {
        when (kind) {
            LibraryItemKind.SVG, LibraryItemKind.IMAGE -> File(sharedAssetsRoot, fileName).writeBytes(bytes)
            LibraryItemKind.SFX -> File(sharedSfxRoot, fileName).writeBytes(bytes)
            LibraryItemKind.AUDIO -> File(sharedAudioRoot, fileName).writeBytes(bytes)
            else -> Unit
        }
    }

    private fun findOrCreateSafDir(treeUri: Uri, parentDocId: String, dirName: String): String? {
        val existing = findSafChild(treeUri, parentDocId, dirName)
        if (existing != null) return DocumentsContract.getDocumentId(existing)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val created = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            dirName
        ) ?: return null
        return DocumentsContract.getDocumentId(created)
    }

    private fun findSafChild(treeUri: Uri, parentDocId: String, targetName: String): Uri? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        context.contentResolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                if (name.equals(targetName, ignoreCase = true)) {
                    return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                }
            }
        }
        return null
    }

    private fun parseIconJson(file: File): BundledIcon? = try {
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val name = obj.optString("name").ifBlank { file.nameWithoutExtension }
        val cat = obj.optString("category").ifBlank { "Custom" }
        val arr = obj.optJSONArray("paths") ?: return null
        val paths = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        if (paths.isEmpty()) null else BundledIcon(name, cat, paths)
    } catch (_: Exception) {
        null
    }

    private fun parseItemJson(file: File): CustomLibraryItem? = try {
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val name = obj.optString("name").ifBlank { file.nameWithoutExtension }
        val cat = obj.optString("category").ifBlank { "Custom" }
        val desc = obj.optString("description")
        val dsl = obj.optString("dsl")
        if (dsl.isBlank()) null else CustomLibraryItem(name, cat, desc, dsl)
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val KEY_TREE_URI = "saf_tree_uri"

        fun sanitizeSlug(raw: String): String =
            raw.trim().lowercase(Locale.US)
                .replace(Regex("[^a-z0-9_]+"), "_")
                .trim('_')

        fun sanitizeFileName(raw: String, ext: String): String {
            val clean = raw.trim()
                .replace(Regex("[^A-Za-z0-9_.-]"), "_")
                .ifBlank { "asset_${System.currentTimeMillis() % 10000}" }
            return if (clean.endsWith(".$ext", ignoreCase = true)) clean else "$clean.$ext"
        }

        fun sanitizeAudioFileName(raw: String): String {
            val leaf = raw.trim().substringAfterLast('/').substringAfterLast('\\')
            val clean = leaf.replace(Regex("[^A-Za-z0-9_.-]"), "_")
                .ifBlank { "audio_${System.currentTimeMillis() % 10000}.mp3" }
            val ext = clean.substringAfterLast('.', "").lowercase(Locale.US)
            return if (ext in setOf("mp3", "wav", "m4a", "aac", "ogg")) clean else "$clean.mp3"
        }

        fun extractSvgPaths(svgBytes: ByteArray): List<String> {
            val paths = mutableListOf<String>()
            try {
                val parser = Xml.newPullParser()
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
                parser.setInput(ByteArrayInputStream(svgBytes), "UTF-8")
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name?.equals("path", ignoreCase = true) == true) {
                        val d = parser.getAttributeValue(null, "d")?.trim()
                        if (!d.isNullOrEmpty()) paths += d
                    }
                    event = parser.next()
                }
            } catch (_: Exception) {}
            return paths
        }
    }
}
