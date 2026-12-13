// Port of POI/POIRelationsViewController.swift

package app.kwi.ui.poi

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.editor.localizedRoleLabel
import app.kwi.osm.GEOMETRY
import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmMember
import app.kwi.osm.OsmRelation
import app.kwi.presets.AppEnvironment
import app.kwi.presets.PresetFeature
import app.kwi.presets.PresetsDatabase
import app.kwi.presets.RegionInfoForLocation
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Disclosure
import app.kwi.ui.Kwi
import app.kwi.ui.MessageDisplay
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionFooter
import app.kwi.ui.SectionHeader
import app.kwi.util.tr
import app.kwi.util.trf
import kotlinx.coroutines.launch

/** The members of a relation that share a role */
class RelationRoleGroup(val role: String, val label: String, val members: List<Member>, val warning: String?) {
    class Member(val id: Int, val member: OsmMember, val isExpected: Boolean) {
        val obj: OsmBaseObject? get() = member.obj
        val identifier: String get() = "${member.type.string} ${member.ref}"
        val name: String? get() = member.obj?.friendlyDescription()
    }

    companion object {
        fun groups(relation: OsmRelation, feature: PresetFeature?, removed: Set<OsmMember>): List<RelationRoleGroup> {
            val presetRoles = feature?.relation?.memberRoles ?: emptyList()
            val roles = presetRoles.map { it.role }.toMutableList()
            val members = LinkedHashMap<String, MutableList<Member>>()
            relation.members.forEachIndexed { index, member ->
                if (removed.contains(member)) return@forEachIndexed
                val role = member.role ?: ""
                if (!roles.contains(role)) roles.add(role)
                var isExpected = true
                val obj = member.obj
                val presetRole = presetRoles.firstOrNull { it.role == role }
                if (obj != null && presetRole != null) isExpected = presetRole.accepts(obj)
                members.getOrPut(role) { ArrayList() }.add(Member(index, member, isExpected))
            }
            return roles.map { role ->
                val presetRole = presetRoles.firstOrNull { it.role == role }
                val count = members[role]?.size ?: 0
                val min = presetRole?.minCount
                val max = presetRole?.maxCount
                val warning = when {
                    min != null && count < min -> tr("Required")
                    max != null && count > max -> trf("At most %d", max)
                    else -> null
                }
                RelationRoleGroup(role, localizedRoleLabel(role, feature), members[role] ?: emptyList(), warning)
            }
        }
    }
}

/** A relation that an object belongs to, along with its role in that relation */
class RelationMembership(val id: Int, val relation: OsmRelation, val roleLabel: String) {
    companion object {
        fun memberships(obj: OsmBaseObject, relations: List<OsmRelation>, location: RegionInfoForLocation): List<RelationMembership> {
            val list = ArrayList<RelationMembership>()
            for (relation in relations) {
                val feature = PresetsDatabase.shared.presetFeatureMatching(relation.tags, GEOMETRY.RELATION, location, includeNSI = false)
                for (member in relation.members) {
                    if (member.obj === obj) list.add(RelationMembership(list.size, relation, localizedRoleLabel(member.role ?: "", feature)))
                }
            }
            return list
        }
    }
}

