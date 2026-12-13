// The tag editor: a tab bar of Common Tags, All Tags, Attributes and Relations.
// Port of the presentation side of POI/POITabBarController.swift

package app.kwi.ui.poi

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.ui.AlertAction
import app.kwi.ui.Icons as KwiIcons
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.ui.NavHost
import app.kwi.ui.NavStack
import app.kwi.ui.Page
import app.kwi.util.tr

fun presentPOIEditor(mainView: MainViewController) {
    val state = POIEditorState(mainView)
    lateinit var modal: app.kwi.ui.Modal
    modal = Modals.present { dismiss ->
        state.onSwitchSelection = {
            dismiss()
            // reopen on the new selection
            app.kwi.util.MainThread.async { presentPOIEditor(mainView) }
        }
        POIEditor(state, dismiss)
    }
}

@Composable
fun POIEditor(state: POIEditorState, dismiss: () -> Unit) {
    val focusManager = LocalFocusManager.current
    // Each tab has its own navigation stack, like a UINavigationController
    val stacks = remember(state) {
        state.tabs.associateWith { tab ->
            NavStack(
                Page { nav ->
                    when (tab) {
                        POITab.commonTags -> CommonTagsPage(state, nav, dismiss)
                        POITab.allTags -> AllTagsPage(state, nav, dismiss)
                        POITab.attributes -> AttributesPage(state, nav, dismiss)
                        POITab.relations -> RelationsPage(state, nav, dismiss)
                    }
                },
            )
        }
    }
    val tab = state.selectedTab.takeIf { stacks.containsKey(it) } ?: POITab.commonTags
    val stack = stacks[tab]!!
    // Back on the root page: dismiss, but confirm first if there are changes
    stack.onBackAtRoot = {
        focusManager.clearFocus()
        if (state.isTagDictChanged()) {
            MessageDisplay.presentAlert(
                tr("Save or discard your changes"),
                null,
                listOf(
                    AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                    AlertAction(tr("Discard"), AlertAction.Style.destructive) { dismiss() },
                ),
            )
        } else {
            dismiss()
        }
    }
    Column(Modifier.fillMaxSize().background(Kwi.colors.groupedBackground)) {
        Box(Modifier.weight(1f).imePadding()) {
            androidx.compose.runtime.key(tab) {
                NavHost(stack, Modifier.fillMaxSize())
            }
        }
        TabBar(state, tab) {
            focusManager.clearFocus()
            state.selectTab(it)
        }
    }
    BackHandler(enabled = false) {}
}

@Composable
private fun TabBar(state: POIEditorState, selected: POITab, onSelect: (POITab) -> Unit) {
    val c = Kwi.colors
    Column(Modifier.fillMaxWidth().background(c.navBar).windowInsetsPadding(WindowInsets.navigationBars)) {
        HorizontalDivider(color = c.separator, thickness = 0.5.dp)
        Row(Modifier.fillMaxWidth().height(50.dp)) {
            for (tab in state.tabs) {
                val isSel = tab == selected
                val tint = if (isSel) c.link else Color(0xFF8E8E93)
                Column(
                    Modifier.weight(1f).fillMaxSize().clickable { onSelect(tab) }.padding(top = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                        when (tab) {
                            POITab.commonTags -> {
                                val px = with(LocalDensity.current) { 26.dp.roundToPx() }
                                val bmp = remember { KwiIcons.image("982-food-toolbar", px) }
                                bmp?.let { Image(it.asImageBitmap(), null, colorFilter = ColorFilter.tint(tint), modifier = Modifier.size(26.dp)) }
                            }
                            POITab.allTags -> Icon(Icons.Outlined.Folder, null, tint = tint)
                            POITab.attributes -> Icon(Icons.Outlined.Visibility, null, tint = tint)
                            POITab.relations -> Icon(Icons.Outlined.Hub, null, tint = tint)
                        }
                    }
                    Text(
                        when (tab) {
                            POITab.commonTags -> tr("Common Tags")
                            POITab.allTags -> tr("All Tags")
                            POITab.attributes -> tr("Attributes")
                            POITab.relations -> tr("Relations")
                        },
                        color = tint,
                        fontSize = 10.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
