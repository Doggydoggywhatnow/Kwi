// Port of Upload/UploadViewController.swift and Upload/XmlEditorViewController.swift

package app.kwi.ui.upload

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.KwiApplication
import app.kwi.map.MapViewState
import app.kwi.osm.ConnectedObjects
import app.kwi.osm.OSM_SERVER
import app.kwi.osm.OSM_TYPE
import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmExtendedIdentifier
import app.kwi.osm.OsmMapData
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmWay
import app.kwi.osm.OsmXmlGenerator
import app.kwi.presets.PresetLanguages
import app.kwi.ui.AlertAction
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionHeader
import app.kwi.ui.poi.PlainTextField
import app.kwi.ui.poi.ValueFieldHooks
import app.kwi.ui.settings.LoginPage
import app.kwi.util.MostRecentlyUsed
import app.kwi.util.OSMRect
import app.kwi.util.RichText
import app.kwi.util.UrlSessionError
import app.kwi.util.UserPrefs
import app.kwi.util.XmlDocument
import app.kwi.util.tr
import app.kwi.util.trf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

val generatorString: String get() = "${KwiApplication.appName} ${KwiApplication.appVersion}"

private fun sanitizedURL(urlString: String): String {
    val sensitive = setOf("token", "auth", "api_key", "access_token", "connectid", "signature")
    val q = urlString.indexOf('?')
    if (q < 0) return urlString
    val items = urlString.substring(q + 1).split("&").map { item ->
        val eq = item.indexOf('=')
        val name = if (eq < 0) item else item.substring(0, eq)
        if (sensitive.contains(name.lowercase())) "$name={$name}" else item
    }
    return urlString.substring(0, q + 1) + items.joinToString("&")
}

fun presentUpload(mainView: MainViewController) {
    Modals.presentNav { nav, dismiss -> UploadPage(mainView, nav, dismiss) }
}

