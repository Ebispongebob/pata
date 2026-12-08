package com.pata.android.app

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pata.android.feature.notes.NotesScreen
import com.pata.android.feature.search.SearchScreen
import com.pata.android.feature.search.TagViewScreen
import com.pata.android.feature.settings.SettingsScreen
import com.pata.android.feature.tasks.TaskInspectorSheet
import com.pata.android.feature.tasks.TasksScreen
import com.pata.android.feature.today.TodayScreen
import com.pata.android.ui.theme.PataColors
import com.pata.android.ui.theme.PataLogo
import com.pata.android.ui.theme.PataTheme
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PataApp(container: PataContainer) {
    val settings by container.settingsStore.settings.collectAsState()
    val health by container.vaultEngine.health.collectAsState()

    PataTheme(
        themeMode = settings.themeMode,
        accentColorHex = settings.accentColorHex
    ) {
        val navController = rememberNavController()
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = navBackStackEntry?.destination?.route
        val isMainTabRoute = MainTab.entries.any { it.route == currentRoute }

        val snackbarHostState = remember { SnackbarHostState() }
        val coroutineScope = rememberCoroutineScope()

        var selectedDateIso by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
        var selectedNoteId by rememberSaveable { mutableStateOf<String?>(null) }
        var inspectedTaskId by rememberSaveable { mutableStateOf<String?>(null) }
        var lastSearchQuery by rememberSaveable { mutableStateOf("") }

        val showMessage: (String) -> Unit = { msg ->
            coroutineScope.launch {
                snackbarHostState.showSnackbar(msg)
            }
        }

        val mainTabRoutes = remember { MainTab.entries.map { it.route }.toSet() }

        val navigateToMainTab: (MainTab) -> Unit = { tab ->
            // 先弹出搜索/标签/设置等辅助路由，避免被 popUpTo(saveState = true) 保存进主 Tab 栈并在 restoreState 时停留于子页面
            while (navController.currentDestination?.route !in mainTabRoutes) {
                if (!navController.popBackStack()) break
            }
            if (navController.currentDestination?.route != tab.route) {
                navController.navigate(tab.route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
                if (navController.currentDestination?.route != tab.route) {
                    navController.popBackStack(tab.route, inclusive = false)
                }
            }
        }

        val openNote: (String) -> Unit = { noteId ->
            selectedNoteId = noteId
            inspectedTaskId = null
            navigateToMainTab(MainTab.NOTES)
        }

        val openDay: (LocalDate) -> Unit = { date ->
            selectedDateIso = date.toString()
            navigateToMainTab(MainTab.TODAY)
        }

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isMainTabRoute) {
                                PataLogo(size = 24.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = when {
                                    currentRoute == MainTab.TODAY.route -> "Today"
                                    currentRoute == MainTab.TASKS.route -> "Tasks"
                                    currentRoute == MainTab.NOTES.route -> "Notes"
                                    currentRoute == PataRoutes.SEARCH -> "搜索"
                                    currentRoute == PataRoutes.SETTINGS -> "设置"
                                    currentRoute?.startsWith("tag/") == true -> "标签"
                                    else -> "啪嗒"
                                }
                            )
                        }
                    },
                    navigationIcon = {
                        if (!isMainTabRoute) {
                            IconButton(onClick = { navController.popBackStack() }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "返回"
                                )
                            }
                        }
                    },
                    actions = {
                        if (health.hasIssues) {
                            IconButton(
                                onClick = {
                                    val count = health.parseErrors.size + health.danglingRefs.size
                                    showMessage("Vault 检测到 $count 项健康异常，请在设置中查看或重扫")
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.WarningAmber,
                                    contentDescription = "Vault 健康异常",
                                    tint = PataColors.SemanticWarning
                                )
                            }
                        }
                        if (currentRoute != PataRoutes.SEARCH) {
                            IconButton(onClick = { navController.navigate(PataRoutes.SEARCH) }) {
                                Icon(
                                    imageVector = Icons.Outlined.Search,
                                    contentDescription = "全局搜索"
                                )
                            }
                        }
                        if (currentRoute != PataRoutes.SETTINGS) {
                            IconButton(onClick = { navController.navigate(PataRoutes.SETTINGS) }) {
                                Icon(
                                    imageVector = Icons.Outlined.Settings,
                                    contentDescription = "设置"
                                )
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (isMainTabRoute) {
                    NavigationBar {
                        MainTab.entries.forEach { tab ->
                            val selected = currentRoute == tab.route
                            val icon = when (tab) {
                                MainTab.TODAY -> Icons.Outlined.Today
                                MainTab.TASKS -> Icons.Outlined.CheckBox
                                MainTab.NOTES -> Icons.Outlined.Description
                            }
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToMainTab(tab) },
                                icon = { Icon(imageVector = icon, contentDescription = tab.label) },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = MainTab.TODAY.route,
                modifier = Modifier
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
            ) {
                composable(MainTab.TODAY.route) {
                    TodayScreen(
                        vaultEngine = container.vaultEngine,
                        selectedDate = LocalDate.parse(selectedDateIso),
                        onSelectDate = { selectedDateIso = it.toString() },
                        onOpenTaskInspector = { inspectedTaskId = it },
                        onOpenNote = openNote,
                        onShowMessage = showMessage
                    )
                }

                composable(MainTab.TASKS.route) {
                    TasksScreen(
                        vaultEngine = container.vaultEngine,
                        onOpenTaskInspector = { inspectedTaskId = it },
                        onOpenTag = { navController.navigate(PataRoutes.tag(it)) },
                        onShowMessage = showMessage
                    )
                }

                composable(MainTab.NOTES.route) {
                    NotesScreen(
                        vaultEngine = container.vaultEngine,
                        asrEngine = container.asrEngine,
                        audioPlayer = container.audioPlayer,
                        settingsStore = container.settingsStore,
                        selectedNoteId = selectedNoteId,
                        onSelectNote = { selectedNoteId = it },
                        onOpenTaskInspector = { inspectedTaskId = it },
                        onOpenSettingsForAsrKey = { navController.navigate(PataRoutes.SETTINGS) },
                        onShowMessage = showMessage
                    )
                }

                composable(PataRoutes.SEARCH) {
                    SearchScreen(
                        vaultEngine = container.vaultEngine,
                        query = lastSearchQuery,
                        onQueryChange = { lastSearchQuery = it },
                        onOpenTaskInspector = { inspectedTaskId = it },
                        onOpenNote = openNote,
                        onOpenDay = openDay,
                        onOpenTag = { navController.navigate(PataRoutes.tag(it)) },
                        onBack = { navController.popBackStack() }
                    )
                }

                composable(
                    route = PataRoutes.TAG_PATTERN,
                    arguments = listOf(navArgument("tagName") { type = NavType.StringType })
                ) { backStackEntry ->
                    val tagName = backStackEntry.arguments?.getString("tagName").orEmpty()
                    TagViewScreen(
                        tagName = tagName,
                        vaultEngine = container.vaultEngine,
                        onOpenTaskInspector = { inspectedTaskId = it },
                        onOpenNote = openNote,
                        onOpenDay = openDay,
                        onBack = { navController.popBackStack() }
                    )
                }

                composable(PataRoutes.SETTINGS) {
                    SettingsScreen(
                        settingsStore = container.settingsStore,
                        vaultEngine = container.vaultEngine,
                        onBack = { navController.popBackStack() },
                        onShowMessage = showMessage
                    )
                }
            }
        }

        // 全局唯一 Task Inspector Sheet（阶段 13 规则）
        val activeTaskId = inspectedTaskId
        if (activeTaskId != null) {
            TaskInspectorSheet(
                taskId = activeTaskId,
                vaultEngine = container.vaultEngine,
                onDismiss = { inspectedTaskId = null },
                onOpenNote = openNote,
                onOpenTag = { tag ->
                    inspectedTaskId = null
                    navController.navigate(PataRoutes.tag(tag))
                },
                onShowMessage = showMessage
            )
        }
    }
}
