package com.sqltip.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sqltip.app.content.Dataset
import com.sqltip.app.engine.Database
import com.sqltip.app.engine.QueryResult
import com.sqltip.app.engine.Sql
import com.sqltip.app.engine.TokenKind
import com.sqltip.app.engine.formatValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** True when the keyboard leaves very little height, as on a phone held sideways. */
@Composable
fun cramped(): Boolean =
    WindowInsets.ime.getBottom(LocalDensity.current) > 0 && LocalConfiguration.current.screenHeightDp < 480

val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp)

/**
 * Common page frame: a title bar with an optional close button, a body and a bar that stays above the keyboard.
 * [header] replaces the title bar; [rail] sits at the left edge. With [scroll] off the body places itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    onClose: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
    bottom: @Composable () -> Unit = {},
    scrollKey: Any? = title,
    header: (@Composable () -> Unit)? = null,
    rail: (@Composable () -> Unit)? = null,
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cramped = cramped()
    Row {
        rail?.invoke()
        Scaffold(
            modifier = Modifier.weight(1f).imePadding(),
            topBar = {
                when {
                    cramped -> Spacer(Modifier.statusBarsPadding())
                    header != null -> header()
                    else -> TopAppBar(
                        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
                        navigationIcon = {
                            if (onClose != null) IconButton(onClick = onClose) {
                                Icon(Icons.Filled.Close, contentDescription = "Close")
                            }
                        },
                        actions = { actions() },
                    )
                }
            },
            bottomBar = { Column(if (cramped) Modifier else Modifier.navigationBarsPadding()) { bottom() } },
        ) { padding ->
            val state = remember(scrollKey) { androidx.compose.foundation.ScrollState(0) }
            Column(
                Modifier.fillMaxSize().padding(padding)
                    .then(
                        if (scroll) Modifier.verticalScroll(state).padding(horizontal = 20.dp, vertical = if (cramped) 0.dp else 12.dp)
                        else Modifier
                    ).testTag("page"),
                verticalArrangement = if (scroll) Arrangement.spacedBy(16.dp) else Arrangement.Top,
                content = content,
            )
        }
    }
}

@Stable
class EditorState(initial: String, private val onText: (String) -> Unit) {
    var value by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
        private set
    var focused by mutableStateOf(false)

    fun update(next: TextFieldValue) {
        // Smart punctuation from keyboards would be a syntax error.
        val clean = next.copy(text = next.text.replace('‘', '\'').replace('’', '\'').replace('“', '"').replace('”', '"'))
        val changed = clean.text != value.text
        value = clean
        if (changed) onText(clean.text)
    }

    fun insert(snippet: String) {
        val start = value.selection.min
        val text = value.text.replaceRange(start, value.selection.max, snippet)
        update(TextFieldValue(text, TextRange(start + snippet.length)))
    }

    fun set(text: String) = update(TextFieldValue(text, TextRange(text.length)))
}

@Composable
fun rememberEditor(key: String, initial: () -> String, onText: (String) -> Unit): EditorState =
    remember(key) { EditorState(initial(), onText) }

private val snippets = listOf(
    "SELECT ", "FROM ", "WHERE ", "*", ", ", "'", "(", ")", "=", "<", ">", "AND ", "OR ", "JOIN ", "ON ",
    "GROUP BY ", "HAVING ", "ORDER BY ", "DESC", "LIMIT ", "COUNT(", "SUM(", "_", "%", ";", "||",
)

@Composable
fun QuickInsert(editor: EditorState?, runLabel: String? = null, onRun: () -> Unit = {}) {
    if (editor == null || !editor.focused) return
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Always visible, so a query can be run without closing the keyboard.
        if (runLabel != null) IconButton(onClick = onRun) {
            Icon(Icons.Filled.PlayArrow, contentDescription = runLabel, tint = MaterialTheme.colorScheme.primary)
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            snippets.forEach { s ->
            TextButton(onClick = { editor.insert(s) }, modifier = Modifier.widthIn(min = 48.dp)) {
                Text(s.trim(), style = mono)
            }
        }
        }
    }
}

@Composable
private fun highlighter(): VisualTransformation {
    val colors = MaterialTheme.colorScheme
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val string = if (dark) Color(0xFFE6C07B) else Color(0xFF8A4B00)
    val number = if (dark) Color(0xFF9CC4FF) else Color(0xFF1D4E9E)
    return remember(colors, dark) {
        VisualTransformation { text -> TransformedText(highlight(text.text, colors.primary, string, number, colors.onSurfaceVariant), OffsetMapping.Identity) }
    }
}

private fun highlight(sql: String, keyword: Color, string: Color, number: Color, comment: Color): AnnotatedString {
    val builder = AnnotatedString.Builder(sql)
    for (t in Sql.tokenize(sql)) {
        val style = when (t.kind) {
            TokenKind.KEYWORD -> SpanStyle(color = keyword, fontWeight = FontWeight.Bold)
            TokenKind.STRING -> SpanStyle(color = string)
            TokenKind.NUMBER -> SpanStyle(color = number)
            TokenKind.COMMENT -> SpanStyle(color = comment, fontStyle = FontStyle.Italic)
            else -> continue
        }
        builder.addStyle(style, t.start, t.start + t.text.length)
    }
    return builder.toAnnotatedString()
}

/** Text in which `backticked` parts are shown as code. */
fun rich(text: String): AnnotatedString = buildAnnotatedString {
    var done = 0
    for (match in Regex("`([^`]+)`").findAll(text)) {
        append(text.substring(done, match.range.first))
        withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(match.groupValues[1]) }
        done = match.range.last + 1
    }
    append(text.substring(done))
}