fun presentUploadError(message: String) {
    MessageDisplay.presentAlert(tr("Unable to upload changes"), message, listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
}

fun flashChangeset(changesetID: Long) {
    MessageDisplay.flashMessage(null, trf("Changes saved in changeset %@", changesetID.toString()))
}

/** The state of the upload page: groups of connected changes the user can select */
private class UploadModel(val mainView: MainViewController) {
    val mapData: OsmMapData = mainView.mapView.mapData
    var connectedGroups by mutableStateOf<List<ConnectedObjects>>(emptyList())
    var selected by mutableStateOf<Set<Int>>(emptySet())
    var untagged by mutableStateOf<Set<Int>>(emptySet())
    val conflictMessages = mutableStateMapOf<Int, Pair<String, OsmExtendedIdentifier>>()
    var pendingChangesetID: Long? = null
    var hiddenWarning = false

    fun conflict(groupIndex: Int) = conflictMessages[connectedGroups[groupIndex].minGroupId]

    fun reload() {
        connectedGroups = mapData.undoManager.connectedObjects()
        untagged = groupIndicesWithUntaggedObjects()
        val conflicts = connectedGroups.indices.filter { conflictMessages[connectedGroups[it].minGroupId] != null }.toSet()
        selected = nearbyGroupIndices() - untagged - conflicts
        hiddenWarning = selected.size + untagged.size + conflicts.size < connectedGroups.size
    }

    val selectable: Set<Int> get() = connectedGroups.indices.filter { !untagged.contains(it) && conflict(it) == null }.toSet()
    val isAllSelected: Boolean get() = selectable.isNotEmpty() && selected.containsAll(selectable)
    val selectedGroups: List<ConnectedObjects> get() = connectedGroups.indices.filter { selected.contains(it) }.map { connectedGroups[it] }

    private fun nearbyGroupIndices(): Set<Int> {
        val count = connectedGroups.size
        if (count <= 1) return connectedGroups.indices.toSet()
        val expand = 0.005
        val boxes: List<OSMRect?> = connectedGroups.map { group ->
            val uploadable = group.objects.filter { if (it.deleted) it.ident > 0 else it.isModified }
            val first = uploadable.firstOrNull() ?: return@map null
            val bbox = uploadable.fold(first.boundingBox) { acc, o -> acc.union(o.boundingBox) }
            OSMRect(bbox.origin.x - expand, bbox.origin.y - expand, bbox.size.width + 2 * expand, bbox.size.height + 2 * expand)
        }
        val parent = IntArray(count) { it }
        fun find(x0: Int): Int {
            var x = x0
            while (parent[x] != x) x = parent[x]
            return x
        }
        for (i in 0 until count) for (j in i + 1 until count) {
            val bi = boxes[i] ?: continue
            val bj = boxes[j] ?: continue
            if (bi.intersectsRect(bj)) parent[find(i)] = find(j)
        }
        val mostRecent = connectedGroups.indices.maxByOrNull { connectedGroups[it].undoGroups.maxOrNull() ?: 0 } ?: 0
        val root = find(mostRecent)
        return connectedGroups.indices.filter { find(it) == root }.toSet()
    }

    private fun groupIndicesWithUntaggedObjects(): Set<Int> = connectedGroups.indices.filter { i ->
        connectedGroups[i].objects.any { obj ->
            if (obj.deleted) return@any false
            if (obj is OsmNode && obj.wayCount > 0) return@any false
            if (obj is OsmWay && obj.isMultipolygonMember()) return@any false
            obj.tags.isEmpty()
        }
    }.toSet()

    fun summaryLabel(group: ConnectedObjects): String {
        val doc = OsmXmlGenerator.createXmlFor(group.objects, generatorString) ?: return ""
        val (n, w, r) = OsmXmlGenerator.objectCounts(doc)
        val parts = ArrayList<String>()
        if (n > 0) parts.add(if (n == 1) "1 node" else "$n nodes")
        if (w > 0) parts.add(if (w == 1) "1 way" else "$w ways")
        if (r > 0) parts.add(if (r == 1) "1 relation" else "$r relations")
        return parts.joinToString(", ")
    }

    fun groupText(group: ConnectedObjects): RichText? {
        val doc = OsmXmlGenerator.createXmlFor(group.objects, generatorString) ?: return null
        val primary = HashMap<Long, String>()
        val parentWayNames = HashMap<Long, String>()
        for (obj in group.objects) {
            if (obj.tags.isNotEmpty()) {
                val (name, feature) = obj.friendlyDescriptionWithFeature()
                primary[obj.ident] = if (name != null) "$name ($feature)" else feature
            } else if (obj is OsmNode && obj.wayCount > 0) {
                mapData.waysContaining(obj).firstOrNull()?.let { way ->
                    val (name, feature) = way.friendlyDescriptionWithFeature()
                    parentWayNames[obj.ident] = if (name != null) "$name ($feature)" else feature
                }
            }
        }
        return OsmXmlGenerator.attributedStringForXML(doc, primary, parentWayNames)
    }

    fun currentImagery(): String {
        val state = mainView.viewState.state
        if (state != MapViewState.EDITORAERIAL && state != MapViewState.AERIAL) return ""
        val server = mainView.aerialLayer.tileServer
        return if (server.identifier.startsWith("http:") || server.identifier.startsWith("https:")) {
            sanitizedURL(server.identifier).take(255)
        } else {
            server.name
        }
    }

    /** Returns false if the conflicting object isn't in a selected group */
    fun deselectConflictingGroup(extId: OsmExtendedIdentifier): Boolean {
        val groupIndex = connectedGroups.indexOfFirst { g -> g.objects.any { it.extendedIdentifier == extId } }
        if (groupIndex < 0 || !selected.contains(groupIndex)) return false
        val obj = mapData.obj(extId) ?: return false
        val (name, feature) = obj.friendlyDescriptionWithFeature()
        val description = if (name != null) "$name ($feature)" else feature
        val message = trf(
            "%@ was already changed by another user, so this change can't be uploaded. Discarding it will reload the latest version.",
            description,
        )
        conflictMessages[connectedGroups[groupIndex].minGroupId] = Pair(message, extId)
        selected = selected - groupIndex
        return true
    }
}

@Composable
fun UploadPage(mainView: MainViewController, nav: NavStack, dismiss: () -> Unit) {
    val model = remember { UploadModel(mainView).also { it.reload() } }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var comment by remember { mutableStateOf(UserPrefs.shared.uploadComment.value ?: "") }
    var source by remember { mutableStateOf(UserPrefs.shared.uploadSource.value ?: "") }
    var busy by remember { mutableStateOf(false) }
    var reloadCount by remember { mutableIntStateOf(0) }
    val recentComments = remember { MostRecentlyUsed(12, UserPrefs.shared.recentCommitComments) }
    val recentSources = remember { MostRecentlyUsed(12, UserPrefs.shared.recentSourceComments) }

    DisposableEffect(Unit) {
        onDispose {
            UserPrefs.shared.uploadComment.value = comment
            UserPrefs.shared.uploadSource.value = source
        }
    }
    @Suppress("UNUSED_EXPRESSION")
    reloadCount

    fun cancel() {
        model.pendingChangesetID?.let { id ->
            model.pendingChangesetID = null
            CoroutineScope(Dispatchers.Main).launch {
                try {
                    model.mapData.closeChangeset(id)
                } catch (_: Exception) {
                }
            }
        }
        dismiss()
    }

    suspend fun performCommit() {
        busy = true
        focusManager.clearFocus()
        val c = comment.trim()
        if (c.isNotEmpty()) recentComments.updateWith(c)
        val s = source.trim()
        if (s.isNotEmpty()) recentSources.updateWith(s)
        val locale = PresetLanguages.preferredLanguageCode()
        val imagery = model.currentImagery()
        var doingConflictResolution = false
        while (true) {
            try {
                val groups = model.selectedGroups
                val objects = groups.flatMapTo(HashSet()) { it.objects }
                val groupIds = groups.flatMapTo(HashSet()) { it.undoGroups }
                val changesetID = model.mapData.uploadChangeset(
                    OsmMapData.UploadContent.Objects(objects), c, s, imagery, generatorString, locale, groupIds, model.pendingChangesetID,
                )
                model.pendingChangesetID = null
                if (!doingConflictResolution) {
                    UserPrefs.shared.uploadCountPerVersion.value = (UserPrefs.shared.uploadCountPerVersion.value ?: 0) + 1
                    dismiss()
                    mainView.mapView.editorLayer.setNeedsLayout()
                    flashChangeset(changesetID)
                } else {
                    busy = false
                    model.reload()
                    mainView.mapView.editorLayer.setNeedsLayout()
                    MessageDisplay.presentAlert(
                        tr("Upload Incomplete"),
                        tr("Some changes were uploaded, but others couldn't be because another user changed the same objects."),
                        listOf(
                            AlertAction(tr("OK"), AlertAction.Style.cancel),
                            AlertAction(tr("View Changeset")) { ValueFieldHooks.openUrl(OSM_SERVER.serverURL + "changeset/$changesetID") },
                        ),
                    )
                }
                return
            } catch (e: OsmMapData.Error.versionMismatch) {
                model.pendingChangesetID = e.changesetID
                if (!model.deselectConflictingGroup(e.extId)) {
                    busy = false
                    presentUploadError("Version mismatch: ${e.extId.type.string} ${e.extId.ident}")
                    return
                }
                if (model.selected.isNotEmpty()) {
                    doingConflictResolution = true
                    continue
                }
                busy = false
                model.reload()
                presentUploadError(tr("No changes were uploaded because another user changed the same objects."))
                return
            } catch (e: UrlSessionError) {
                busy = false
                if (e.statusCode == 401) {
                    OSM_SERVER.oAuth2?.removeAuthorization()
                    nav.push { n -> LoginPage(n) {} }
                } else {
                    presentUploadError(e.message ?: e.toString())
                }
                return
            } catch (e: OsmMapData.Error) {
                busy = false
                if (e is OsmMapData.Error.serverSkippedDelete || e is OsmMapData.Error.serverReturnedUnknownObjectId) {
                    presentUploadError(tr("Upload succeeded but the server returned mismatched data.\n\nYou should use Clear Cache > OSM Data before continuing to map."))
                } else {
                    presentUploadError(e.message ?: e.toString())
                }
                return
            } catch (e: Exception) {
                busy = false
                presentUploadError(e.message ?: e.toString())
                return
            }
        }
    }

    fun commit() {
        val oAuth = OSM_SERVER.oAuth2
        if (oAuth == null || !oAuth.isAuthorized()) {
            nav.push { n -> LoginPage(n) {} }
            return
        }
        if (UserPrefs.shared.userDidPreviousUpload.value != true) {
            MessageDisplay.presentAlert(
                tr("Attention"),
                tr("You are about to make changes to the live OpenStreetMap database. Your changes will be visible to everyone in the world.\n\nTo continue press Commit once again, otherwise press Cancel."),
                listOf(
                    AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                    AlertAction(tr("Commit")) {
                        UserPrefs.shared.userDidPreviousUpload.value = true
                        scope.launch { performCommit() }
                    },
                ),
            )
            return
        }
        scope.launch { performCommit() }
    }

    fun confirmDiscard(groupIndex: Int) {
        val group = model.connectedGroups[groupIndex]
        MessageDisplay.presentAlert(
            tr("Discard Changes"),
            tr("These edits will be permanently discarded and cannot be recovered."),
            listOf(
                AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                AlertAction(tr("Discard"), AlertAction.Style.destructive) {
                    val objects = group.objects
                    model.conflictMessages.remove(group.minGroupId)
                    model.mapData.undoManager.discardGroups(group.undoGroups)
                    model.reload()
                    reloadCount++
                    mainView.mapView.editorLayer.setNeedsLayout()
                    CoroutineScope(Dispatchers.Main).launch {
                        try {
                            model.mapData.downloadFreshCopies(objects)
                        } catch (_: Exception) {
                        }
                        mainView.mapView.editorLayer.setNeedsLayout()
                    }
                },
            ),
        )
    }

    fun selectObject(link: String) {
        val ident = link.drop(1).toLongOrNull() ?: return
        val type = when (link.first()) {
            'n' -> OSM_TYPE.NODE
            'w' -> OSM_TYPE.WAY
            'r' -> OSM_TYPE.RELATION
            else -> return
        }
        val obj = model.mapData.obj(OsmExtendedIdentifier(type, ident)) ?: return
        mainView.mapView.selectObject(obj)
        cancel()
    }

    fun editXml() {
        val groups = model.selectedGroups
        if (groups.isEmpty()) return
        val objects = groups.flatMapTo(HashSet()) { it.objects }
        val xml = OsmXmlGenerator.createXmlFor(objects, generatorString)?.xmlString(pretty = true) ?: ""
        val undoGroups = groups.flatMapTo(HashSet()) { it.undoGroups }
        nav.push { n ->
            XmlEditorPage(
                n, model.mapData, xml + "\n\n\n\n", comment.trim(), source.trim(), model.currentImagery(),
                PresetLanguages.preferredLanguageCode(), undoGroups, mainView, dismiss,
            )
        }
    }

    fun exportOsc() {
        val objects = model.connectedGroups.flatMapTo(HashSet()) { it.objects }
        val text = OsmXmlGenerator.createXmlFor(objects, generatorString)?.xmlString(pretty = true) ?: return
        val activity = MessageDisplay.activity ?: return
        val dir = File(activity.cacheDir, "share").apply { mkdirs() }
        val file = File(dir, "osmChange.osc")
        file.writeText(text)
        val uri = androidx.core.content.FileProvider.getUriForFile(activity, activity.packageName + ".fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(intent, null))
    }

    val hasSelection = model.selected.isNotEmpty()
    val commentEmpty = comment.trim().isEmpty()

    Column(Modifier.fillMaxSize()) {
        NavBar(
            tr("Upload"),
            left = BarButton(tr("Cancel"), enabled = !busy) { cancel() },
            right = listOf(BarButton(tr("Commit"), enabled = hasSelection && !busy, bold = true) { commit() }),
        )
        Box(Modifier.weight(1f).imePadding()) {
            LazyColumn(Modifier.fillMaxSize()) {
                item { SectionHeader(tr("Changeset comment")) }
                item {
                    Cell {
                        BasicTextField(
                            value = comment,
                            onValueChange = { if (!it.contains('\n')) comment = it else focusManager.clearFocus() },
                            textStyle = TextStyle(color = Kwi.colors.label, fontSize = 17.sp),
                            cursorBrush = SolidColor(Kwi.colors.link),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                            modifier = Modifier.weight(1f).heightIn(min = 72.dp).padding(start = 20.dp, top = 11.dp, bottom = 11.dp),
                            decorationBox = { inner ->
                                Box {
                                    if (comment.isEmpty()) Text(tr("Describe your changes..."), color = Kwi.colors.placeholder, fontSize = 17.sp)
                                    inner()
                                }
                            },
                        )
                        Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (recentComments.count > 0) {
                                SmallIconButton(Icons.Outlined.History, Kwi.colors.link) {
                                    MessageDisplay.presentActionSheet(null, null, recentComments.items.map { m -> AlertAction(m) { comment = m } } + AlertAction(tr("Cancel"), AlertAction.Style.cancel))
                                }
                            }
                            if (comment.isNotEmpty()) SmallIconButton(Icons.Filled.Cancel, Kwi.colors.tertiaryLabel) { comment = "" }
                        }
                    }
                }
                if (commentEmpty) {
                    item { WarningCell(tr("Add a changeset comment to help other mappers understand your changes.")) }
                }
                item { SectionHeader(tr("Source")) }
                item {
                    Cell {
                        PlainTextField(source, { source = it }, "survey, Bing, knowledge", Modifier.weight(1f).padding(start = 20.dp))
                        if (recentSources.count > 0) {
                            SmallIconButton(Icons.Outlined.History, Kwi.colors.link) {
                                MessageDisplay.presentActionSheet(null, null, recentSources.items.map { m -> AlertAction(m) { source = m } } + AlertAction(tr("Cancel"), AlertAction.Style.cancel))
                            }
                        }
                    }
                }
                if (model.connectedGroups.isEmpty()) {
                    item { SectionHeader(null) }
                    item {
                        Cell {
                            Text(
                                tr("Nothing to upload, no changes have been made."),
                                color = Kwi.colors.secondaryLabel,
                                fontSize = 17.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                            )
                        }
                    }
                } else {
                    if (model.hiddenWarning) {
                        item { WarningCell(tr("Some changes are in a different location and have been deselected. Upload them as a separate changeset.")) }
                    }
                    if (model.untagged.isNotEmpty()) {
                        item { WarningCell(tr("Some changes contain objects with no tags and have been deselected. Add tags before uploading.")) }
                    }
                    for (gi in model.connectedGroups.indices) {
                        val group = model.connectedGroups[gi]
                        item(key = "g${group.minGroupId}-$reloadCount") {
                            GroupHeader(
                                title = model.summaryLabel(group),
                                checked = model.selected.contains(gi),
                                enabled = !model.untagged.contains(gi),
                                onSelect = {
                                    if (!model.untagged.contains(gi)) {
                                        model.selected = if (model.selected.contains(gi)) model.selected - gi else model.selected + gi
                                    }
                                },
                                onDiscard = { confirmDiscard(gi) },
                            )
                        }
                        model.conflict(gi)?.let { (message, extId) ->
                            item(key = "c${group.minGroupId}") {
                                WarningCell(message) { ValueFieldHooks.openUrl(OSM_SERVER.serverURL + "${extId.type.string}/${extId.ident}") }
                            }
                        }
                        item(key = "t${group.minGroupId}-$reloadCount") {
                            val rich = remember(group) { model.groupText(group) }
                            if (rich != null) {
                                Cell {
                                    Text(richToAnnotated(rich, Kwi.colors.link) { selectObject(it) }, modifier = Modifier.padding(12.dp), fontSize = 14.sp, color = Kwi.colors.label)
                                }
                            }
                        }
                    }
                }
                item { androidx.compose.foundation.layout.Spacer(Modifier.height(30.dp)) }
            }
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center).size(48.dp))
        }
        // toolbar
        Column(Modifier.fillMaxWidth().background(Kwi.colors.navBar).windowInsetsPadding(WindowInsets.navigationBars)) {
            HorizontalDivider(color = Kwi.colors.separator, thickness = 0.5.dp)
            Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallIconButton(Icons.Outlined.Edit, if (hasSelection && !busy) Kwi.colors.link else Kwi.colors.tertiaryLabel, enabled = hasSelection && !busy) { editXml() }
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                val selectable = model.selectable
                SmallIconButton(
                    Icons.Outlined.Checklist,
                    if (selectable.isNotEmpty() && !busy) Kwi.colors.link else Kwi.colors.tertiaryLabel,
                    enabled = selectable.isNotEmpty() && !busy,
                ) {
                    model.selected = if (model.isAllSelected) emptySet() else model.selected + selectable
                }
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                SmallIconButton(
                    Icons.Outlined.Share,
                    if (model.connectedGroups.isNotEmpty() && !busy) Kwi.colors.link else Kwi.colors.tertiaryLabel,
                    enabled = model.connectedGroups.isNotEmpty() && !busy,
                ) { exportOsc() }
            }
        }
    }
    androidx.activity.compose.BackHandler(enabled = busy) {}
}

