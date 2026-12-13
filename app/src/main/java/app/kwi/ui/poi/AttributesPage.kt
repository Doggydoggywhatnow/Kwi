// Port of POI/POIAttributesViewController.swift

package app.kwi.ui.poi

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.osm.OSM_SERVER
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmWay
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Disclosure
import app.kwi.ui.Kwi
import app.kwi.ui.MessageDisplay
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionHeader
import app.kwi.util.tr
import app.kwi.util.trf
import java.text.DateFormat

private class AttributeRow(val title: String, val value: String, val url: String? = null, val copyable: Boolean = false)

@Composable
fun AttributesPage(state: POIEditorState, @Suppress("UNUSED_PARAMETER") nav: NavStack, dismiss: () -> Unit) {
    val obj = state.mapView.selectedPrimary
    val title = when (obj) {
        is OsmNode -> tr("Node Attributes")
        is OsmWay -> tr("Way Attributes")
        is OsmRelation -> tr("Relation Attributes")
        else -> tr("Attributes")
    }
    val sections = ArrayList<List<AttributeRow>>()
    if (obj != null) {
        val server = OSM_SERVER.serverURL
        val type = obj.osmType.string
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        sections.add(
            listOf(
                AttributeRow(tr("Identifier"), "${obj.ident}", if (obj.ident > 0) "$server$type/${obj.ident}" else null),
                AttributeRow(tr("User"), obj.user, if (obj.user.isNotEmpty()) "${server}user/${enc(obj.user)}" else null),
                AttributeRow(tr("UID"), "${obj.uid}"),
                AttributeRow(tr("Modified"), DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(obj.dateForTimestamp())),
                AttributeRow(tr("Version"), "${obj.version}", if (obj.ident > 0) "$server$type/${obj.ident}/history" else null),
                AttributeRow(tr("Changeset"), "${obj.changeset}", if (obj.ident > 0) "${server}changeset/${obj.changeset}" else null),
            ),
        )
        when (obj) {
            is OsmNode -> sections.add(listOf(AttributeRow(tr("Lat/Lon"), "${obj.latLon.lat},${obj.latLon.lon}", copyable = true)))
            is OsmWay -> {
                val len = obj.lengthInMeters()
                val nodes = obj.nodes.size
                val lengthText = if (len >= 10) {
                    trf("%ld meters, %ld nodes", len.toInt(), nodes)
                } else {
                    trf("%.1f meters, %ld nodes", len, nodes)
                }
                val rows = arrayListOf(AttributeRow(tr("Length"), lengthText, copyable = true))
                if (obj.isClosed()) rows.add(AttributeRow(tr("Area"), trf("%.0f m^2", obj.areaInSquareMeters() ?: 0.0), copyable = true))
                sections.add(rows)
                sections.add(
                    obj.nodes.map { node ->
                        var name = node.friendlyDescription()
                        name = if (!name.startsWith("(")) "$name (${node.ident})" else "${node.ident}"
                        AttributeRow(tr("Node"), name, copyable = true)
                    },
                )
            }
            is OsmRelation -> {}
        }
    }

    Column(Modifier.fillMaxSize()) {
        NavBar(
            title,
            left = BarButton(tr("Cancel")) { dismiss() },
            right = listOf(
                BarButton(tr("Done"), enabled = state.isTagDictChanged(), bold = true) {
                    dismiss()
                    state.commitChanges()
                },
            ),
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            for (section in sections) {
                item { SectionHeader(null) }
                items(section) { row -> AttributeCell(row) }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AttributeCell(row: AttributeRow) {
    Cell(
        modifier = Modifier.combinedClickable(
            enabled = row.url != null || row.copyable,
            onClick = { row.url?.let { ValueFieldHooks.openUrl(it) } },
            onLongClick = if (row.copyable) ({ MessageDisplay.clipboardText = row.value }) else null,
        ),
    ) {
        Text(row.title, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp, end = 10.dp))
        Text(
            row.value,
            color = Kwi.colors.secondaryLabel,
            fontSize = 17.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f).padding(vertical = 10.dp, horizontal = if (row.url != null) 0.dp else 16.dp),
        )
        if (row.url != null) Disclosure()
    }
}
