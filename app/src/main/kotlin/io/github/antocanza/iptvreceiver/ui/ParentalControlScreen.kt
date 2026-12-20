package io.github.antocanza.iptvreceiver.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.data.categoryKey
import io.github.antocanza.iptvreceiver.model.ContentType

@Composable
internal fun ParentalControlScreen(model: ParentalControlViewModel, session: Session) {
    val state by model.state.collectAsStateWithLifecycle()
    // Passwords and access stay in memory; leaving this screen or backgrounding relocks it.
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var changing by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(ContentType.LIVE) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(model, owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                model.lock(); password = ""; confirmation = ""; changing = false; confirmReset = false
                query = ""; type = ContentType.LIVE
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); model.lock() }
    }
    LaunchedEffect(state.busy, state.unlocked, state.error) {
        if (!state.busy && state.unlocked && state.error == null) {
            password = ""; confirmation = ""; changing = false
        }
    }
    val creating = !state.policy.passwordSet
    val resetColors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
    Box(Modifier.fillMaxSize().imePadding()) {
        if (!state.unlocked || changing || state.policy.storageFailed) {
            SettingsPage {
                if (state.policy.storageFailed) {
                    Text(stringResource(R.string.parental_storage_error), color = MaterialTheme.colorScheme.error)
                } else {
                    val heading = when {
                        creating -> R.string.parental_create
                        changing -> R.string.parental_change_password
                        else -> R.string.parental_unlock
                    }
                    Card(Modifier.fillMaxWidth()) {
                        PreferenceRow(R.drawable.ic_lock, stringResource(heading),
                            description = stringResource(R.string.parental_default_help))
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (creating || changing) Text(stringResource(R.string.parental_remember_password),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
                            SecretField(password, { password = it.take(128) }, stringResource(R.string.password), !state.busy, initial = true)
                            if (creating || changing) SecretField(confirmation, { confirmation = it.take(128) },
                                stringResource(R.string.parental_confirm_password), !state.busy)
                            state.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                            Button(onClick = { model.submit(password, confirmation, changing) },
                                enabled = !state.busy && password.isNotEmpty(), modifier = Modifier.tvFocus().fillMaxWidth()) {
                                Text(stringResource(if (changing) R.string.parental_save else heading))
                            }
                            if (changing) TextButton(onClick = { changing = false; password = ""; confirmation = "" },
                                enabled = !state.busy, modifier = Modifier.tvFocus().fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
                        }
                    }
                }
                if (state.policy.passwordSet || state.policy.storageFailed) {
                    TextButton(modifier = Modifier.tvFocus(), onClick = { confirmReset = true }, enabled = !state.busy, colors = resetColors) {
                        Text(stringResource(R.string.parental_reset))
                    }
                }
                Text(stringResource(R.string.parental_detection_help), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val categories = state.categories[type].orEmpty()
            val blockedIds = remember(state.policy, categories, type, session.connection) {
                state.policy.blockedIds(session.connection, type, categories)
            }
            val results = remember(categories, query) { categories.filter { it.name.contains(query.trim(), ignoreCase = true) } }
            val focus = LocalFocusManager.current
            val tv = LocalTv.current
            LibraryGrid(singleColumn = false) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Card(Modifier.fillMaxWidth()) {
                        PreferenceRow(R.drawable.ic_lock, stringResource(R.string.parental_block_adult),
                            Modifier.tvFocus().tvInitialFocus().toggleable(state.policy.blockAdult, enabled = !state.busy, role = Role.Switch,
                                onValueChange = model::setAdultBlock), description = stringResource(R.string.parental_detection_help)) {
                            Switch(state.policy.blockAdult, onCheckedChange = null, enabled = !state.busy)
                        }
                        FlowRow(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(modifier = Modifier.tvFocus(), onClick = { changing = true }, enabled = !state.busy) { Text(stringResource(R.string.parental_change_password)) }
                            TextButton(modifier = Modifier.tvFocus(), onClick = { confirmReset = true }, enabled = !state.busy, colors = resetColors) {
                                Text(stringResource(R.string.parental_reset))
                            }
                        }
                    }
                }
                state.error?.let { error -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                } }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.parental_categories_help), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ContentType.entries.forEach { option ->
                                FilterChip(modifier = Modifier.tvFocus(), selected = type == option, onClick = {
                                    if (type != option) { type = option; query = ""; if (!tv) focus.clearFocus() }
                                }, label = { Text(option.label()) })
                            }
                        }
                        if (tv) BrowseSearchField(query, { query = it }, stringResource(R.string.parental_search_categories),
                            Modifier.fillMaxWidth())
                        else OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(R.string.parental_search_categories)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                            trailingIcon = { if (query.isNotEmpty()) ActionIcon(R.drawable.ic_close,
                                stringResource(R.string.clear_search)) { query = "" } },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }))
                    }
                }
                if (state.categoriesBusy || state.busy) item(span = { GridItemSpan(maxLineSpan) }) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (state.categoriesFailed) item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Text(stringResource(R.string.parental_categories_error), color = MaterialTheme.colorScheme.error)
                        TextButton(modifier = Modifier.tvFocus(), onClick = model::loadCategories) { Text(stringResource(R.string.retry)) }
                    }
                }
                if (results.isEmpty() && !state.categoriesBusy && !state.categoriesFailed) item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(if (query.isBlank()) R.string.empty_category else R.string.no_search_results))
                }
                items(results, key = { type.name + ":" + it.id }) { category ->
                    val manual = categoryKey(session.connection, type, category.id) in state.policy.blockedCategories
                    val inherited = category.id in blockedIds && !manual
                    val enabled = !state.busy && !inherited
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).tvFocus().toggleable(manual || inherited, enabled = enabled,
                            role = Role.Checkbox, onValueChange = { model.setCategory(type, category.id, it) })
                            .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Checkbox(manual || inherited, onCheckedChange = null, enabled = enabled)
                            Text(category.name.ifBlank { stringResource(R.string.unnamed_category) }, Modifier.weight(1f))
                            if (inherited) Icon(painterResource(R.drawable.ic_lock), contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    if (confirmReset) AlertDialog(onDismissRequest = { confirmReset = false },
        title = { Text(stringResource(R.string.parental_reset)) },
        text = { Text(stringResource(R.string.parental_reset_warning)) },
        confirmButton = { TextButton(modifier = Modifier.tvFocus(), onClick = {
            confirmReset = false; password = ""; confirmation = ""; changing = false
            query = ""; type = ContentType.LIVE; model.reset()
        }, enabled = !state.busy, colors = resetColors) { Text(stringResource(R.string.parental_reset)) } },
        dismissButton = { TextButton(modifier = Modifier.tvFocus().tvInitialFocus(), onClick = { confirmReset = false }) { Text(stringResource(R.string.cancel)) } })
}
