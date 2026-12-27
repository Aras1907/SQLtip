package com.sqltip.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel
import com.sqltip.app.progress.Rules

@Composable
fun SandboxScreen(model: AppViewModel) {
    val editor = rememberEditor("sandbox", { model.draft("sandbox") ?: "SELECT * FROM products" }) { model.setDraft("sandbox", it) }
    val focus = LocalFocusManager.current
    fun run() {
        focus.clearFocus()
        model.runSandbox(editor.value.text)
    }
    Page("Sandbox", onBack = { model.back() }, bottom = { QuickInsert(editor, "Run query", ::run) }) {
        Text("Try anything. Every run starts from a fresh copy of the shop database.")
        SqlEditor(editor)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !model.busy, onClick = ::run) {
                Text(if (model.busy) "Running..." else "Run")
            }
            OutlinedButton(onClick = { editor.set("") }) { Text("Clear") }
            SchemaButton(model.content.dataset("shop"))
        }
        model.sandbox?.let { out ->
            Text(
                rich((if (out.failed) "Error: " else "") + out.message),
                color = if (out.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            out.result?.let { ResultTable(it, maxRows = 100) }
        }
    }
}

@Composable
private fun Achievement(title: String, description: String, earned: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (earned) Icons.Filled.CheckCircle else Icons.Filled.Lock,
            contentDescription = if (earned) "Earned" else "Not yet earned",
            tint = if (earned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        )
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun ProfileScreen(model: AppViewModel) {
    val progress by model.repository.progress.collectAsState()
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    Page("Profile", onBack = { model.back() }) {
        LevelCard(progress, model.today())
        val total = model.content.units.sumOf { it.exercises.size }
        val solved = model.content.units.sumOf { Rules.solvedCount(progress, it) }
        Text("Exercises solved: $solved of $total")
        Text("Longest streak: ${Rules.longestStreak(progress.activeDays.keys)} day(s)")
        HorizontalDivider()
        Text("Exam medals", style = MaterialTheme.typography.titleMedium)
        model.content.exams.forEach { exam ->
            val record = progress.exams[exam.id]
            Achievement(
                "${exam.title.removeSuffix(" exam")} medal",
                record?.let { "Best score ${it.best}%" } ?: "Not attempted",
                record?.passed == true,
            )
        }
        HorizontalDivider()
        Text("Badges", style = MaterialTheme.typography.titleMedium)
        Rules.badges(progress, model.content).forEach { Achievement(it.title, it.description, it.earned) }
        HorizontalDivider()
        if (model.sync != null) {
            AccountSection(model, model.sync)
            HorizontalDivider()
        }
        OutlinedButton(onClick = { confirmReset = true }, modifier = Modifier.padding(bottom = 16.dp)) { Text("Reset progress") }
    }
    val signedIn = model.sync?.account?.collectAsState()?.value?.user != null
    if (confirmReset) Confirm(
        "Reset all progress?",
        "XP, streak, stars, medals and badges will be erased. This cannot be undone." +
            if (signedIn) " This also resets your account on all your devices." else "", "Reset", "Cancel",
        onDismiss = { confirmReset = false },
    ) {
        confirmReset = false
        model.resetProgress()
    }
}
