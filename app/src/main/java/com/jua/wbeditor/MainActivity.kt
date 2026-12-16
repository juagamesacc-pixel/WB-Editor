package com.jua.wbeditor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.jua.wbeditor.ui.screens.ProjectsScreen
import com.jua.wbeditor.ui.screens.StudioScreen
import com.jua.wbeditor.ui.theme.ScribeForgeTheme
import com.jua.wbeditor.ui.viewmodel.ProjectsViewModel
import com.jua.wbeditor.ui.viewmodel.StudioViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ScribeForgeTheme {
                ScribeForgeNavHost()
            }
        }
    }
}

@Composable
private fun ScribeForgeNavHost() {
    val navController = rememberNavController()
    val projectsVm: ProjectsViewModel = viewModel()

    NavHost(
        navController = navController,
        startDestination = "projects"
    ) {
        composable("projects") {
            ProjectsScreen(
                viewModel = projectsVm,
                onOpenProject = { projectId ->
                    navController.navigate("studio/$projectId")
                }
            )
        }
        composable(
            route = "studio/{projectId}",
            arguments = listOf(navArgument("projectId") { type = NavType.StringType })
        ) { backStackEntry ->
            val projectId = backStackEntry.arguments?.getString("projectId") ?: return@composable
            val studioVm: StudioViewModel = viewModel(backStackEntry)
            StudioScreen(
                projectId = projectId,
                viewModel = studioVm,
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}
