package com.jua.wbeditor.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.jua.wbeditor.dsl.CursorStyle
import com.jua.wbeditor.dsl.DslCompiler
import com.jua.wbeditor.dsl.LlmPromptSpec
import com.jua.wbeditor.dsl.StarterTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val title: String,
    val scriptContent: String,
    val aspectRatio: String,
    val fps: Int,
    val defaultCursor: String,
    val durationMs: Long,
    val sceneCount: Int,
    val updatedAt: Long
)

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    suspend fun getAllOnce(): List<ProjectEntity>

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProjectEntity?

    @Query("SELECT COUNT(*) FROM projects")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(entities = [ProjectEntity::class], version = 1, exportSchema = true)
abstract class ScribeDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao

    companion object {
        fun create(context: Context): ScribeDatabase =
            // Future schema changes must bump version and add an explicit Migration via addMigrations(...);
            // never re-add a destructive-migration fallback, which would silently wipe user projects.
            Room.databaseBuilder(context.applicationContext, ScribeDatabase::class.java, "scribeforge.db")
                .build()
    }
}

class ProjectRepository(
    private val context: Context,
    private val dao: ProjectDao,
    private val overrideSettingsRepo: OverrideSettingsRepository? = null
) {
    val allProjects: Flow<List<ProjectEntity>> = dao.observeAll()

    private val _projectUpdates = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val projectUpdates: SharedFlow<String> = _projectUpdates.asSharedFlow()

    private fun defaultOverrideSource(): String? = overrideSettingsRepo?.currentScript()

    private fun applyDefaultOverrideToNewScript(rawScript: String): String {
        val settingsScript = defaultOverrideSource() ?: return rawScript
        return com.jua.wbeditor.dsl.OverrideScriptHelper.appendDefaultOverrideIfMissing(rawScript, settingsScript)
    }

    suspend fun getAllProjectsOnce(): List<ProjectEntity> = withContext(Dispatchers.IO) {
        dao.getAllOnce()
    }

    suspend fun ensureSeeded() = withContext(Dispatchers.IO) {
        if (dao.count() == 0) {
            val now = System.currentTimeMillis()
            LlmPromptSpec.starterTemplates.take(3).forEachIndexed { idx, tpl ->
                val script = applyDefaultOverrideToNewScript(tpl.script)
                val compiled = DslCompiler.compile(script, defaultOverrideSource = defaultOverrideSource())
                dao.upsert(
                    ProjectEntity(
                        id = "seed_${tpl.id}",
                        title = tpl.title,
                        scriptContent = script,
                        aspectRatio = tpl.aspectRatio,
                        fps = compiled.fps,
                        defaultCursor = CursorStyle.MARKER.dslName,
                        durationMs = compiled.totalDurationNs / 1_000_000L,
                        sceneCount = compiled.scenes.size,
                        updatedAt = now - idx * 60_000L
                    )
                )
            }
        }
    }

    suspend fun getProject(id: String): ProjectEntity? = withContext(Dispatchers.IO) {
        dao.getById(id)
    }

    suspend fun createFromTemplate(template: StarterTemplate, customTitle: String? = null): ProjectEntity =
        withContext(Dispatchers.IO) {
            val id = UUID.randomUUID().toString().take(12)
            val script = applyDefaultOverrideToNewScript(template.script)
            val compiled = DslCompiler.compile(script, defaultOverrideSource = defaultOverrideSource())
            val entity = ProjectEntity(
                id = id,
                title = customTitle ?: template.title,
                scriptContent = script,
                aspectRatio = template.aspectRatio,
                fps = compiled.fps,
                defaultCursor = CursorStyle.MARKER.dslName,
                durationMs = compiled.totalDurationNs / 1_000_000L,
                sceneCount = compiled.scenes.size,
                updatedAt = System.currentTimeMillis()
            )
            dao.upsert(entity)
            _projectUpdates.tryEmit(entity.id)
            entity
        }

    suspend fun createCustomProject(
        title: String,
        script: String
    ): ProjectEntity = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString().take(12)
        val effectiveScript = applyDefaultOverrideToNewScript(script)
        val compiled = DslCompiler.compile(effectiveScript, defaultOverrideSource = defaultOverrideSource())
        val aspect = computeAspectRatioLabel(compiled.logicalWidth, compiled.logicalHeight)
        val entity = ProjectEntity(
            id = id,
            title = title.trim().ifEmpty { "AI Explainer" },
            scriptContent = effectiveScript,
            aspectRatio = aspect,
            fps = compiled.fps,
            defaultCursor = CursorStyle.MARKER.dslName,
            durationMs = compiled.totalDurationNs / 1_000_000L,
            sceneCount = compiled.scenes.size,
            updatedAt = System.currentTimeMillis()
        )
        dao.upsert(entity)
        _projectUpdates.tryEmit(entity.id)
        entity
    }

    suspend fun updateScriptFromAgent(
        projectId: String,
        newScript: String,
        newTitle: String? = null,
        defaultCursor: CursorStyle? = null
    ): ProjectEntity? = withContext(Dispatchers.IO) {
        val existing = dao.getById(projectId) ?: return@withContext null
        val (tokens, lexDiag) = com.jua.wbeditor.dsl.DslLexer.tokenize(newScript)
        val (ast, _) = com.jua.wbeditor.dsl.DslParser(tokens, lexDiag).parse()
        val compiled = DslCompiler.compile(newScript, defaultOverrideSource = defaultOverrideSource())
        val aspect = computeAspectRatioLabel(compiled.logicalWidth, compiled.logicalHeight)
        val resolvedCursor = defaultCursor?.dslName ?: ast.defaultHand?.dslName ?: existing.defaultCursor
        val updated = existing.copy(
            title = newTitle?.trim()?.takeIf { it.isNotEmpty() } ?: existing.title,
            scriptContent = newScript,
            aspectRatio = aspect,
            fps = compiled.fps,
            defaultCursor = resolvedCursor,
            durationMs = compiled.totalDurationNs / 1_000_000L,
            sceneCount = compiled.scenes.size,
            updatedAt = System.currentTimeMillis()
        )
        dao.upsert(updated)
        _projectUpdates.tryEmit(updated.id)
        updated
    }

    suspend fun saveScript(
        projectId: String,
        title: String,
        script: String,
        aspectRatio: String,
        fps: Int,
        defaultCursor: CursorStyle,
        durationMs: Long,
        sceneCount: Int
    ) = withContext(Dispatchers.IO) {
        dao.upsert(
            ProjectEntity(
                id = projectId,
                title = title,
                scriptContent = script,
                aspectRatio = aspectRatio,
                fps = fps,
                defaultCursor = defaultCursor.dslName,
                durationMs = durationMs,
                sceneCount = sceneCount,
                updatedAt = System.currentTimeMillis()
            )
        )
        _projectUpdates.tryEmit(projectId)
    }

    suspend fun duplicateProject(source: ProjectEntity): ProjectEntity = withContext(Dispatchers.IO) {
        val newId = UUID.randomUUID().toString().take(12)
        val copy = source.copy(
            id = newId,
            title = "${source.title} Copy",
            updatedAt = System.currentTimeMillis()
        )
        val srcAssets = File(context.filesDir, "projects/${source.id}/assets")
        if (srcAssets.exists()) {
            val dstAssets = File(context.filesDir, "projects/$newId/assets").apply { mkdirs() }
            srcAssets.copyRecursively(dstAssets, overwrite = true)
        }
        dao.upsert(copy)
        _projectUpdates.tryEmit(copy.id)
        copy
    }

    suspend fun renameProject(project: ProjectEntity, newTitle: String) = withContext(Dispatchers.IO) {
        dao.upsert(project.copy(title = newTitle.trim().ifEmpty { project.title }, updatedAt = System.currentTimeMillis()))
        _projectUpdates.tryEmit(project.id)
    }

    suspend fun deleteProject(id: String) = withContext(Dispatchers.IO) {
        dao.deleteById(id)
        File(context.filesDir, "projects/$id").deleteRecursively()
        _projectUpdates.tryEmit(id)
    }

    suspend fun importSvgFromUri(projectId: String, uri: Uri, suggestedName: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext Result.failure(IllegalStateException("Could not open selected file"))
                val report = com.jua.wbeditor.svg.SvgPreScanner.scan(bytes)
                if (!report.safe) {
                    return@withContext Result.failure(IllegalArgumentException(report.reason ?: "Invalid SVG"))
                }
                val cleanName = suggestedName
                    .replace(Regex("[^A-Za-z0-9_.-]"), "_")
                    .let { if (it.endsWith(".svg", ignoreCase = true)) it else "$it.svg" }
                val assetsDir = File(context.filesDir, "projects/$projectId/assets").apply { mkdirs() }
                val targetFile = File(assetsDir, cleanName)
                targetFile.writeBytes(bytes)
                Result.success(cleanName)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun importImageFromUri(projectId: String, uri: Uri, suggestedName: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, boundsOpts)
                }
                if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
                    return@withContext Result.failure(IllegalArgumentException("Unsupported image file"))
                }
                var sample = 1
                while (boundsOpts.outWidth / sample > 1920 || boundsOpts.outHeight / sample > 1920) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOpts)
                } ?: return@withContext Result.failure(IllegalStateException("Could not decode image"))

                val base = suggestedName
                    .replace(Regex("[^A-Za-z0-9_.-]"), "_")
                    .substringBeforeLast('.')
                    .ifBlank { "photo_${System.currentTimeMillis() % 10000}" }
                val cleanName = "$base.png"
                val assetsDir = File(context.filesDir, "projects/$projectId/assets").apply { mkdirs() }
                val targetFile = File(assetsDir, cleanName)
                targetFile.outputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
                }
                bmp.recycle()
                Result.success(cleanName)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun importAudioFromUri(projectId: String, uri: Uri, suggestedName: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext Result.failure(IllegalStateException("Could not read audio file"))
                if (bytes.size > 30 * 1024 * 1024) {
                    return@withContext Result.failure(IllegalArgumentException("Audio track exceeds 30 MB limit"))
                }
                val cleanName = suggestedName.replace(Regex("[^A-Za-z0-9_.-]"), "_")
                val assetsDir = File(context.filesDir, "projects/$projectId/assets").apply { mkdirs() }
                val targetFile = File(assetsDir, cleanName)
                targetFile.writeBytes(bytes)
                Result.success(cleanName)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun importSvgBytes(projectId: String, bytes: ByteArray, suggestedName: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val report = com.jua.wbeditor.svg.SvgPreScanner.scan(bytes)
                if (!report.safe) {
                    return@withContext Result.failure(IllegalArgumentException(report.reason ?: "Invalid SVG"))
                }
                val cleanName = suggestedName
                    .replace(Regex("[^A-Za-z0-9_.-]"), "_")
                    .let { if (it.endsWith(".svg", ignoreCase = true)) it else "$it.svg" }
                val assetsDir = File(context.filesDir, "projects/$projectId/assets").apply { mkdirs() }
                File(assetsDir, cleanName).writeBytes(bytes)
                Result.success(cleanName)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun importImageBytes(projectId: String, bytes: ByteArray, suggestedName: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
                if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
                    return@withContext Result.failure(IllegalArgumentException("Unsupported image bytes"))
                }
                var sample = 1
                while (boundsOpts.outWidth / sample > 1920 || boundsOpts.outHeight / sample > 1920) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                    ?: return@withContext Result.failure(IllegalStateException("Could not decode image"))
                val base = suggestedName
                    .replace(Regex("[^A-Za-z0-9_.-]"), "_")
                    .substringBeforeLast('.')
                    .ifBlank { "photo_${System.currentTimeMillis() % 10000}" }
                val cleanName = "$base.png"
                val assetsDir = File(context.filesDir, "projects/$projectId/assets").apply { mkdirs() }
                File(assetsDir, cleanName).outputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
                }
                bmp.recycle()
                Result.success(cleanName)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun importAudioBytes(projectId: String, bytes: ByteArray, suggestedName: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                if (bytes.size > 30 * 1024 * 1024) {
                    return@withContext Result.failure(IllegalArgumentException("Audio track exceeds 30 MB limit"))
                }
                val cleanName = suggestedName.replace(Regex("[^A-Za-z0-9_.-]"), "_")
                val assetsDir = File(context.filesDir, "projects/$projectId/assets").apply { mkdirs() }
                File(assetsDir, cleanName).writeBytes(bytes)
                Result.success(cleanName)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun listProjectImages(projectId: String): List<String> = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "projects/$projectId/assets")
        if (!dir.exists()) return@withContext emptyList()
        dir.listFiles { f ->
            f.isFile && f.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp")
        }?.map { it.name }?.sorted() ?: emptyList()
    }

    suspend fun listProjectAudio(projectId: String): List<String> = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "projects/$projectId/assets")
        if (!dir.exists()) return@withContext emptyList()
        dir.listFiles { f ->
            f.isFile && f.extension.lowercase() in setOf("mp3", "m4a", "wav", "aac", "ogg")
        }?.map { it.name }?.sorted() ?: emptyList()
    }

    companion object {
        fun computeAspectRatioLabel(width: Int, height: Int): String {
            val w = width.coerceAtLeast(1)
            val h = height.coerceAtLeast(1)
            fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
            val d = gcd(w, h)
            return "${w / d}:${h / d}"
        }
    }
}