@Composable
fun RelationsPage(state: POIEditorState, @Suppress("UNUSED_PARAMETER") nav: NavStack, dismiss: () -> Unit) {
    val obj = state.selection ?: return
    var refresh by remember { mutableIntStateOf(0) }
    var isDownloading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    @Suppress("UNUSED_EXPRESSION")
    refresh

    val tags = state.keyValueDict
    val location = AppEnvironment.currentRegion
    val relation = obj.isRelation()
    val feature = PresetsDatabase.shared.presetFeatureMatching(tags, if (relation != null) GEOMETRY.RELATION else obj.geometry(), location, includeNSI = false)
    val removed = state.removedMembers
    val groups = if (relation != null) RelationRoleGroup.groups(relation, feature, removed) else emptyList()
    val canRemove = relation != null && feature?.relation != null && relation.members.count { !removed.contains(it) } > 1
    val canDownload = relation != null && relation.members.any { it.obj == null }
    val memberships = RelationMembership.memberships(obj, state.relationList, location)
    var collapsed by remember { mutableStateOf(groups.filter { it.members.size >= 5 }.map { it.role }.toSet()) }

    Column(Modifier.fillMaxSize()) {
        NavBar(
            if (relation != null) tr("Relation Members") else tr("Relation Member"),
            left = BarButton(tr("Cancel")) { dismiss() },
            right = listOf(
                BarButton(tr("Done"), enabled = state.isTagDictChanged(), bold = true) {
                    dismiss()
                    state.commitChanges()
                },
            ),
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            val featureType = feature?.localizedName
            val name = tags["name"]
            if (featureType != null || name != null) {
                item { SectionHeader(null) }
                if (featureType != null) item { InfoRow(tr("Type"), featureType) }
                if (name != null) item { InfoRow(PresetsDatabase.shared.presetFields["name"]?.localizedLabel ?: "Name", name) }
            }
            for (group in groups) {
                item(key = "g-" + group.role) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { collapsed = if (collapsed.contains(group.role)) collapsed - group.role else collapsed + group.role }
                            .padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            if (collapsed.contains(group.role)) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
                            null,
                            tint = Kwi.colors.secondaryLabel,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(group.label, color = Kwi.colors.secondaryLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("(${group.members.size})", color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
                        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                        if (group.warning != null) {
                            Icon(Icons.Filled.Warning, null, tint = Kwi.colors.orange, modifier = Modifier.size(16.dp))
                            Text(group.warning, color = Kwi.colors.orange, fontSize = 13.sp)
                        }
                    }
                }
                if (!collapsed.contains(group.role)) {
                    items(group.members, key = { "m-${group.role}-${it.id}" }) { member ->
                        SwipeToClear(enabled = canRemove, onClear = { state.removedMembers = state.removedMembers + member.member }) {
                            ObjectRow(
                                title = member.identifier,
                                titleSuffix = member.name,
                                obj = member.obj,
                                detail = if (member.isExpected) null else tr("Unexpected for this role"),
                                isWarning = !member.isExpected,
                            ) { o -> state.switchSelection(o, state.keyValueDict) }
                        }
                    }
                    if (group.members.isEmpty()) {
                        item { Cell { Text(tr("None"), color = Kwi.colors.secondaryLabel, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp)) } }
                    }
                    if (group === groups.last() && canDownload) {
                        item { SectionFooter(tr("You can navigate to a relation member only if it is already downloaded.\nThese members are marked with '>'.")) }
                    }
                }
            }
            if (canDownload && relation != null) {
                item { SectionHeader(null) }
                item {
                    Cell(onClick = if (isDownloading) null else ({
                        isDownloading = true
                        scope.launch {
                            try {
                                state.mapView.mapData.downloadMembers(relation)
                            } catch (e: Exception) {
                                MessageDisplay.showAlert(tr("Error"), e.message ?: e.toString())
                            }
                            state.mapView.editorLayer.setNeedsLayout()
                            isDownloading = false
                            refresh++
                        }
                    })) {
                        Text(tr("Download all members"), color = Kwi.colors.link, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(start = 20.dp))
                        if (isDownloading) CircularProgressIndicator(Modifier.padding(end = 16.dp).size(20.dp), strokeWidth = 2.dp)
                    }
                }
            }
            if (memberships.isNotEmpty()) {
                item { SectionHeader(tr("Member of")) }
                items(memberships, key = { "ms-${it.id}" }) { m ->
                    ObjectRow(m.relation.friendlyDescriptionWithDetails(), null, m.relation, m.roleLabel, false) { o ->
                        state.switchSelection(o, state.keyValueDict)
                    }
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Cell {
        Text(label, color = Kwi.colors.secondaryLabel, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp))
        Text(value, color = Kwi.colors.label, fontSize = 17.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(16.dp, 10.dp))
    }
}

@Composable
private fun ObjectRow(title: String, titleSuffix: String?, obj: OsmBaseObject?, detail: String?, isWarning: Boolean, onSelect: (OsmBaseObject) -> Unit) {
    Cell(onClick = obj?.let { { onSelect(it) } }) {
        Column(Modifier.weight(1f).padding(start = 20.dp, top = 8.dp, bottom = 8.dp)) {
            Row {
                Text(title, color = if (obj == null) Kwi.colors.secondaryLabel else Kwi.colors.label, fontSize = 17.sp)
                if (titleSuffix != null) Text("  $titleSuffix", color = Kwi.colors.secondaryLabel, fontSize = 17.sp, maxLines = 1)
            }
            if (detail != null) Text(detail, color = if (isWarning) Kwi.colors.orange else Kwi.colors.secondaryLabel, fontSize = 13.sp)
        }
        if (obj != null) Disclosure()
    }
}
