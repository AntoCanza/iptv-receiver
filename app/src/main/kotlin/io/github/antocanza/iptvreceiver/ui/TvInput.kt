package io.github.antocanza.iptvreceiver.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.antocanza.iptvreceiver.R

/** Browsing never focuses an editor. The temporary, non-saveable draft belongs to this dialog only. */
@Composable
internal fun TvInput(label: String, @DrawableRes icon: Int, value: String, change: (String) -> Unit,
    enabled: Boolean, initial: Boolean = false, type: KeyboardType = KeyboardType.Text) {
    val password = type == KeyboardType.Password
    var editing by remember { mutableStateOf(false) }
    Surface(onClick = { editing = true }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().tvFocus().tvInitialFocus(initial && enabled),
        color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(label, style = if (value.isEmpty()) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (value.isNotEmpty()) Text(if (password) "••••••••" else value, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(painterResource(R.drawable.ic_chevron_right), null)
        }
    }
    if (!editing) return
    Dialog(onDismissRequest = { editing = false }, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        var draft by remember { mutableStateOf(value) }
        var reveal by remember { mutableStateOf(false) }
        val requester = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        fun accept() {
            change(draft)
            editing = false
        }
        Box(Modifier.fillMaxSize().imePadding().padding(top = 24.dp), contentAlignment = Alignment.TopCenter) {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.widthIn(max = 584.dp).fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth().focusRequester(requester),
                        label = { Text(label) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { accept() }),
                        visualTransformation = if (password && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                        trailingIcon = if (password) { {
                            ActionIcon(if (reveal) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                                stringResource(if (reveal) R.string.hide_password else R.string.show_password)) { reveal = !reveal }
                        } } else null)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { editing = false }, modifier = Modifier.tvFocus()) { Text(stringResource(R.string.cancel)) }
                        Button(onClick = ::accept, modifier = Modifier.tvFocus()) { Text(stringResource(android.R.string.ok)) }
                    }
                }
            }
        }
        LaunchedEffect(requester) {
            withFrameNanos { }
            requester.requestFocus()
            keyboard?.show()
        }
    }
}
