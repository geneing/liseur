package com.chmouel.liseur.tts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import java.util.Locale
import kotlinx.coroutines.launch

/** One voice a picker lists: its name, its second line, and what its row offers. */
internal data class VoiceRowData(
    /** The service's id for it, as saved: the engine's voice name here. */
    val id: String,
    /** Its name without its language, as in "Star 04 (male)". */
    val label: String,
    /** The line under the name, its locale first: "English (United Kingdom) · On-device · ML Kit". */
    val detail: String = "",
    /** Whether its sample is playing, for a screen that plays one. */
    val speaking: Boolean = false,
    /** Plays or stops its sample; null for a screen that offers none. */
    val onPlay: (() -> Unit)? = null,
    /** Whether the engine still has to fetch it, so its row offers Download. */
    val downloadable: Boolean = false,
)

/** [language] as a list entry, its region kept: "English (United Kingdom)". */
internal fun localeLabel(language: String, locale: Locale): String =
    DeviceVoices.localeName(language, locale).replaceFirstChar { it.titlecase(locale) }

/**
 * The locale to show first: the one [selected] speaks, else one in the
 * language [asked] named, else the one of [locale]'s own language, else
 * the first; null when [groups] is empty.
 */
internal fun openingTag(
    groups: List<Pair<String, List<VoiceRowData>>>,
    selected: String?,
    asked: String?,
    locale: Locale,
): String? =
    groups.firstOrNull { (_, rows) -> rows.any { it.id == selected } }?.first
        ?: asked?.let { wanted ->
            groups.firstOrNull { SpeechLanguage.primary(it.first) == SpeechLanguage.primary(wanted) }?.first
        }
        ?: groups.firstOrNull { SpeechLanguage.primary(it.first) == locale.language }?.first
        ?: groups.firstOrNull()?.first

/**
 * A locale selector and the voices of the one it shows, the same in the
 * voice settings and in the player's voice sheet: [groups] are the locales
 * and their voices, [value] the locale shown (null opens on [selected]'s),
 * [asked] the language to open on when nothing is selected yet, and
 * [onLocale] reports the locale shown whenever it changes, so the screen
 * can remember it for Apply. [downloading] is the voice being fetched now;
 * a row whose voice is not installed offers Download.
 */
@Composable
internal fun LanguageVoicePicker(
    groups: List<Pair<String, List<VoiceRowData>>>,
    value: String?,
    selected: String?,
    locale: Locale,
    onLocale: (String) -> Unit,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    asked: String? = null,
    downloading: String? = null,
    onDownload: (suspend (String) -> Unit)? = null,
) {
    if (groups.isEmpty()) return
    val shown = value?.takeIf { tag -> groups.any { it.first == tag } }
        ?: openingTag(groups, selected, asked, locale)
        ?: return
    LaunchedEffect(shown) { onLocale(shown) }
    val scope = rememberCoroutineScope()
    Column(modifier.selectableGroup()) {
        LanguageDropdown(value = shown, options = groups.map { it.first }, locale = locale, onPick = onLocale)
        groups.first { it.first == shown }.second.forEach { row ->
            VoiceChoiceRow(
                label = row.label,
                detail = row.detail,
                previewName = row.label,
                selected = row.id == selected,
                speaking = row.speaking,
                onSelect = { onSelect(row.id) },
                onPreview = row.onPlay,
                download = when {
                    downloading == row.id -> VoiceDownloadAction.Waiting
                    row.downloadable -> onDownload?.let { fetch ->
                        VoiceDownloadAction.Available { scope.launch { fetch(row.id) } }
                    }
                    else -> null
                },
            )
        }
    }
}

/**
 * A dropdown of locales, one shown at a time, as "English (United
 * Kingdom)"; [value] is the one shown and [options] the ones to pick. The
 * voice list under it follows the pick, so a long list is one locale at a
 * time rather than every language at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LanguageDropdown(
    value: String?,
    options: List<String>,
    locale: Locale,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = open,
        onExpandedChange = { open = it },
        modifier = modifier.fillMaxWidth().padding(top = 12.dp),
    ) {
        OutlinedTextField(
            value = value?.let { localeLabel(it, locale) }.orEmpty(),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.read_aloud_voice_sheet_language)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { tag ->
                DropdownMenuItem(
                    text = { Text(localeLabel(tag, locale)) },
                    onClick = {
                        open = false
                        onPick(tag)
                    },
                )
            }
        }
    }
}
