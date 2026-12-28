package com.sqltip.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel
import com.sqltip.app.progress.Quest
import com.sqltip.app.progress.Rules

@Composable
private fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })

@Composable
private fun QuestRow(quest: Quest) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().testTag("quest-${quest.id}").semantics(mergeDescendants = true) {
            stateDescription = if (quest.complete) "Done" else "${quest.done} of ${quest.target}"
        },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(36.dp).background(if (quest.complete) colors.primary else colors.surfaceContainerHighest, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Glyph(if (quest.complete) Glyphs.CHECK else Glyphs.STAR, if (quest.complete) colors.onPrimary else colors.onSurfaceVariant, 20.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(quest.title, style = MaterialTheme.typography.titleSmall)
            Bar(quest.done.toFloat() / quest.target, colors.primary)
        }
        Text("${quest.done}/${quest.target}", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun PracticeScreen(model: AppViewModel) {
    val progress by model.repository.progress.collectAsState()
    val review = Rules.reviewQueue(progress, model.content)
    val (from, to) = model.dayBounds()
    TabPage(model, "Practice") {
        GameCard(Modifier.testTag("review")) {
            Heading("Daily review")
            if (review.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Mascot(Mood.IDLE, 56.dp)
                Text("Nothing to review. Mistakes come back here.")
            } else {
                Text("${review.size} to revisit from past mistakes")
                GameButton("Start review", { model.open("review/" + review.joinToString(",")) }, Modifier.fillMaxWidth())
            }
        }
        val quests = Rules.quests(progress, model.content, from, to)
        if (quests.isNotEmpty()) GameCard {
            Heading("Today's quests")
            quests.forEach { QuestRow(it) }
        }
        GameCard {
            Heading("Sandbox")
            Text("Try any query on the shop database.")
            GameButton("Open sandbox", { model.open("sandbox") }, Modifier.fillMaxWidth().testTag("open-sandbox"), secondary = true)
        }
    }
}

/** An earned medal is filled; one still to earn is an outline-grey silhouette with a lock. */
@Composable
private fun Medal(title: String, detail: String, earned: Boolean, glyph: String, accent: Accent, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    GameCard(
        modifier.semantics(mergeDescendants = true) { stateDescription = if (earned) "Earned" else "Not yet earned" },
        color = if (earned) accent.soft else colors.surfaceContainerLow,
        edge = if (earned) accent.fill else colors.outlineVariant,
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(56.dp).background(if (earned) accent.fill else colors.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
                Glyph(if (earned) glyph else Glyphs.LOCK, if (earned) accent.on else colors.onSurfaceVariant, 32.dp)
            }
            Text(title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            Text(detail, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun TrophiesScreen(model: AppViewModel) {
    val progress by model.repository.progress.collectAsState()
    TabPage(model, "Trophies") {
        Text("Longest streak: ${Rules.longestStreak(progress.activeDays.keys)} day(s)", style = MaterialTheme.typography.titleMedium)
        Heading("Boss trophies")
        Grid(model.content.exams) { exam, modifier ->
            val record = progress.exams[exam.id]
            Medal(
                "${exam.title.removeSuffix(" exam")} medal",
                when {
                    record == null -> "Beat the boss"
                    else -> "Best score ${record.best}%"
                },
                record?.passed == true, Glyphs.TROPHY, accentOf(exam.id), modifier,
            )
        }
        Heading("Badges")
        Grid(Rules.badges(progress, model.content)) { badge, modifier ->
            Medal(badge.title, badge.description, badge.earned, Glyphs.STAR, accentOf("gold"), modifier)
        }
    }
}

/** Two or more columns, one at large font sizes on narrow screens. */
@Composable
private fun <T> Grid(items: List<T>, cell: @Composable (T, Modifier) -> Unit) {
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val columns = if (width / scale < 280) 1 else if (width >= 600) 3 else 2
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { cell(it, Modifier.weight(1f)) }
                repeat(columns - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun ProfileScreen(model: AppViewModel) {
    val progress by model.repository.progress.collectAsState()
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    TabPage(model, "Profile") {
        val xp = Rules.xp(progress)
        val level = Rules.level(xp)
        val from = Rules.levelStart(level)
        val to = Rules.levelStart(level + 1)
        GameCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LevelRing(level, (xp - from).toFloat() / (to - from), 64.dp)
                Column {
                    Text(Rules.rank(level), style = MaterialTheme.typography.headlineSmall)
                    Text("Level $level  ·  $xp XP", style = MaterialTheme.typography.titleMedium)
                    Text("${to - xp} XP to level ${level + 1}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        // Directly under the rank, so that logging in is easy to find.
        if (model.sync != null) GameCard(Modifier.testTag("account")) { AccountSection(model, model.sync) }
        val total = model.content.units.sumOf { it.exercises.size }
        val solved = model.content.units.sumOf { Rules.solvedCount(progress, it) }
        Text("Exercises solved: $solved of $total")
        Text("Current streak: ${Rules.streak(progress.activeDays.keys, model.today())} day(s)")
        Text("Longest streak: ${Rules.longestStreak(progress.activeDays.keys)} day(s)")
        GameButton("Reset progress", { confirmReset = true }, secondary = true)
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