private val sqlKeyboard = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Ascii,
)

@Composable
fun SqlEditor(editor: EditorState, modifier: Modifier = Modifier, label: String = "Your SQL") {
    OutlinedTextField(
        value = editor.value,
        onValueChange = editor::update,
        modifier = modifier.fillMaxWidth().testTag("editor").onFocusChanged { editor.focused = it.isFocused },
        label = if (cramped()) null else ({ Text(label) }),
        textStyle = mono,
        minLines = if (cramped()) 1 else 4,
        maxLines = if (cramped()) 1 else Int.MAX_VALUE,
        visualTransformation = highlighter(),
        keyboardOptions = sqlKeyboard,
    )
}

@Composable
fun GapField(editor: EditorState, number: Int) {
    OutlinedTextField(
        value = editor.value,
        onValueChange = editor::update,
        modifier = Modifier.fillMaxWidth().testTag("gap$number").onFocusChanged { editor.focused = it.isFocused },
        label = { Text("Gap $number") },
        textStyle = mono,
        singleLine = true,
        keyboardOptions = sqlKeyboard,
    )
}

@Composable
fun NumberField(editor: EditorState, unit: String, onDone: () -> Unit) {
    OutlinedTextField(
        value = editor.value,
        onValueChange = editor::update,
        modifier = Modifier.fillMaxWidth().testTag("number").onFocusChanged { editor.focused = it.isFocused },
        label = { Text(if (unit.isEmpty()) "Your answer" else "Your answer ($unit)") },
        textStyle = mono,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )
}

@Composable
fun CodeBlock(sql: String) {
    val colors = MaterialTheme.colorScheme
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    Text(
        highlight(
            sql, colors.primary,
            if (dark) Color(0xFFE6C07B) else Color(0xFF8A4B00),
            if (dark) Color(0xFF9CC4FF) else Color(0xFF1D4E9E),
            colors.onSurfaceVariant,
        ),
        style = mono,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerHighest).padding(12.dp),
    )
}

@Composable
fun ResultTable(result: QueryResult, caption: String? = null, maxRows: Int = 50) {
    Column(Modifier.fillMaxWidth()) {
        if (caption != null) Text(caption, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 4.dp))
        val shown = result.rows.take(maxRows)
        val scale = LocalDensity.current.fontScale
        val widths = result.columns.indices.map { i ->
            val longest = maxOf(result.columns[i].length, shown.maxOfOrNull { formatValue(it[i]).length } ?: 4)
            (longest.coerceIn(3, 26) * 8.6f * scale + 16f).dp
        }
        Column(Modifier.horizontalScroll(rememberScrollState()).semantics { contentDescription = caption ?: "Result table" }) {
            Row { result.columns.forEachIndexed { i, c -> Cell(c, widths[i], true) } }
            HorizontalDivider(Modifier.width(widths.fold(0.dp) { a, b -> a + b }))
            shown.forEach { row -> Row { row.forEachIndexed { i, v -> Cell(formatValue(v), widths[i], false) } } }
        }
        val more = result.rows.size - shown.size
        if (result.rows.isEmpty()) Text("(no rows)", style = MaterialTheme.typography.bodySmall)
        if (more > 0) Text("$more more row(s) not shown", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Cell(text: String, width: androidx.compose.ui.unit.Dp, header: Boolean) {
    Text(
        text,
        style = mono.copy(fontSize = 13.sp, fontWeight = if (header) FontWeight.Bold else FontWeight.Normal),
        modifier = Modifier.width(width).padding(horizontal = 8.dp, vertical = 4.dp),
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchemaButton(dataset: Dataset) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Schema") }
    if (!open) return
    val tables by produceState(emptyList<com.sqltip.app.engine.TableInfo>(), dataset.id) {
        value = withContext(Dispatchers.Default) { Database(dataset).use { it.schema() } }
    }
    ModalBottomSheet(onDismissRequest = { open = false }) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(dataset.description, style = MaterialTheme.typography.bodyMedium)
            tables.forEach { table ->
                Column {
                    Text(table.name, style = MaterialTheme.typography.titleMedium)
                    Text(table.columns.joinToString(", "), style = mono.copy(fontSize = 12.sp))
                    Spacer(Modifier.padding(4.dp))
                    ResultTable(table.sample, "Sample rows of ${table.name}")
                }
            }
        }
    }
}