@Composable
private fun SmallIconButton(icon: ImageVector, tint: androidx.compose.ui.graphics.Color, enabled: Boolean = true, onClick: () -> Unit) {
    Icon(icon, null, tint = tint, modifier = Modifier.clickable(enabled = enabled, onClick = onClick).padding(8.dp).size(24.dp))
}

@Composable
private fun WarningCell(text: String, onView: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).background(Kwi.colors.orange.copy(alpha = 0.15f)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.Warning, null, tint = Kwi.colors.orange, modifier = Modifier.size(22.dp))
        Text(text, color = Kwi.colors.label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        if (onView != null) Icon(Icons.Outlined.Visibility, null, tint = Kwi.colors.link, modifier = Modifier.clickable(onClick = onView).size(20.dp))
    }
}

@Composable
private fun GroupHeader(title: String, checked: Boolean, enabled: Boolean, onSelect: () -> Unit, onDiscard: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onSelect)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            when {
                !enabled -> Icons.Outlined.HighlightOff
                checked -> Icons.Filled.CheckCircle
                else -> Icons.Outlined.Circle
            },
            null,
            tint = when {
                !enabled -> Kwi.colors.red
                checked -> Kwi.colors.link
                else -> Kwi.colors.secondaryLabel
            },
            modifier = Modifier.size(22.dp),
        )
        Text(title, color = Kwi.colors.label.copy(alpha = if (enabled) 1f else 0.6f), fontSize = 15.sp, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Outlined.Undo, tr("Discard Changes"), tint = Kwi.colors.red, modifier = Modifier.clickable(onClick = onDiscard).size(22.dp))
    }
}

