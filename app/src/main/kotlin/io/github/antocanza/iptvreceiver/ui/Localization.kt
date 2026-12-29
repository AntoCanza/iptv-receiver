package io.github.antocanza.iptvreceiver.ui

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.model.FailureReason

internal val supportedLanguages = linkedMapOf(
    "en" to "English", "it" to "Italiano", "es" to "Español", "fr" to "Français",
    "de" to "Deutsch", "pt" to "Português", "ar" to "العربية", "ru" to "Русский",
    "zh-Hans" to "简体中文", "ja" to "日本語",
)

@Composable
internal fun LanguageSelector(modifier: Modifier = Modifier, asRow: Boolean = false) {
    var expanded by remember { mutableStateOf(false) }
    val title = stringResource(R.string.language)
    val device = stringResource(R.string.language_system)
    val selected = AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore(',')
    if (asRow) {
        PreferenceRow(R.drawable.ic_language, title, modifier.tvFocus().clickable(role = Role.Button) { expanded = true },
            description = supportedLanguages[selected] ?: device, minHeight = 76.dp) {
            Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else ActionIcon(R.drawable.ic_language, title, modifier) { expanded = true }
    if (expanded) AlertDialog(onDismissRequest = { expanded = false }, title = { Text(title) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).selectableGroup()) {
                (mapOf("" to device) + supportedLanguages).forEach { (tag, name) ->
                    val checked = selected == tag
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).tvFocus().tvInitialFocus(checked).selectable(checked, role = Role.RadioButton, onClick = {
                        expanded = false
                        AppCompatDelegate.setApplicationLocales(if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList()
                            else LocaleListCompat.forLanguageTags(tag))
                    }).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(checked, onClick = null)
                        Text(name, style = MaterialTheme.typography.bodyLarge,
                            color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        },
        confirmButton = { TextButton(modifier = Modifier.tvFocus(), onClick = { expanded = false }) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun FailureReason.localized(): String = stringResource(when (this) {
    FailureReason.INVALID_SERVER -> R.string.err_invalid_server
    FailureReason.CREDENTIALS_REQUIRED -> R.string.err_credentials_required
    FailureReason.AUTHENTICATION_FAILED -> R.string.err_authentication_failed
    FailureReason.LOGIN_FAILED -> R.string.err_login_failed
    FailureReason.INACTIVE_ACCOUNT -> R.string.err_inactive_account
    FailureReason.EXPIRED_ACCOUNT -> R.string.err_expired_account
    FailureReason.SELECT_EPISODE -> R.string.err_select_episode
    FailureReason.INVALID_STREAM -> R.string.err_invalid_stream
    FailureReason.UNREACHABLE -> R.string.err_unreachable
    FailureReason.REDIRECTED -> R.string.err_redirected
    FailureReason.ACCESS_DENIED -> R.string.err_access_denied
    FailureReason.UNAVAILABLE -> R.string.err_unavailable
    FailureReason.EMPTY_RESPONSE -> R.string.err_empty_response
    FailureReason.UNSUPPORTED_RESPONSE -> R.string.err_unsupported_response
    FailureReason.TOO_LARGE -> R.string.err_too_large
    FailureReason.RESPONSE_UNREADABLE -> R.string.err_response_unreadable
    FailureReason.SAVE_FAILED -> R.string.err_save_failed
    FailureReason.REMOVE_FAILED -> R.string.err_remove_failed
    FailureReason.PARENTAL_BLOCKED -> R.string.parental_blocked
    FailureReason.UNKNOWN -> R.string.err_unknown
})
