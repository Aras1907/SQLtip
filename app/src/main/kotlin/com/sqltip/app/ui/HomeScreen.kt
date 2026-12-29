package com.sqltip.app.ui

import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel
import com.sqltip.app.content.Content
import com.sqltip.app.content.CourseUnit
import com.sqltip.app.content.Exam
import com.sqltip.app.content.Track
import com.sqltip.app.progress.Progress
import com.sqltip.app.progress.Rules

private sealed interface MapItem {
    val key: String

    data class Banner(val number: Int, val exam: String?, val name: String, val done: Int, val total: Int) : MapItem {
        override val key get() = "chapter$number"
    }

    /** [step] counts nodes along the track and picks the sideways offset; [previous] is the node the path comes from. */
    data class Node(
        val id: String, val exam: String?, val unit: CourseUnit?, val boss: Exam?, val step: Int, val previous: String?,
    ) : MapItem {
        override val key get() = id
    }
}

private val wind = floatArrayOf(0f, .6f, 1f, .6f, 0f, -.6f, -1f, -.6f)

private fun mapItems(progress: Progress, content: Content, track: String): List<MapItem> {
    val out = mutableListOf<MapItem>()
    var step = 0
    var number = 0
    Rules.chapters(content, track).forEachIndexed { c, chapter ->
        val exam = chapter.exam
        val total = chapter.units.sumOf { it.exercises.size }
        val done = chapter.units.sumOf { Rules.solvedCount(progress, it) }
        out += MapItem.Banner(c + 1, exam?.id, exam?.title?.removeSuffix(" exam") ?: "Extra", done, total)
        chapter.units.forEachIndexed { i, unit ->
            number++
            out += MapItem.Node(unit.id, exam?.id, unit, null, step++, chapter.units.getOrNull(i - 1)?.id)
        }
        if (exam != null) out += MapItem.Node(exam.id, exam.id, null, exam, step++, chapter.units.lastOrNull()?.id)
    }
    return out
}

@Composable
private fun Hud(progress: Progress, today: Long, modifier: Modifier = Modifier, account: @Composable () -> Unit) {
    val xp = Rules.xp(progress)
    val level = Rules.level(xp)
    val from = Rules.levelStart(level)
    val to = Rules.levelStart(level + 1)
    val streak = Rules.streak(progress.activeDays.keys, today)
    val colors = MaterialTheme.colorScheme
    // With large text the account button moves to its own line instead of squeezing the figures.
    FlowRow(
        modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.semantics(mergeDescendants = true) { contentDescription = "Level $level, $xp XP, ${to - xp} XP to level ${level + 1}, $streak-day streak" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LevelRing(level, (xp - from).toFloat() / (to - from), 48.dp)
            Column(Modifier.clearAndSetSemantics {}) {
                Text("$xp XP", style = MaterialTheme.typography.titleMedium)
                Text("${to - xp} to level ${level + 1}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Row(Modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Glyph(Glyphs.FLAME, if (streak > 0) accentOf("analyst-pro").fill else colors.outline, 28.dp)
                Text("$streak", style = MaterialTheme.typography.titleLarge)
            }
        }
        account()
    }
}

@Composable
fun LevelRing(level: Int, progress: Float, size: Dp) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = 5.dp.toPx()
            val inset = Offset(width / 2, width / 2)
            val arc = androidx.compose.ui.geometry.Size(this.size.width - width, this.size.height - width)
            drawArc(colors.surfaceContainerHighest, 0f, 360f, false, inset, arc, style = Stroke(width))
            // A round cap would draw a dot for an empty arc.
            if (progress > 0f) drawArc(colors.primary, -90f, 360f * progress, false, inset, arc, style = Stroke(width, cap = StrokeCap.Round))
        }
        Text("$level", style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}

@Composable
private fun TrackSwitch(track: String, choose: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val entry: @Composable (String, String, Modifier) -> Unit = { id, label, size ->
            val selected = track == id
            Box(
                size.clip(RoundedCornerShape(12.dp))
                    .background(if (selected) colors.surfaceContainerLow else colors.surfaceContainerHighest)
                    .then(if (selected) Modifier.border(2.dp, colors.primary, RoundedCornerShape(12.dp)) else Modifier)
                    .selectable(selected, role = Role.RadioButton) { choose(id) }
                    .padding(vertical = 12.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall, color = if (selected) colors.primary else colors.onSurfaceVariant)
            }
    }
    val tracks = listOf(Track.SQL to "SQL", Track.ANALYST to "Analyst", Track.POWERBI to "Power BI")
    val box = modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        .background(colors.surfaceContainerHighest, RoundedCornerShape(16.dp)).padding(4.dp)
    // With very large text three names no longer fit side by side on a narrow screen.
    if (LocalDensity.current.fontScale > 1.5f && !wide()) Column(box.selectableGroup()) {
        tracks.forEach { (id, label) -> entry(id, label, Modifier.fillMaxWidth()) }
    } else Row(box.height(IntrinsicSize.Min).selectableGroup()) {
        tracks.forEach { (id, label) -> entry(id, label, Modifier.weight(1f).fillMaxHeight()) }
    }
}