/** Converts RichText from the XML generator into an AnnotatedString with clickable object links */
fun richToAnnotated(rich: RichText, linkColor: androidx.compose.ui.graphics.Color, onLink: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    for (run in rich.runs) {
        val style = when {
            run.headline -> SpanStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp)
            run.bold -> SpanStyle(fontWeight = FontWeight.SemiBold)
            run.small -> SpanStyle(fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            else -> SpanStyle()
        }
        val link = run.link
        if (link != null) {
            withLink(LinkAnnotation.Clickable(link, TextLinkStyles(SpanStyle(color = linkColor))) { onLink(link) }) {
                withStyle(style) { append(run.text) }
            }
        } else {
            withStyle(style) { append(run.text) }
        }
    }
}

@Composable
fun XmlEditorPage(
    nav: NavStack,
    mapData: OsmMapData,
    xmlText: String,
    comment: String,
    source: String,
    imagery: String,
    locale: String,
    undoGroups: Set<Int>,
    mainView: MainViewController,
    dismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(xmlText) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(Unit) {
        MessageDisplay.presentAlert(
            tr("Edit XML"),
            tr("Modifying the raw XML data allows you to correct errors that prevent uploading.\n\nIt is an advanced operation that should only be undertaken if you have a thorough understanding of the OSM changeset format."),
            listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)),
        )
    }
    fun commit() {
        busy = true
        scope.launch {
            try {
                val doc = XmlDocument.parse(text)
                val changesetID = mapData.uploadChangeset(OsmMapData.UploadContent.Xml(doc), comment, source, imagery, generatorString, locale, undoGroups)
                dismiss()
                mainView.mapView.editorLayer.setNeedsLayout()
                flashChangeset(changesetID)
            } catch (e: OsmMapData.Error.versionMismatch) {
                try {
                    mapData.closeChangeset(e.changesetID)
                } catch (_: Exception) {
                }
                busy = false
                presentUploadError(
                    trf("Version mismatch for %1\$@ %2\$@: local version: %3\$d, server version: %4\$d.", e.extId.type.string, e.extId.ident.toString(), e.localVersion, e.serverVersion),
                )
            } catch (e: UrlSessionError) {
                busy = false
                if (e.statusCode == 401) {
                    OSM_SERVER.oAuth2?.removeAuthorization()
                    nav.popToRoot()
                } else {
                    presentUploadError(e.message ?: e.toString())
                }
            } catch (e: Exception) {
                busy = false
                if (e is OsmMapData.Error.serverSkippedDelete || e is OsmMapData.Error.serverReturnedUnknownObjectId) {
                    presentUploadError(tr("Upload succeeded but the server returned mismatched data.\n\nYou should use Clear Cache > OSM Data before continuing to map."))
                } else {
                    presentUploadError(e.message ?: e.toString())
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().background(Kwi.colors.cellBackground)) {
        NavBar(tr("Edit XML"), right = listOf(BarButton(tr("Commit"), enabled = !busy, bold = true) { commit() }), onBack = if (busy) null else ({ nav.pop() }))
        Box(Modifier.weight(1f).imePadding()) {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = TextStyle(color = Kwi.colors.label, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(Kwi.colors.link),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                modifier = Modifier.fillMaxSize().padding(8.dp),
            )
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    }
}
