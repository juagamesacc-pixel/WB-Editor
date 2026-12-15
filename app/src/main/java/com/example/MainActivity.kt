package com.example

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
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.ScribeForgeTheme
import com.example.ui.viewmodel.ProjectsViewModel
import com.example.ui.viewmodel.StudioViewModel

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
