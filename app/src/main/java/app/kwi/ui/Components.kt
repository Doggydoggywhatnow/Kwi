// Reusable pieces that mimic UIKit's navigation bar and grouped table views

package app.kwi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.util.tr

class BarButton(val title: String, val enabled: Boolean = true, val bold: Boolean = false, val onClick: () -> Unit)

@Composable
fun NavBar(
    title: String,
    left: BarButton? = null,
    right: List<BarButton> = emptyList(),
    backTitle: String? = null,
    onBack: (() -> Unit)? = null,
) {
    val c = Kwi.colors
    Column(Modifier.fillMaxWidth().background(c.navBar).windowInsetsPadding(WindowInsets.statusBars)) {
        Box(Modifier.fillMaxWidth().height(44.dp)) {
            Row(Modifier.align(Alignment.CenterStart).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    Row(
                        Modifier.clickable(onClick = onBack).padding(horizontal = 4.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBackIos, null, tint = c.link, modifier = Modifier.size(18.dp))
                        Text(backTitle ?: tr("Back"), color = c.link, fontSize = 17.sp)
                    }
                }
                left?.let { BarButtonView(it) }
            }
            Text(
                title,
                color = c.label,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 96.dp),
            )
            Row(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                for (b in right) BarButtonView(b)
            }
        }
        HorizontalDivider(color = c.separator, thickness = 0.5.dp)
    }
}

@Composable
private fun BarButtonView(b: BarButton) {
    val c = Kwi.colors
    Text(
        b.title,
        color = if (b.enabled) c.link else c.tertiaryLabel,
        fontSize = 17.sp,
        fontWeight = if (b.bold) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.clickable(enabled = b.enabled, onClick = b.onClick).padding(horizontal = 8.dp, vertical = 10.dp),
    )
}

@Composable
fun SectionHeader(text: String?, trailing: (@Composable RowScope.() -> Unit)? = null) {
    if (text == null && trailing == null) {
        Spacer(Modifier.height(20.dp))
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text((text ?: "").uppercase(), color = Kwi.colors.secondaryLabel, fontSize = 13.sp, modifier = Modifier.weight(1f))
        trailing?.invoke(this)
    }
}

@Composable
fun SectionFooter(text: String?) {
    if (text.isNullOrEmpty()) return
    Text(text, color = Kwi.colors.secondaryLabel, fontSize = 13.sp, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp))
}

/** A cell in a grouped table */
@Composable
fun Cell(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    showSeparator: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val c = Kwi.colors
    Column(Modifier.fillMaxWidth().background(c.cellBackground)) {
        Row(
            modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
        if (showSeparator) HorizontalDivider(color = c.separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 20.dp))
    }
}

@Composable
fun Disclosure() = Icon(
    Icons.AutoMirrored.Filled.KeyboardArrowRight,
    null,
    tint = Kwi.colors.tertiaryLabel,
    modifier = Modifier.padding(end = 8.dp).size(22.dp),
)

@Composable
fun Checkmark() = Icon(Icons.Filled.Check, null, tint = Kwi.colors.link, modifier = Modifier.padding(end = 12.dp).size(20.dp))

/** A simple text row, optionally with a detail value and disclosure chevron */
@Composable
fun TextCell(
    title: String,
    detail: String? = null,
    subtitle: String? = null,
    disclosure: Boolean = false,
    checked: Boolean = false,
    titleColor: Color = Kwi.colors.label,
    onClick: (() -> Unit)? = null,
) {
    Cell(onClick = onClick) {
        Column(Modifier.weight(1f).padding(start = 20.dp, top = 10.dp, bottom = 10.dp, end = 8.dp)) {
            Text(title, color = titleColor, fontSize = 17.sp)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
        }
        if (detail != null) {
            Text(detail, color = Kwi.colors.secondaryLabel, fontSize = 17.sp, modifier = Modifier.padding(end = if (disclosure) 0.dp else 16.dp))
        }
        if (checked) Checkmark()
        if (disclosure) Disclosure()
    }
}

@Composable
fun SwitchCell(title: String, checked: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    Cell {
        Column(Modifier.weight(1f).padding(start = 20.dp, top = 10.dp, bottom = 10.dp, end = 8.dp)) {
            Text(title, color = Kwi.colors.label, fontSize = 17.sp)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Kwi.colors.green, checkedThumbColor = Color.White),
            modifier = Modifier.padding(end = 16.dp),
        )
    }
}

/** The colored strip on the leading edge of a tag cell */
@Composable
fun IsSetGutter(color: Color?) {
    Box(
        Modifier
            .width(7.dp)
            .heightIn(min = 44.dp)
            .background(color ?: Color.Transparent),
    )
}

fun LazyListScope.section(
    header: String?,
    footer: String? = null,
    key: Any? = null,
    content: LazyListScope.() -> Unit,
) {
    item(key = key?.let { "header-$it" }) { SectionHeader(header) }
    content()
    if (footer != null) item(key = key?.let { "footer-$it" }) { SectionFooter(footer) }
}

@Composable
fun ColumnScope.Spacer(height: Int) = androidx.compose.foundation.layout.Spacer(Modifier.height(height.dp))

val SpacedRow = Arrangement.spacedBy(8.dp)
