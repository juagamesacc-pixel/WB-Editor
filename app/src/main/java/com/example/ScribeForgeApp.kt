package com.example

import android.app.Application
import com.example.data.ProjectRepository
import com.example.data.ScribeDatabase
import com.example.svg.SvgAssetRepository
import java.io.File

class ScribeForgeApp : Application() {
    val database: ScribeDatabase by lazy { ScribeDatabase.create(this) }
    val projectRepository: ProjectRepository by lazy {
        ProjectRepository(this, database.projectDao())
    }
    val svgRepo: SvgAssetRepository by lazy {
        SvgAssetRepository { File(filesDir, "projects") }
    }
}
