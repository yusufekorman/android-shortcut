package dev.androidshortcut.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.androidshortcut.App
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
fun AppNav(openShortcut: MutableStateFlow<String?>) {
    val nav = rememberNavController()
    val pendingImport by App.instance.pendingImport.collectAsStateWithLifecycle()
    val pendingOpen by openShortcut.collectAsStateWithLifecycle()
    var importPayload by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pendingImport) {
        pendingImport?.let {
            importPayload = it
            App.instance.pendingImport.value = null
            nav.navigate("import")
        }
    }
    LaunchedEffect(pendingOpen) {
        pendingOpen?.let {
            openShortcut.value = null
            nav.navigate("detail/$it")
        }
    }

    NavHost(navController = nav, startDestination = "list") {
        composable("list") {
            ListScreen(
                onOpen = { nav.navigate("detail/$it") },
                onEdit = { nav.navigate("editor?id=$it") },
                onNew = { nav.navigate("editor?template=$it") },
                onRuns = { nav.navigate("runs") },
                onSettings = { nav.navigate("settings") },
            )
        }
        composable("detail/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
            DetailScreen(
                id = entry.arguments?.getString("id")!!,
                onBack = { nav.popBackStack() },
                onEdit = { nav.navigate("editor?id=$it") },
            )
        }
        composable(
            "editor?id={id}&template={template}",
            arguments = listOf(
                navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("template") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            val id = entry.arguments?.getString("id")
            EditorScreen(
                id = id,
                templateId = entry.arguments?.getString("template"),
                onBack = { nav.popBackStack() },
                onSaved = { savedId ->
                    nav.popBackStack()
                    if (id == null) nav.navigate("detail/$savedId")
                },
            )
        }
        composable("import") {
            ImportScreen(importPayload) { savedId ->
                nav.popBackStack()
                if (savedId != null) nav.navigate("detail/$savedId")
            }
        }
        composable("runs") { RunsScreen(onBack = { nav.popBackStack() }) }
        composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
    }
}
