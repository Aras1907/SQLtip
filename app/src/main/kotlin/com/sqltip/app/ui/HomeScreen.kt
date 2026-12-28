package com.sqltip.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel
import com.sqltip.app.content.Track
import com.sqltip.app.progress.Progress
import com.sqltip.app.progress.Rules

@Composable
fun Stars(count: Int) {
    Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "$count of 3 stars" }) {
        repeat(3) { i ->
            Icon(
                Icons.Filled.Star, contentDescription = null,
                tint = if (i < count) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

@Composable
fun LevelCard(progress: Progress, today: Long) {
    val xp = Rules.xp(progress)
    val level = Rules.level(xp)
    val from = Rules.levelStart(level)
    val to = Rules.levelStart(level + 1)
    val streak = Rules.streak(progress.activeDays.keys, today)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Level $level  ·  $xp XP  ·  $streak-day streak", style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(progress = { (xp - from).toFloat() / (to - from) }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
        Text("${to - xp} XP to level ${level + 1}", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PathRow(title: String, status: String, enabled: Boolean, done: Boolean, stars: Int? = null, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        colors = if (done) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors(),
    ) {
        Row(
            Modifier.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                when {
                    done -> Icons.Filled.CheckCircle
                    enabled -> Icons.Filled.PlayArrow
                    else -> Icons.Filled.Lock
                },
                contentDescription = null,
            )
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(status, style = MaterialTheme.typography.bodySmall)
            }
            if (stars != null && stars > 0) Stars(stars)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrackSwitch(track: String, choose: (String) -> Unit) {
    val tracks = listOf(Track.SQL to "SQL", Track.ANALYST to "Data analyst")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        tracks.forEachIndexed { i, (id, label) ->
            SegmentedButton(selected = track == id, onClick = { choose(id) }, shape = SegmentedButtonDefaults.itemShape(i, tracks.size)) { Text(label) }
        }
    }
}

@Composable
fun HomeScreen(model: AppViewModel) {
    val progress by model.repository.progress.collectAsState()
    val content = model.content
    Page(
        "SQLtip",
        actions = {
            TextButton(onClick = { model.open("sandbox") }) { Text("Sandbox") }
            IconButton(onClick = { model.open("profile") }) { Icon(Icons.Filled.Person, contentDescription = "Profile") }
        },
    ) {
        LevelCard(progress, model.today())
        TrackSwitch(model.track, model::chooseTrack)
        val review = Rules.reviewQueue(progress, content)
        if (review.isNotEmpty()) {
            PathRow("Daily review", "${review.size} to revisit from past mistakes", enabled = true, done = false) {
                model.open("review/" + review.joinToString(","))
            }
        }
        content.units(model.track).forEachIndexed { i, unit ->
            val unlocked = Rules.unitUnlocked(progress, content, unit.id)
            val complete = Rules.complete(progress, unit)
            val solved = Rules.solvedCount(progress, unit)
            val status = when {
                complete -> "Completed"
                unlocked -> "$solved of ${unit.exercises.size} solved"
                else -> "Locked"
            }
            PathRow("${i + 1}. ${unit.title}", status, unlocked, complete, Rules.stars(progress, unit)) { model.open("unit/${unit.id}") }
            content.exams.filter { it.units.last() == unit.id }.forEach { exam ->
                val open = Rules.examUnlocked(progress, content, exam)
                val record = progress.exams[exam.id]
                val state = when {
                    record?.passed == true -> "Medal earned · best ${record.best}%"
                    record != null -> "Best ${record.best}% · pass mark ${exam.passPercent}%"
                    open -> "${exam.questions.size} questions · ${exam.minutes} minutes"
                    else -> "Locked"
                }
                PathRow(exam.title, state, open, record?.passed == true) { model.open("exam/${exam.id}") }
            }
        }
    }
}
