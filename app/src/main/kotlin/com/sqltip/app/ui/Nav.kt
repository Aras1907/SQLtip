package com.sqltip.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sqltip.app.AppViewModel

enum class Tab(val route: String, val label: String, val glyph: String) {
    LEARN("home", "Learn", Glyphs.LEARN),
    PRACTICE("practice", "Practice", Glyphs.PRACTICE),
    TROPHIES("trophies", "Trophies", Glyphs.TROPHY),
    PROFILE("profile", "Profile", Glyphs.PERSON),
}

/** A rail replaces the bottom bar on wide, landscape screens. */
@Composable
fun wide(): Boolean = LocalConfiguration.current.let { it.screenWidthDp >= 600 && it.screenWidthDp > it.screenHeightDp }

@Composable
private fun TabItem(model: AppViewModel, tab: Tab, modifier: Modifier) {
    val selected = model.route == tab.route
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.selectable(selected, role = Role.Tab) { model.tab(tab.route) }.testTag("tab-${tab.route}").heightIn(min = 56.dp).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // A filled pill marks the open tab, so it does not rest on colour alone.
        Column(
            Modifier.background(if (selected) colors.primary else colors.surfaceContainer, RoundedCornerShape(50))
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) { Glyph(tab.glyph, if (selected) colors.onPrimary else colors.onSurfaceVariant) }
        // Four labels cannot grow past this without being cut; screen readers get them whatever the size.
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, 1.3f))) {
            Text(
                tab.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (selected) colors.primary else colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun BottomTabs(model: AppViewModel) {
    Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            Tab.entries.forEach { TabItem(model, it, Modifier.weight(1f)) }
        }
    }
}

@Composable
fun SideRail(model: AppViewModel) {
    Column(
        Modifier.fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer).safeDrawingPadding().width(88.dp)
            .verticalScroll(rememberScrollState()).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Tab.entries.forEach { TabItem(model, it, Modifier.fillMaxWidth()) }
    }
}

/** The frame of the four tab screens. */
@Composable
fun TabPage(
    model: AppViewModel,
    title: String,
    header: (@Composable () -> Unit)? = null,
    scroll: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val wide = wide()
    Page(
        title,
        header = header,
        actions = { AccountButton(model) },
        rail = if (wide) ({ SideRail(model) }) else null,
        bottom = { if (!wide) BottomTabs(model) },
        scroll = scroll,
        content = content,
    )
}