@Composable
private fun Banner(item: MapItem.Banner) {
    val accent = accentOf(item.exam)
    Column(
        Modifier.padding(horizontal = 20.dp, vertical = 10.dp).widthIn(max = 560.dp).fillMaxWidth()
            .background(accent.edge, RoundedCornerShape(20.dp)).padding(bottom = 4.dp)
            .background(accent.fill, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { heading() },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Chapter ${item.number} · ${item.name}", Modifier.weight(1f), color = accent.on, style = MaterialTheme.typography.titleMedium)
            Text("${item.done}/${item.total}", color = accent.on, style = MaterialTheme.typography.titleMedium)
        }
        Bar(item.done.toFloat() / item.total, accent.on, track = accent.edge)
    }
}

private val EDGE = 6.dp

private enum class NodeState { DONE, CURRENT, OPEN, LOCKED }

@Composable
private fun MapNode(item: MapItem.Node, progress: Progress, content: Content, current: String?, onClick: () -> Unit) {
    val accent = accentOf(item.exam)
    val colors = MaterialTheme.colorScheme
    val unit = item.unit
    val boss = item.boss
    val locked = Rules.lockReason(progress, content, item.id) != null
    val done = if (unit != null) Rules.complete(progress, unit) else Rules.passed(progress, item.id)
    val state = when {
        done -> NodeState.DONE
        item.id == current -> NodeState.CURRENT
        locked -> NodeState.LOCKED
        else -> NodeState.OPEN
    }
    val node = when {
        boss != null -> 108.dp
        state == NodeState.CURRENT -> 84.dp
        else -> 68.dp
    }
    // The bubble above the current node grows with the text size.
    val top = if (state == NodeState.CURRENT) with(LocalDensity.current) { 20.sp.toDp() } + 28.dp else 4.dp
    val title = if (unit != null) "${content.units(unit.track).indexOf(unit) + 1}. ${unit.title}" else boss!!.title
    val stars = if (unit != null) Rules.stars(progress, unit) else 0
    val record = progress.exams[item.id]
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val label = minOf(180.dp, maxWidth * .56f)
        val amp = ((maxWidth - label) / 2 - 4.dp).coerceIn(0.dp, 110.dp)
        fun x(step: Int) = amp * wind[step.mod(wind.size)]
        val here = x(item.step)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (item.previous != null) {
            val walked = content.unit(item.previous)?.let { Rules.complete(progress, it) } ?: Rules.passed(progress, item.previous)
            val from = x(item.step - 1)
            val dot = if (walked) accent.fill else colors.outlineVariant
            // Three whole dots between the node above and this one, so they never run behind a label or bubble.
            Canvas(Modifier.fillMaxWidth().height(44.dp)) {
                for (i in 1..3) {
                    val at = from + (here - from) * (i / 4f)
                    drawCircle(dot, 5.dp.toPx(), Offset(size.width / 2 + at.toPx(), size.height * i / 4f))
                }
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.offset(x = here).width(label)
                    .clickable(onClickLabel = "Open", role = Role.Button, onClick = onClick)
                    .testTag("node-${item.id}")
                    .semantics {
                        stateDescription = when (state) {
                            NodeState.DONE -> if (unit != null) "Completed" else "Passed"
                            NodeState.CURRENT -> "Current level"
                            NodeState.OPEN -> "Open"
                            NodeState.LOCKED -> "Locked"
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.height(top + node + EDGE), contentAlignment = Alignment.BottomCenter) {
                    if (state == NodeState.CURRENT) {
                        Bubble(
                            if (boss != null) "BOSS" else if (Rules.solvedCount(progress, unit!!) == 0) "START" else "CONTINUE",
                            accent, Modifier.align(Alignment.TopCenter),
                        )
                        Box(Modifier.padding(bottom = EDGE)) { Pulse(node, accent, if (boss != null) RoundedCornerShape(32.dp) else CircleShape) }
                    }
                    NodeFace(state, boss, node, accent)
                }
                // Room for the pulse ring.
                if (state == NodeState.CURRENT) Spacer(Modifier.height(10.dp))
                if (stars > 0) Box(Modifier.background(colors.background, RoundedCornerShape(10.dp)).padding(horizontal = 6.dp)) { Stars(stars, 20.dp, accent = accent) }
                Text(
                    title, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall,
                    color = if (state == NodeState.LOCKED) colors.onSurfaceVariant else colors.onSurface,
                    // The pill keeps the title readable where the path runs behind it.
                    modifier = Modifier.background(colors.background.copy(alpha = .9f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                )
                if (boss != null && record != null) Text(
                    "Best ${record.best}%", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.background(colors.background.copy(alpha = .9f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp),
                )
                Spacer(Modifier.height(2.dp))
            }
            if (state == NodeState.CURRENT) {
                // Beside the node, on the side with more room.
                val side = if (here > 0.dp) -1 else 1
                Mascot(Mood.IDLE, 56.dp, Modifier.offset(x = here + (node / 2 + 36.dp) * side, y = top + node - 56.dp))
            }
        }
        }
    }
}

@Composable
private fun Bubble(text: String, accent: Accent, modifier: Modifier) {
    Text(
        text, color = accent.fill, style = MaterialTheme.typography.labelLarge, maxLines = 1,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(12.dp))
            .border(2.dp, accent.fill, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

/** A slow ring round the current node. Only composed while the node is on screen. */
@Composable
private fun Pulse(node: Dp, accent: Accent, shape: androidx.compose.ui.graphics.Shape) {
    if (reducedMotion()) {
        Box(Modifier.size(node).graphicsLayer { scaleX = 1.16f; scaleY = 1.16f }.border(4.dp, accent.fill.copy(alpha = .4f), shape))
        return
    }
    val t = rememberInfiniteTransition(label = "pulse").animateFloat(0f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Restart), label = "pulse")
    Box(
        Modifier.size(node).graphicsLayer {
            scaleX = 1f + t.value * .35f
            scaleY = scaleX
            alpha = 1f - t.value
        }.border(4.dp, accent.fill, shape)
    )
}

@Composable
private fun NodeFace(state: NodeState, boss: Exam?, size: Dp, accent: Accent) {
    val colors = MaterialTheme.colorScheme
    val locked = state == NodeState.LOCKED
    val face = when {
        locked -> colors.surfaceContainerHighest
        boss != null -> accent.soft
        else -> accent.fill
    }
    val edge = if (locked) colors.outlineVariant else accent.edge
    val shape = if (boss != null) RoundedCornerShape(32.dp) else CircleShape
    Box(Modifier.size(size, size + EDGE)) {
    // The edge is the same shape lying a little lower, so a round node stays round.
    Box(Modifier.offset(y = EDGE).size(size).background(edge, shape))
    Box(Modifier.size(size).background(face, shape), contentAlignment = Alignment.Center) {
        if (boss != null) {
            if (locked) {
                Glyph(Glyphs.LOCK, colors.onSurfaceVariant, 40.dp)
            } else {
                Mascot(if (state == NodeState.DONE) Mood.DEFEATED else Mood.IDLE, size * .78f, boss = accent)
                if (state == NodeState.DONE) Box(Modifier.align(Alignment.BottomEnd).size(34.dp).background(accent.fill, CircleShape), contentAlignment = Alignment.Center) {
                    Glyph(Glyphs.TROPHY, accent.on, 22.dp)
                }
            }
        } else {
            Glyph(
                when (state) {
                    NodeState.DONE -> Glyphs.CHECK
                    NodeState.LOCKED -> Glyphs.LOCK
                    else -> Glyphs.PLAY
                },
                if (locked) colors.onSurfaceVariant else accent.on, size * .42f,
            )
        }
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NodeSheet(model: AppViewModel, item: MapItem.Node, progress: Progress, dismiss: () -> Unit) {
    val content = model.content
    val unit = item.unit
    val reason = Rules.lockReason(progress, content, item.id)
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Accented(item.exam) {
            Column(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp).testTag("sheet"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(unit?.title ?: item.boss!!.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                if (unit != null && reason == null) {
                    val solved = Rules.solvedCount(progress, unit)
                    Text("$solved of ${unit.exercises.size} solved")
                    Bar(solved.toFloat() / unit.exercises.size, LocalAccent.current.fill)
                    if (Rules.complete(progress, unit)) Stars(Rules.stars(progress, unit), 32.dp)
                    if (unit.advice.isNotEmpty()) Text(unit.advice, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (reason != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Glyph(Glyphs.LOCK, MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(reason, style = MaterialTheme.typography.titleMedium)
                    }
                } else if (unit != null) {
                    val solved = Rules.solvedCount(progress, unit)
                    GameButton(
                        when (solved) {
                            0 -> "Start"
                            unit.exercises.size -> "Practise again"
                            else -> "Continue"
                        },
                        onClick = { dismiss(); model.open("unit/${unit.id}") },
                        modifier = Modifier.fillMaxWidth().testTag("sheet-start"),
                    )
                }
            }
        }
    }
}

@Composable
private fun Welcome(first: CourseUnit) {
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 8.dp).widthIn(max = 560.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Mascot(Mood.HAPPY, 64.dp)
        Column {
            Text(if (first.track == Track.POWERBI) "Learn Power BI by doing it" else "Learn SQL by writing it", style = MaterialTheme.typography.titleMedium)
            Text("Tap the first level to begin.", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun HomeScreen(model: AppViewModel) {
    val progress by model.repository.progress.collectAsState()
    val content = model.content
    val track = model.track
    // A short, wide screen has no height for two rows above the map.
    // With larger text they no longer fit beside each other, and the switch goes below as on a tall screen.
    val oneRow = wide() && LocalConfiguration.current.screenWidthDp >= 640 * LocalDensity.current.fontScale
    val header: @Composable () -> Unit = {
        if (oneRow) Row(verticalAlignment = Alignment.Bottom) {
            Hud(progress, model.today(), Modifier.weight(1f)) {}
            TrackSwitch(track, model::chooseTrack, Modifier.width(if (LocalConfiguration.current.screenWidthDp < 720) 264.dp else 300.dp).padding(bottom = 4.dp))
            Box(Modifier.padding(end = 8.dp, bottom = 8.dp)) { AccountButton(model) }
        } else Hud(progress, model.today()) { AccountButton(model) }
    }
    TabPage(model, "SQLtip", header = header, scroll = false) {
        if (!oneRow) TrackSwitch(track, model::chooseTrack, Modifier.fillMaxWidth())
        val items = mapItems(progress, content, track)
        val current = Rules.current(progress, content, track)
        val newcomer = progress.solved.isEmpty()
        val head = (if (newcomer) 1 else 0) + (if (track == Track.POWERBI) 1 else 0)
        // The map opens at the current level, keeping its chapter banner in sight when that level is the chapter's first.
        val at = items.indexOfFirst { it.key == current }.let { i -> if (i <= 1) 0 else if (items[i - 1] is MapItem.Banner) i - 1 + head else i + head }
        var shownAt by rememberSaveable(track) { mutableStateOf<String?>(null) }
        val list = androidx.compose.runtime.key(track) { rememberLazyListState(at) }
        LaunchedEffect(current, track) {
            if (shownAt != null && shownAt != current) list.scrollToItem(at)
            shownAt = current
        }
        var sheet by rememberSaveable { mutableStateOf<String?>(null) }
        LazyColumn(Modifier.fillMaxSize().testTag("map"), state = list, horizontalAlignment = Alignment.CenterHorizontally) {
            if (track == Track.POWERBI) item("note") {
                Text(
                    "Practise the real tasks of Power BI in small simulations. Power BI Desktop is free and runs on Windows. SQLtip is not affiliated with Microsoft.",
                    Modifier.widthIn(max = 560.dp).padding(horizontal = 20.dp, vertical = 4.dp).testTag("note"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
            if (newcomer) item("welcome") { Welcome(content.units(track).first()) }
            items(items.size, key = { items[it].key }, contentType = { items[it]::class }) { i ->
                when (val item = items[i]) {
                    is MapItem.Banner -> Banner(item)
                    is MapItem.Node -> Box(Modifier.widthIn(max = 560.dp)) {
                        MapNode(item, progress, content, current) {
                            // An open exam has its own intro screen, so it needs no sheet.
                            if (item.boss != null && Rules.lockReason(progress, content, item.id) == null) model.open("exam/${item.id}")
                            else sheet = item.id
                        }
                    }
                }
            }
            item("end") { Spacer(Modifier.height(24.dp)) }
        }
        items.filterIsInstance<MapItem.Node>().firstOrNull { it.id == sheet }?.let { NodeSheet(model, it, progress) { sheet = null } }
    }
}
