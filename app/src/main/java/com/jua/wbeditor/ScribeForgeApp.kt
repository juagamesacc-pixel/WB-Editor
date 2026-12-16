package com.jua.wbeditor

import android.app.Application
import com.jua.wbeditor.data.OverrideSettingsRepository
import com.jua.wbeditor.data.ProjectRepository
import com.jua.wbeditor.data.ScribeDatabase
import com.jua.wbeditor.mcp.AndroidMcpBackend
import com.jua.wbeditor.mcp.McpServerController
import com.jua.wbeditor.mcp.McpToolRegistry
import com.jua.wbeditor.mcp.ScreenshotRenderer
import com.jua.wbeditor.svg.SvgAssetRepository
import java.io.File

class ScribeForgeApp : Application() {
    val database: ScribeDatabase by lazy { ScribeDatabase.create(this) }
    val overrideSettingsRepository: OverrideSettingsRepository by lazy {
        OverrideSettingsRepository(this)
    }
    val projectRepository: ProjectRepository by lazy {
        ProjectRepository(this, database.projectDao(), overrideSettingsRepository)
    }
    val svgRepo: SvgAssetRepository by lazy {
        SvgAssetRepository { File(filesDir, "projects") }
    }
    val screenshotRenderer: ScreenshotRenderer by lazy {
        ScreenshotRenderer(this, svgRepo, overrideSettingsRepository)
    }
    val mcpToolRegistry: McpToolRegistry by lazy {
        McpToolRegistry(AndroidMcpBackend(this, projectRepository, svgRepo, screenshotRenderer, overrideSettingsRepository))
    }

    override fun onCreate() {
        super.onCreate()
        McpServerController.syncInitialState(this)
    }
}
