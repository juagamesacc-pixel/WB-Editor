package com.example.data

import android.content.Context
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
import com.example.dsl.CursorStyle
import com.example.dsl.DslCompiler
import com.example.dsl.LlmPromptSpec
import com.example.dsl.StarterTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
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

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProjectEntity?

    @Query("SELECT COUNT(*) FROM projects")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(entities = [ProjectEntity::class], version = 1, exportSchema = false)
abstract class ScribeDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao

    companion object {
        fun create(context: Context): ScribeDatabase =
            Room.databaseBuilder(context.applicationContext, ScribeDatabase::class.java, "scribeforge.db")
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}

class ProjectRepository(
    private val context: Context,
    private val dao: ProjectDao
) {
    val allProjects: Flow<List<ProjectEntity>> = dao.observeAll()

    suspend fun ensureSeeded() = withContext(Dispatchers.IO) {
        if (dao.count() == 0) {
            val now = System.currentTimeMillis()
            LlmPromptSpec.starterTemplates.take(3).forEachIndexed { idx, tpl ->
                val compiled = DslCompiler.compile(tpl.script)
                dao.upsert(
                    ProjectEntity(
                        id = "seed_${tpl.id}",
                        title = tpl.title,
                        scriptContent = tpl.script,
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
            val compiled = DslCompiler.compile(template.script)
            val entity = ProjectEntity(
                id = id,
                title = customTitle ?: template.title,
                scriptContent = template.script,
                aspectRatio = template.aspectRatio,
                fps = compiled.fps,
                defaultCursor = CursorStyle.MARKER.dslName,
                durationMs = compiled.totalDurationNs / 1_000_000L,
                sceneCount = compiled.scenes.size,
                updatedAt = System.currentTimeMillis()
            )
            dao.upsert(entity)
            entity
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
        copy
    }

    suspend fun renameProject(project: ProjectEntity, newTitle: String) = withContext(Dispatchers.IO) {
        dao.upsert(project.copy(title = newTitle.trim().ifEmpty { project.title }, updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteProject(id: String) = withContext(Dispatchers.IO) {
        dao.deleteById(id)
        File(context.filesDir, "projects/$id").deleteRecursively()
    }

    suspend fun importSvgFromUri(projectId: String, uri: Uri, suggestedName: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext Result.failure(IllegalStateException("Could not open selected file"))
                val report = com.example.svg.SvgPreScanner.scan(bytes)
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
}
