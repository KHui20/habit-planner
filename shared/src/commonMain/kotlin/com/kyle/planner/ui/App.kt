package com.kyle.planner.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.kyle.planner.AppInfo
import com.kyle.planner.data.DatabaseOpenException
import com.kyle.planner.ui.model.AppEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

private const val MAX_LABEL_SCALE = 1.3f

/**
 * The whole app. [createEnv] opens the database (it does disk work, so it runs off the main thread); a splash
 * shows until it is ready, then the four tabs and the item pages.
 */
@Composable
fun App(
    darkTheme: Boolean = isSystemInDarkTheme(),
    createEnv: suspend () -> AppEnv,
) {
    PlannerTheme(darkTheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            var env by remember { mutableStateOf<AppEnv?>(null) }
            var failure by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                try {
                    env = withContext(Dispatchers.Default) { createEnv() }
                } catch (e: DatabaseOpenException) {
                    failure = e.message
                }
            }
            val ready = env
            when {
                ready != null -> Shell(ready)
                failure != null -> OpenFailed(failure.orEmpty())
                else -> Splash()
            }
        }
    }
}

/** Shown instead of the app when the database could not be opened safely (a failed upgrade or backup, D24). */
@Composable
private fun OpenFailed(message: String) {
    Box(Modifier.fillMaxSize().padding(24.dp).testTag(UiTags.OPEN_FAILED), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${AppInfo.NAME} could not open its data", style = MaterialTheme.typography.titleLarge)
            Text(message, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Splash() {
    Box(Modifier.fillMaxSize().testTag(UiTags.SPLASH), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(AppInfo.NAME, style = MaterialTheme.typography.headlineMedium)
            CircularProgressIndicator(Modifier.padding(top = 16.dp))
        }
    }
}

/** Saves the item-page back stack as "id|date;id|date". */
val DetailStackSaver: Saver<List<DetailRef>, String> =
    Saver(
        save = { stack -> stack.joinToString(";") { it.itemId + "|" + it.date } },
        restore = { text ->
            text.split(";").filter { it.isNotEmpty() }.map {
                val (id, date) = it.split("|")
                DetailRef(id, LocalDate.parse(date))
            }
        },
    )

@Composable
private fun Shell(env: AppEnv) {
    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    var stack by rememberSaveable(stateSaver = DetailStackSaver) { mutableStateOf(emptyList<DetailRef>()) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val actions = remember { UiActions(scope, snackbar) }
    val tabs = rememberSaveableStateHolder()
    val back = { stack = stack.dropLast(1) }
    val open = { id: String, date: LocalDate -> stack = stack + DetailRef(id, date) }
    SystemBackHandler(stack.isNotEmpty(), back)
    CompositionLocalProvider(LocalActions provides actions) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = { if (stack.isEmpty()) BottomBar(tab) { tab = it } },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                val top = stack.lastOrNull()
                if (top != null) {
                    ItemDetailScreen(env, top, back, open)
                } else {
                    tabs.SaveableStateProvider(tab.name) { TabContent(env, tab, open) }
                }
            }
        }
    }
}

@Composable
private fun TabContent(
    env: AppEnv,
    tab: Tab,
    open: (String, LocalDate) -> Unit,
) {
    when (tab) {
        Tab.TODAY -> TodayScreen(env, open)
        Tab.PLAN -> PlanScreen(env, open)
        Tab.STATS -> StatsScreen(env)
        Tab.SETTINGS -> SettingsScreen(env)
    }
}

/** The label size of the bottom bar: the normal one, shrunk so it never grows past 1.3x the base size. */
@Composable
private fun cappedLabelSize(): TextUnit {
    val base = MaterialTheme.typography.labelMedium.fontSize
    val scale = LocalDensity.current.fontScale
    return if (scale <= MAX_LABEL_SCALE) base else base * (MAX_LABEL_SCALE / scale)
}

@Composable
private fun BottomBar(
    selected: Tab,
    onSelect: (Tab) -> Unit,
) {
    val size = cappedLabelSize()
    NavigationBar {
        Tab.entries.forEach { t ->
            NavigationBarItem(
                selected = t == selected,
                onClick = { onSelect(t) },
                icon = { Icon(t.icon, null) },
                label = { Text(t.label, fontSize = size) },
                modifier = Modifier.testTag(t.tag),
            )
        }
    }
}
