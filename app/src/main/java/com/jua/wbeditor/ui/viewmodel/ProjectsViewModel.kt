package com.jua.wbeditor.ui.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jua.wbeditor.ScribeForgeApp
import com.jua.wbeditor.data.ProjectEntity
import com.jua.wbeditor.dsl.CursorStyle
import com.jua.wbeditor.dsl.LlmPromptSpec
import com.jua.wbeditor.dsl.StarterTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ProjectsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ScribeForgeApp
    private val repo = app.projectRepository
    private val thumbDispatcher = Dispatchers.Default.limitedParallelism(2)
    private val thumbDir = File(app.cacheDir, "thumbs")
    private val renderedVersions = mutableMapOf<String, Long>()

    val projects: StateFlow<List<ProjectEntity>> = repo.allProjects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _thumbnails = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val thumbnails: StateFlow<Map<String, Bitmap>> = _thumbnails.asStateFlow()

    val mcpState = com.jua.wbeditor.mcp.McpStateBus.state

    val templates: List<StarterTemplate> = LlmPromptSpec.starterTemplates

    init {
        viewModelScope.launch {
            repo.ensureSeeded()
        }
        viewModelScope.launch {
            projects.collectLatest { list ->
                refreshThumbnails(list)
            }
        }
        viewModelScope.launch {
            app.overrideSettingsRepository.settingsScript.collectLatest {
                renderedVersions.clear()
                withContext(Dispatchers.IO) {
                    thumbDir.listFiles()?.forEach { it.delete() }
                }
                _thumbnails.value = emptyMap()
                refreshThumbnails(projects.value)
            }
        }
    }

    val overrideSettingsScript: StateFlow<String> = app.overrideSettingsRepository.settingsScript
    val overrideSettingsParsed = app.overrideSettingsRepository.parsedResult

    fun saveOverrideSettings(script: String) {
        app.overrideSettingsRepository.saveScript(script)
    }

    fun resetOverrideSettings(): String {
        return app.overrideSettingsRepository.resetToDefault()
    }

    private suspend fun refreshThumbnails(list: List<ProjectEntity>) {
        withContext(Dispatchers.IO) {
            if (!thumbDir.exists()) thumbDir.mkdirs()
        }
        val activeIds = list.mapTo(HashSet()) { it.id }
        renderedVersions.keys.retainAll(activeIds)
        _thumbnails.update { current -> current.filterKeys { it in activeIds } }

        for (project in list) {
            if (renderedVersions[project.id] == project.updatedAt && _thumbnails.value.containsKey(project.id)) {
                continue
            }
            val cacheFile = File(thumbDir, "${project.id}_${project.updatedAt}.png")
            val cachedBmp = withContext(Dispatchers.IO) {
                if (cacheFile.isFile) BitmapFactory.decodeFile(cacheFile.absolutePath) else null
            }
            val bmp = cachedBmp ?: withContext(thumbDispatcher) {
                app.screenshotRenderer.renderThumbnailBitmap(
                    projectId = project.id,
                    scriptSource = project.scriptContent,
                    defaultCursorOverride = CursorStyle.fromDsl(project.defaultCursor),
                    requestedWidth = 240
                )?.also { generated ->
                    runCatching {
                        thumbDir.listFiles { f -> f.name.startsWith("${project.id}_") }?.forEach { it.delete() }
                        cacheFile.outputStream().use { out ->
                            generated.compress(Bitmap.CompressFormat.PNG, 90, out)
                        }
                    }
                }
            }
            if (bmp != null) {
                renderedVersions[project.id] = project.updatedAt
                _thumbnails.update { it + (project.id to bmp) }
            }
        }
    }

    fun createFromTemplate(template: StarterTemplate, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val entity = repo.createFromTemplate(template)
            onCreated(entity.id)
        }
    }

    fun duplicate(project: ProjectEntity) {
        viewModelScope.launch { repo.duplicateProject(project) }
    }

    fun rename(project: ProjectEntity, newTitle: String) {
        viewModelScope.launch { repo.renameProject(project, newTitle) }
    }

    fun delete(projectId: String) {
        viewModelScope.launch {
            repo.deleteProject(projectId)
            withContext(Dispatchers.IO) {
                thumbDir.listFiles { f -> f.name.startsWith("${projectId}_") }?.forEach { it.delete() }
            }
            renderedVersions.remove(projectId)
            _thumbnails.update { it - projectId }
        }
    }
}

