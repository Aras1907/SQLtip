package com.sqltip.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalFocusManager
import com.sqltip.app.AppViewModel

@Composable
fun SandboxScreen(model: AppViewModel) {
    val editor = rememberEditor("sandbox", { model.draft("sandbox") ?: "SELECT * FROM products" }) { model.setDraft("sandbox", it) }
    val focus = LocalFocusManager.current
    fun run() {
        focus.clearFocus()
        model.runSandbox(editor.value.text)
    }
    Page("Sandbox", onClose = { model.back() }, bottom = { QuickInsert(editor, "Run query", ::run) }) {
        Text("Try anything. Every run starts from a fresh copy of the shop database.")
        SqlEditor(editor)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GameButton(if (model.busy) "Running..." else "Run", ::run, enabled = !model.busy)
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
