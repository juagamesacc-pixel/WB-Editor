package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ScribeForgeApp
import com.example.data.ProjectEntity
import com.example.dsl.LlmPromptSpec
import com.example.dsl.StarterTemplate
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ProjectsViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = (application as ScribeForgeApp).projectRepository

    val projects: StateFlow<List<ProjectEntity>> = repo.allProjects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mcpState = com.example.mcp.McpStateBus.state

    val templates: List<StarterTemplate> = LlmPromptSpec.starterTemplates

    init {
        viewModelScope.launch {
            repo.ensureSeeded()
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
        viewModelScope.launch { repo.deleteProject(projectId) }
    }
}
