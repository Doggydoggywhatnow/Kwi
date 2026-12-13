// Port of Shared/CustomViews/AutocompleteTextField.swift

package app.kwi.ui.poi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import app.kwi.ui.Kwi

/** Filter completions by text, sorting those with a matching prefix first */
fun filterCompletions(all: Collection<String>, text0: String): List<String> {
    val text = text0.trim()
    val filtered = if (text.isEmpty()) all.toList() else all.filter { it.contains(text, ignoreCase = true) }
    return filtered.sortedWith { s1, s2 ->
        val p1 = s1.startsWith(text)
        val p2 = s2.startsWith(text)
        if (p1 == p2) s1.compareTo(s2, ignoreCase = true) else if (p1) -1 else 1
    }
}

/** Maximum length of an OSM tag key or value */
const val MAX_TAG_LENGTH = 255

/**
 * A text field that shows a list of completions while editing.
 * onCommit is called when editing ends (focus lost, or Done pressed).
 */
@Composable
fun AutocompleteTextField(
    text: String,
    onTextChange: (String) -> Unit,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    completions: () -> Collection<String> = { emptyList() },
    /** For completions that have a display name different from their value (e.g. Wikidata QIDs) */
    completionLabels: Map<String, Pair<String, String>> = emptyMap(),
    /** Overrides the default filtering of completions, e.g. for a remote search */
    customCompletions: List<String>? = null,
    onTextEdited: (String) -> Unit = {},
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    textColor: Color = Kwi.colors.label,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    fontSize: Int = 17,
    focusRequester: FocusRequester? = null,
    onFocus: () -> Unit = {},
    onSelectCompletion: () -> Unit = {},
) {
    var fieldValue by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    if (fieldValue.text != text) {
        fieldValue = TextFieldValue(text, TextRange(text.length))
    }
    var focused by remember { mutableStateOf(false) }
    var allCompletions by remember { mutableStateOf<Collection<String>>(emptyList()) }
    var userTyped by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    val shown = if (!focused || !userTyped) {
        emptyList()
    } else {
        (customCompletions ?: filterCompletions(allCompletions, text)).filter { it != text }.take(50)
    }

    Box(modifier) {
        BasicTextField(
            value = fieldValue,
            onValueChange = { v ->
                if (v.text.length > MAX_TAG_LENGTH && v.text.length > fieldValue.text.length) {
                    val inserted = v.text.length - fieldValue.text.length
                    if (inserted > 1) {
                        app.kwi.ui.MessageDisplay.showAlert(
                            app.kwi.util.tr("Error"),
                            app.kwi.util.trf("Pasting %ld characters, maximum tag length is 255", inserted),
                        )
                    }
                    return@BasicTextField
                }
                val changed = v.text != fieldValue.text
                fieldValue = v
                if (changed) {
                    userTyped = true
                    onTextChange(v.text)
                    onTextEdited(v.text)
                }
            },
            enabled = enabled,
            singleLine = singleLine,
            textStyle = TextStyle(color = textColor, fontSize = fontSize.sp),
            cursorBrush = SolidColor(Kwi.colors.link),
            keyboardOptions = keyboardOptions,
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            modifier = Modifier
                .padding(vertical = 10.dp)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .onFocusChanged { st ->
                    if (st.isFocused && !focused) {
                        focused = true
                        userTyped = false
                        allCompletions = completions()
                        onFocus()
                    } else if (!st.isFocused && focused) {
                        focused = false
                        onCommit(fieldValue.text)
                    }
                },
            decorationBox = { inner ->
                Box {
                    if (fieldValue.text.isEmpty() && placeholder.isNotEmpty()) {
                        Text(placeholder, color = Kwi.colors.placeholder, fontSize = fontSize.sp, maxLines = 1)
                    }
                    inner()
                }
            },
        )
        DropdownMenu(
            expanded = shown.isNotEmpty(),
            onDismissRequest = { userTyped = false },
            properties = PopupProperties(focusable = false),
            modifier = Modifier.heightIn(max = 260.dp).widthIn(min = 200.dp).background(Kwi.colors.cellBackground),
        ) {
            for (s in shown) {
                DropdownMenuItem(
                    text = {
                        val label = completionLabels[s]
                        if (label != null) {
                            Column {
                                Text(label.first, color = Kwi.colors.label, fontSize = 16.sp)
                                Text(label.second, color = Kwi.colors.secondaryLabel, fontSize = 12.sp)
                            }
                        } else {
                            Text(s, color = Kwi.colors.label, fontSize = 16.sp)
                        }
                    },
                    onClick = {
                        fieldValue = TextFieldValue(s, TextRange(s.length))
                        userTyped = false
                        onTextChange(s)
                        onSelectCompletion()
                    },
                )
            }
        }
    }
    // keep the completion list fresh if the provider changes (e.g. taginfo results arrive)
    LaunchedEffect(focused) { if (focused) allCompletions = completions() }
}
