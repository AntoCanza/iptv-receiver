package io.github.antocanza.iptvreceiver.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.model.ProviderConnection

@Composable
fun LoginScreen(state: LoginState, connect: (ProviderConnection, Boolean) -> Unit, draft: LoginDraftViewModel = viewModel(),
    openDownloads: (() -> Unit)? = null) {
    var name by rememberSaveable { mutableStateOf("") }
    var rememberConnection by rememberSaveable { mutableStateOf(false) }
    // Server, username and password live only in the draft ViewModel.
    var passwordVisible by remember { mutableStateOf(false) }
    val defaultName = stringResource(R.string.default_connection_name)
    val focus = LocalFocusManager.current
    val enabled = !state.busy && draft.server.isNotBlank() && draft.username.isNotBlank() && draft.password.isNotBlank()
    fun submit() {
        if (!enabled) return
        focus.clearFocus()
        passwordVisible = false
        connect(ProviderConnection(name.trim().ifBlank { defaultName },
            draft.server.trim(), draft.username.trim(), draft.password), rememberConnection)
    }
    ScreenFrame(stringResource(R.string.app_name), showLanguage = true) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val wide = maxWidth >= 780.dp && LocalDensity.current.fontScale <= 1.4f
            val frame = Modifier.widthIn(max = if (wide) 1024.dp else 520.dp).fillMaxSize().imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = if (wide) 32.dp else 16.dp, vertical = 16.dp)
            if (state.busy && draft.server.isBlank()) {
                Column(frame, horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.connecting))
                    openDownloads?.let { OutlinedButton(onClick = it, modifier = Modifier.tvFocus()) { Text(stringResource(R.string.downloads)) } }
                }
                return@BoxWithConstraints
            }
            val intro: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (wide) Image(painterResource(R.drawable.home_movies), null,
                        Modifier.fillMaxWidth().aspectRatio(2f).clip(MaterialTheme.shapes.large),
                        contentScale = ContentScale.Crop)
                    Text(stringResource(R.string.login_title), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium)
                    Text(stringResource(R.string.connection_help), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    openDownloads?.let { action ->
                        OutlinedButton(onClick = action, modifier = Modifier.tvFocus().heightIn(min = 48.dp)) {
                            Icon(painterResource(R.drawable.ic_download), null, Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.downloads))
                        }
                    }
                }
            }
            val form: @Composable (Modifier) -> Unit = { modifier ->
                Surface(modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (LocalTv.current) {
                            TvInput(stringResource(R.string.server_address), R.drawable.ic_server, draft.server,
                                { draft.server = it }, !state.busy, initial = true, type = KeyboardType.Uri)
                            TvInput(stringResource(R.string.username), R.drawable.ic_account, draft.username,
                                { draft.username = it }, !state.busy)
                            TvInput(stringResource(R.string.password), R.drawable.ic_lock, draft.password,
                                { draft.password = it }, !state.busy, type = KeyboardType.Password)
                            TvInput(stringResource(R.string.connection_name_optional), R.drawable.ic_live_tv, name,
                                { name = it }, !state.busy)
                        } else {
                            val next = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false)
                            val done = KeyboardActions(onDone = { if (enabled) submit() else focus.clearFocus() })
                            OutlinedTextField(draft.server, { draft.server = it }, Modifier.fillMaxWidth(),
                                leadingIcon = { Icon(painterResource(R.drawable.ic_server), null) },
                                label = { Text(stringResource(R.string.server_address)) }, enabled = !state.busy,
                                keyboardOptions = next.copy(keyboardType = KeyboardType.Uri), singleLine = true)
                            OutlinedTextField(draft.username, { draft.username = it }, Modifier.fillMaxWidth(),
                                leadingIcon = { Icon(painterResource(R.drawable.ic_account), null) },
                                label = { Text(stringResource(R.string.username)) }, enabled = !state.busy,
                                keyboardOptions = next, singleLine = true)
                            OutlinedTextField(draft.password, { draft.password = it }, Modifier.fillMaxWidth(),
                                leadingIcon = { Icon(painterResource(R.drawable.ic_lock), null) },
                                label = { Text(stringResource(R.string.password)) }, enabled = !state.busy,
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }, enabled = !state.busy) {
                                        Icon(painterResource(if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                                            stringResource(if (passwordVisible) R.string.hide_password else R.string.show_password))
                                    }
                                }, singleLine = true, keyboardActions = done,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done))
                            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(),
                                leadingIcon = { Icon(painterResource(R.drawable.ic_live_tv), null) },
                                label = { Text(stringResource(R.string.connection_name_optional)) }, enabled = !state.busy,
                                singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = done)
                        }
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).tvFocus().toggleable(value = rememberConnection,
                            enabled = !state.busy, role = Role.Checkbox, onValueChange = { rememberConnection = it }),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Checkbox(rememberConnection, null, enabled = !state.busy)
                            Text(stringResource(R.string.remember_connection))
                        }
                        state.error?.let {
                            Text(it.localized(), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                color = MaterialTheme.colorScheme.error)
                        }
                        Button(onClick = ::submit, enabled = enabled, modifier = Modifier.tvFocus().fillMaxWidth().heightIn(min = 50.dp)) {
                            if (state.busy) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(12.dp))
                            }
                            Text(stringResource(if (state.busy) R.string.connecting else R.string.connect))
                        }
                    }
                }
            }
            if (wide) Row(frame, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                intro(Modifier.weight(0.85f))
                form(Modifier.weight(1.15f))
            } else Column(frame, verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) {
                intro(Modifier.fillMaxWidth())
                form(Modifier.fillMaxWidth())
            }
        }
    }
}
