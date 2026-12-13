// Port of Shared/CustomViews/TagMergeView.swift

package app.kwi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.util.tr

/** How the user arrived at the sheet */
enum class TagMergeSource {
    paste,
    nodeDrag;

    val subtitleFormat: String get() = if (this == paste) tr("Pasting onto %@") else tr("Dragged node joining %@")
    val currentHeader: String get() = if (this == paste) tr("On object") else tr("Target node")
    val incomingHeader: String get() = if (this == paste) tr("Clipboard") else tr("Dragged node")
}

class TagMergeModel(val current: Map<String, String>, val incoming: Map<String, String>) {
    enum class Side { current, incoming }
    enum class Mode { merge, replace }
    enum class Status {
        kept, changed, added, notAdded, removed;

        val isChange get() = this == changed || this == added || this == removed
    }

    class Row(val key: String, val current: String?, val incoming: String?) {
        val isIdentical = current == incoming
    }

    val allRows: List<Row> = (current.keys + incoming.keys).toSortedSet().map { Row(it, current[it], incoming[it]) }
    val conflictRows: List<Row> get() = allRows.filter { !it.isIdentical }
    val choice = mutableStateMapOf<String, Side>().apply { putAll(defaultChoice(allRows.filter { !it.isIdentical }, Mode.merge)) }
    var preferredMode by mutableStateOf(Mode.merge)

    val selectedTags: Map<String, String>
        get() {
            val result = HashMap(current)
            for (row in conflictRows) {
                val value = if (choice[row.key] == Side.incoming) row.incoming else row.current
                if (value != null) result[row.key] = value else result.remove(row.key)
            }
            return result
        }

    val activeMode: Mode?
        get() {
            val c = choice.toMap()
            if (c == defaultChoice(conflictRows, preferredMode)) return preferredMode
            return Mode.entries.firstOrNull { it != preferredMode && c == defaultChoice(conflictRows, it) }
        }

    fun apply(mode: Mode) {
        preferredMode = mode
        choice.clear()
        choice.putAll(defaultChoice(conflictRows, mode))
    }

    fun status(row: Row): Status {
        val useIncoming = choice[row.key] == Side.incoming
        if (row.current == null) return if (useIncoming) Status.added else Status.notAdded
        if (row.incoming == null) return if (useIncoming) Status.removed else Status.kept
        return if (useIncoming) Status.changed else Status.kept
    }

    companion object {
        private fun defaultChoice(rows: List<Row>, mode: Mode): Map<String, Side> = rows.associate { row ->
            row.key to when (mode) {
                Mode.merge -> if (row.incoming != null) Side.incoming else Side.current
                Mode.replace -> Side.incoming
            }
        }
    }
}

@Composable
fun TagMergeView(model: TagMergeModel, source: TagMergeSource, objectName: String, completion: (Map<String, String>?) -> Unit) {
    val c = Kwi.colors
    Column(Modifier.fillMaxSize().background(c.groupedBackground).windowInsetsPadding(WindowInsets.statusBars)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp)) {
            Text(tr("Cancel"), color = c.link, fontSize = 17.sp, modifier = Modifier.align(Alignment.CenterStart).clickable { completion(null) }.padding(vertical = 10.dp))
            Text(tr("Merge Tags"), color = c.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            Text(
                tr("Done"),
                color = c.link,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.CenterEnd).clickable { completion(model.selectedTags) }.padding(vertical = 10.dp),
            )
        }
        Text(
            source.subtitleFormat.replace("%@", objectName),
            color = c.secondaryLabel,
            fontSize = 13.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp),
        )
        Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PresetButton(tr("Merge"), model.activeMode == TagMergeModel.Mode.merge, Modifier.weight(1f)) { model.apply(TagMergeModel.Mode.merge) }
            PresetButton(tr("Replace"), model.activeMode == TagMergeModel.Mode.replace, Modifier.weight(1f)) { model.apply(TagMergeModel.Mode.replace) }
        }
        Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (h in listOf(source.currentHeader, source.incomingHeader)) {
                Text(h.uppercase(), color = c.secondaryLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            }
        }
        HorizontalDivider(color = c.separator)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (row in model.allRows) {
                if (row.isIdentical) IdenticalRow(row) else ConflictRow(model, row)
            }
        }
    }
}

@Composable
private fun PresetButton(title: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Kwi.colors
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(if (active) c.link.copy(alpha = 0.15f) else androidx.compose.ui.graphics.Color.Transparent)
            .border(if (active) 1.5.dp else 1.dp, c.link, shape)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (active) Icon(Icons.Filled.Check, null, tint = c.link, modifier = Modifier.padding(end = 6.dp).size(16.dp))
        Text(title, color = c.link, fontSize = 15.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
    }
}

private fun statusLabel(s: TagMergeModel.Status) = when (s) {
    TagMergeModel.Status.kept -> tr("Keep")
    TagMergeModel.Status.changed -> tr("Change")
    TagMergeModel.Status.added -> tr("Add")
    TagMergeModel.Status.notAdded -> tr("Skip")
    TagMergeModel.Status.removed -> tr("Remove")
}

@Composable
private fun ConflictRow(model: TagMergeModel, row: TagMergeModel.Row) {
    val c = Kwi.colors
    val status = model.status(row)
    val statusColor = when (status) {
        TagMergeModel.Status.kept, TagMergeModel.Status.notAdded -> c.secondaryLabel
        TagMergeModel.Status.changed -> c.orange
        TagMergeModel.Status.added -> c.green
        TagMergeModel.Status.removed -> c.red
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            Text(row.key, color = c.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(statusLabel(status), color = statusColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (side in TagMergeModel.Side.entries) {
                val value = if (side == TagMergeModel.Side.current) row.current else row.incoming
                val selected = model.choice[row.key] == side
                val shape = RoundedCornerShape(10.dp)
                Row(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .clip(shape)
                        .background(if (selected) c.link.copy(alpha = 0.15f) else c.cellBackground)
                        .then(if (selected) Modifier else Modifier.border(1.dp, c.separator, shape))
                        .clickable { model.choice[row.key] = side }
                        .padding(horizontal = 10.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        if (selected) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                        null,
                        tint = if (selected) c.link else c.tertiaryLabel,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        value ?: tr("(none)"),
                        color = if (value == null) c.secondaryLabel else c.label,
                        fontStyle = if (value == null) FontStyle.Italic else FontStyle.Normal,
                        fontSize = 16.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun IdenticalRow(row: TagMergeModel.Row) {
    val c = Kwi.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            Text(row.key, color = c.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(tr("Keep"), color = c.secondaryLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            row.current ?: "",
            color = c.secondaryLabel,
            fontSize = 16.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.cellBackground).padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

fun presentTagMerge(
    current: Map<String, String>,
    incoming: Map<String, String>,
    objectName: String,
    source: TagMergeSource,
    completion: (Map<String, String>?) -> Unit,
) {
    val model = TagMergeModel(current, incoming)
    var done = false
    Modals.present { dismiss ->
        androidx.activity.compose.BackHandler {
            if (!done) {
                done = true
                dismiss()
                completion(null)
            }
        }
        TagMergeView(model, source, objectName) { tags ->
            if (!done) {
                done = true
                dismiss()
                completion(tags)
            }
        }
    }
}
