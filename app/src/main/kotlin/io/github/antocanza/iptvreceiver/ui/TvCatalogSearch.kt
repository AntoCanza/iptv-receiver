package io.github.antocanza.iptvreceiver.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.antocanza.iptvreceiver.R
import kotlinx.coroutines.flow.first

/** Passing over the search action with the remote must never give focus to an editor. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TvCatalogSearch(
    query: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier,
    startEditing: Boolean,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val button = remember { FocusRequester() }
    var editing by remember { mutableStateOf(startEditing) }
    var returnToButton by remember { mutableStateOf(false) }
    fun finish() {
        keyboard?.hide()
        editing = false
        returnToButton = true
    }
    if (editing) {
        val editor = remember { FocusRequester() }
        var focused by remember { mutableStateOf(false) }
        var shown by remember { mutableStateOf(false) }
        val visible = WindowInsets.isImeVisible
        BackHandler(onBack = ::finish)
        LaunchedEffect(editor) {
            lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
            editor.requestFocus()
            keyboard?.show()
        }
        // Back is normally consumed by the IME before the activity sees it.
        LaunchedEffect(visible) {
            if (visible) shown = true else if (shown) finish()
        }
        OutlinedTextField(query, onChange,
            modifier.focusRequester(editor).onFocusChanged {
                if (it.isFocused) focused = true else if (focused) editing = false
            }.tvFocus(),
            shape = MaterialTheme.shapes.medium,
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSearch = { finish() }))
        return
    }
    LaunchedEffect(returnToButton) {
        if (returnToButton) {
            button.requestFocus()
            returnToButton = false
        }
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(onClick = { editing = true }, modifier = Modifier.weight(1f).focusRequester(button).tvFocus(),
            color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
            Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_search), if (query.isBlank()) null else label,
                    tint = MaterialTheme.colorScheme.primary)
                Text(query.ifBlank { label }, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (query.isNotEmpty()) ActionIcon(R.drawable.ic_close, stringResource(R.string.clear_search)) {
            button.requestFocus()
            onChange("")
        }
    }
}
