package com.sqltip.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.sqltip.app.AppViewModel

@Composable
fun AppRoot(model: AppViewModel) = SqlTipTheme {
    Surface {
        val holder = rememberSaveableStateHolder()
        val route = model.route
        val argument = route.substringAfter('/', "")
        // Forget the state of screens that were closed, so reopening a unit starts at the next unsolved task.
        var previous by remember { mutableStateOf(model.stack) }
        LaunchedEffect(model.stack) {
            // Tabs keep their place; the map then scrolls only when the current level has changed.
            (previous - model.stack.toSet() - Tab.entries.map { it.route }.toSet()).forEach(holder::removeState)
            previous = model.stack
        }
        BackHandler(enabled = model.stack.size > 1) { model.back() }
        key(route) {
            holder.SaveableStateProvider(route) {
                when (route.substringBefore('/')) {
                    "unit" -> model.content.unit(argument)?.let { UnitScreen(model, it) } ?: HomeScreen(model)
                    "review" -> ReviewScreen(model, argument.split(','))
                    "exam" -> model.content.exam(argument)?.let { ExamScreen(model, it) } ?: HomeScreen(model)
                    "result" -> model.result?.let { ResultScreen(model, it) } ?: HomeScreen(model)
                    "practice" -> PracticeScreen(model)
                    "trophies" -> TrophiesScreen(model)
                    "profile" -> ProfileScreen(model)
                    "sandbox" -> SandboxScreen(model)
                    "login" -> LoginScreen(model, create = argument == "create")
                    else -> HomeScreen(model)
                }
            }
        }
    }
}
