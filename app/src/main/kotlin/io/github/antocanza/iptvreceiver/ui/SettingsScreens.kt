package io.github.antocanza.iptvreceiver.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.antocanza.iptvreceiver.R
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
internal fun NavigationCard(@DrawableRes icon: Int, title: String, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        PreferenceRow(icon, title) { PreferenceChevron() }
    }
}

@Composable
internal fun PreferenceIcon(@DrawableRes icon: Int, tint: Color = MaterialTheme.colorScheme.primary) {
    Box(Modifier.size(40.dp).background(tint.copy(alpha = 0.12f), MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun PreferenceRow(@DrawableRes icon: Int, title: String, modifier: Modifier = Modifier,
    description: String? = null, minHeight: Dp = 72.dp, tint: Color = MaterialTheme.colorScheme.primary,
    trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = minHeight).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PreferenceIcon(icon, tint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (description != null) Text(description, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

@Composable
private fun PreferenceChevron() {
    Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PreferenceLink(@DrawableRes icon: Int, title: String, open: () -> Unit, initial: Boolean) {
    PreferenceRow(icon, title, Modifier.tvFocus().tvInitialFocus(initial).clickable(role = Role.Button, onClick = open),
        minHeight = if (LocalTv.current) 72.dp else 64.dp,
        tint = MaterialTheme.colorScheme.secondary) { PreferenceChevron() }
}

@Composable
private fun PreferenceDivider() {
    HorizontalDivider(Modifier.padding(start = 68.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun PreferenceGroup(title: String, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface)
        Card(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun SettingsScreen(account: () -> Unit, server: () -> Unit, parental: () -> Unit, viewing: () -> Unit,
    downloads: () -> Unit, volumeLevelingEnabled: Boolean, onVolumeLevelingChange: (Boolean) -> Unit,
    autoplayNext: Boolean, onAutoplayChange: (Boolean) -> Unit) {
    var last by rememberSaveable { mutableStateOf(R.string.settings_volume_leveling) }
    val start = remember { last }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 740.dp && LocalDensity.current.fontScale <= 1.4f
        FlowRow(Modifier.widthIn(max = if (wide) 1120.dp else 680.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(if (wide) 24.dp else 16.dp),
            maxItemsInEachRow = if (wide) 2 else 1, horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            PreferenceGroup(stringResource(R.string.settings_preferences), Modifier.weight(1f)) {
                PreferenceRow(R.drawable.ic_audio, stringResource(R.string.settings_volume_leveling),
                    Modifier.tvFocus().tvInitialFocus(start == R.string.settings_volume_leveling)
                        .toggleable(volumeLevelingEnabled, role = Role.Switch, onValueChange = onVolumeLevelingChange),
                    description = stringResource(R.string.settings_volume_leveling_help), minHeight = 96.dp) {
                    Switch(checked = volumeLevelingEnabled, onCheckedChange = null)
                }
                PreferenceDivider()
                // Changing the locale recreates the activity. Restore the language row itself.
                LanguageSelector(Modifier.tvInitialFocus(start == R.string.language).onFocusChanged {
                    if (it.isFocused) last = R.string.language
                }, asRow = true)
                PreferenceDivider()
                PreferenceRow(R.drawable.ic_download, stringResource(R.string.downloads),
                    Modifier.tvFocus().tvInitialFocus(start == R.string.downloads)
                        .clickable(role = Role.Button) { last = R.string.downloads; downloads() }, minHeight = 72.dp) { PreferenceChevron() }
                PreferenceDivider()
                PreferenceRow(R.drawable.ic_play, stringResource(R.string.autoplay_next),
                    Modifier.tvFocus().tvInitialFocus(start == R.string.autoplay_next)
                        .onFocusChanged { if (it.isFocused) last = R.string.autoplay_next }
                        .toggleable(autoplayNext, role = Role.Switch, onValueChange = onAutoplayChange),
                    description = stringResource(R.string.autoplay_next_help), minHeight = 96.dp) {
                    Switch(checked = autoplayNext, onCheckedChange = null)
                }
            }
            PreferenceGroup(stringResource(R.string.settings_account_privacy), Modifier.weight(1f)) {
                PreferenceLink(R.drawable.ic_account, stringResource(R.string.settings_account),
                    { last = R.string.settings_account; account() }, start == R.string.settings_account)
                PreferenceDivider()
                PreferenceLink(R.drawable.ic_server, stringResource(R.string.settings_server),
                    { last = R.string.settings_server; server() }, start == R.string.settings_server)
                PreferenceDivider()
                PreferenceLink(R.drawable.ic_lock, stringResource(R.string.parental_controls),
                    { last = R.string.parental_controls; parental() }, start == R.string.parental_controls)
                PreferenceDivider()
                PreferenceLink(R.drawable.ic_history, stringResource(R.string.watch_storage_title),
                    { last = R.string.watch_storage_title; viewing() }, start == R.string.watch_storage_title)
            }
        }
    }
}

@Composable
internal fun SettingsPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }
}

@Composable
internal fun ViewingDataSettingsScreen(state: ViewingDataState, clear: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    SettingsPage {
        Card(Modifier.fillMaxWidth()) {
            PreferenceRow(R.drawable.ic_history, stringResource(R.string.watch_history),
                description = stringResource(R.string.watch_storage_help))
        }
        if (state.failed) Text(stringResource(R.string.watch_clear_error), color = MaterialTheme.colorScheme.error)
        if (state.cleared) Text(stringResource(R.string.watch_cleared), color = MaterialTheme.colorScheme.primary)
        OutlinedButton(onClick = { confirming = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().tvFocus(),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Text(stringResource(R.string.watch_clear))
        }
    }
    if (confirming) AlertDialog(onDismissRequest = { confirming = false },
        title = { Text(stringResource(R.string.watch_clear)) }, text = { Text(stringResource(R.string.watch_clear_confirm)) },
        confirmButton = { TextButton(modifier = Modifier.tvFocus(), onClick = { confirming = false; clear() }, enabled = !state.busy) {
            Text(stringResource(R.string.watch_clear), color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(modifier = Modifier.tvFocus().tvInitialFocus(), onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun AccountSettingsScreen(session: Session, signOut: () -> Unit) {
    val account = session.account
    val locale = LocalConfiguration.current.locales[0]
    val expiry = remember(account.expiresAtSeconds, locale) { formatProviderTime(account.expiresAtSeconds, locale) }
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    SettingsPage {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                SettingsValue(R.drawable.ic_account, stringResource(R.string.username), session.connection.username)
                SettingsValue(R.drawable.ic_info, stringResource(R.string.settings_status),
                    stringResource(if (account.isTrial == true) R.string.account_trial else R.string.account_active))
                expiry?.let { SettingsValue(R.drawable.ic_calendar, stringResource(R.string.settings_expiry), it) }
                account.maxConnections?.let { SettingsValue(R.drawable.ic_server, stringResource(R.string.settings_connection_limit), it.toString()) }
                account.activeConnections?.let { SettingsValue(R.drawable.ic_history,
                    stringResource(R.string.settings_active_connections), it.toString()) }
            }
        }
        OutlinedButton(onClick = { confirmSignOut = true }, modifier = Modifier.fillMaxWidth().tvFocus(),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Icon(painterResource(R.drawable.ic_logout), contentDescription = null)
            Text(stringResource(R.string.sign_out), Modifier.padding(start = 8.dp))
        }
    }
    if (confirmSignOut) AlertDialog(onDismissRequest = { confirmSignOut = false },
        title = { Text(stringResource(R.string.sign_out_confirm_title)) },
        text = { Text(stringResource(R.string.sign_out_confirm_message)) },
        confirmButton = { TextButton(modifier = Modifier.tvFocus(), onClick = { confirmSignOut = false; signOut() }) { Text(stringResource(R.string.sign_out)) } },
        dismissButton = { TextButton(modifier = Modifier.tvFocus().tvInitialFocus(), onClick = { confirmSignOut = false }) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun ServerSettingsScreen(session: Session) {
    val locale = LocalConfiguration.current.locales[0]
    val server = session.account.serverInfo
    val serverTime = remember(server, locale) { formatProviderTime(server.timeAtSignInSeconds, locale, server.timezone, includeTime = true) }
    val scheme = remember(session.connection) { runCatching { URI(session.connection.serverUrl).scheme?.uppercase(Locale.ROOT) }.getOrNull() }
    var expanded by rememberSaveable { mutableStateOf(false) }
    SettingsPage {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                SettingsValue(R.drawable.ic_server, stringResource(R.string.settings_address), session.connection.serverUrl)
                scheme?.let { SettingsValue(if (it == "HTTPS") R.drawable.ic_lock else R.drawable.ic_server,
                    stringResource(R.string.settings_protocol), it) }
                server.timezone?.let { SettingsValue(R.drawable.ic_language, stringResource(R.string.settings_timezone), it) }
                if (serverTime != null || session.account.liveFormats.isNotEmpty()) {
                    TextButton(modifier = Modifier.tvFocus().tvInitialFocus(), onClick = { expanded = !expanded }) {
                        Icon(painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more), contentDescription = null)
                        Text(stringResource(if (expanded) R.string.metadata_show_less else R.string.metadata_more_details), Modifier.padding(start = 8.dp))
                    }
                    if (expanded) {
                        serverTime?.let { SettingsValue(R.drawable.ic_clock, stringResource(R.string.settings_server_time), it) }
                        if (session.account.liveFormats.isNotEmpty()) SettingsValue(R.drawable.ic_live_tv, stringResource(R.string.settings_formats),
                            session.account.liveFormats.joinToString(" · ") { if (it == "ts") "MPEG-TS" else "HLS" })
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsValue(@DrawableRes icon: Int, label: String, value: String) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PreferenceIcon(icon, MaterialTheme.colorScheme.secondary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium)
        }
    }
}

internal fun formatProviderTime(seconds: Long?, locale: Locale, timezone: String? = null, includeTime: Boolean = false): String? =
    seconds?.let { runCatching {
        val formatter = if (includeTime) DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        formatter.withLocale(locale).format(Instant.ofEpochSecond(it).atZone(timezone?.let(ZoneId::of) ?: ZoneId.systemDefault()))
    }.getOrNull() }
