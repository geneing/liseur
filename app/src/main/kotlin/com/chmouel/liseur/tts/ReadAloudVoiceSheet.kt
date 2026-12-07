package com.chmouel.liseur.tts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.windowWidth
import java.util.Locale
import kotlinx.coroutines.launch
import org.readium.r2.shared.publication.Locator

private sealed interface SheetLoad {
    data object Loading : SheetLoad
    data object NotSetUp : SheetLoad
    class Loaded(val sheet: VoiceSheet) : SheetLoad
}

/**
 * Picks the language a book is read in and the voice for it. Looking
 * changes nothing; Apply remembers the voice for the language and reads
 * on in it. With [pending], the book waits for the answer before a word
 * is spoken, and dismissing the sheet gives up reading it. [standalone],
 * opened to answer a problem, has no session to read on in: it is not
 * dismissed by reading that ended, Apply only saves, and the settings
 * open in place without a hold to read on from. [settingsFirst] opens
 * them at once, for a service that refused its key or its model's terms.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadAloudVoiceSheet(
    feature: SpeechReadAloud,
    bookId: String,
    pending: PendingChoice?,
    start: (Locator, SpeechTranslation?) -> Unit,
    onDismiss: () -> Unit,
    standalone: Boolean = false,
    settingsFirst: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var load by remember { mutableStateOf<SheetLoad>(SheetLoad.Loading) }
    var settingsOpen by remember { mutableStateOf(settingsFirst) }
    // Taken when the settings open: changing the service there ends the session.
    var restart by remember { mutableStateOf<ReadAloudRestart?>(null) }
    DisposableEffect(Unit) { onDispose { restart?.release() } }
    LaunchedEffect(reload, pending) {
        load = SheetLoad.Loading
        val sheet = feature.voiceSheet(bookId, restart)
        // Still read or asked with the same service: nothing to start again.
        if (sheet != null && sheet.restart == null) {
            restart?.release()
            restart = null
        }
        load = sheet?.let(SheetLoad::Loaded) ?: SheetLoad.NotSetUp
    }
    // Reading ended some other way, from the notification or at the end of
    // the book: there is nothing left to pick a voice for.
    val reading = feature.session.collectAsStateWithLifecycle().value?.bookId == bookId
    LaunchedEffect(standalone, settingsOpen, reading, pending) {
        if (standalone || settingsOpen || reading || pending != null) return@LaunchedEffect
        if (restart?.let { it.held && it.wanted } == true) return@LaunchedEffect
        onDismiss()
    }
    val openSettings = {
        if (!standalone && restart?.held != true) restart = feature.holdForRestart(bookId, start)
        settingsOpen = true
    }
    val dismiss = {
        if (pending != null) feature.cancelChoice(bookId)
        onDismiss()
    }

    LiseurModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = contentWidthCap(windowWidth()))
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.read_aloud_voice_sheet_title),
                style = MaterialTheme.typography.titleMedium,
            )
            when (val l = load) {
                SheetLoad.Loading -> Note(stringResource(R.string.read_aloud_voice_sheet_loading))
                SheetLoad.NotSetUp -> {
                    Note(stringResource(R.string.read_aloud_notice_not_set_up), error = true)
                    Buttons(
                        onSettings = openSettings,
                        onCancel = dismiss,
                        onApply = null,
                    )
                }
                is SheetLoad.Loaded -> Choice(
                    sheet = l.sheet,
                    onSettings = openSettings,
                    onCancel = dismiss,
                    onApply = { language, voice, direction ->
                        scope.launch {
                            // Nothing saved: the service, server or model changed meanwhile.
                            if (feature.applyVoice(l.sheet, language, voice, direction)) onDismiss() else reload++
                        }
                    },
                )
            }
        }
    }

    if (settingsOpen) {
        val close: () -> Unit = {
            settingsOpen = false
            reload++
        }
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) { feature.SettingsScreen(onBack = close) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColumnScope.Choice(
    sheet: VoiceSheet,
    onSettings: () -> Unit,
    onCancel: () -> Unit,
    onApply: (language: String, voice: String, direction: String) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val catalogue = sheet.catalogue
    val service = sheet.service
    val fetching by service.fetching.collectAsStateWithLifecycle(initialValue = null)
    // The locale shown, reported by the picker; the picker opens on the voice in use.
    var language by remember(sheet) {
        // With no voice saying what it speaks, the language asked about is the one to name.
        mutableStateOf(if (catalogue.voices.any { it.languages != null }) null else sheet.language)
    }
    var voice by remember(sheet) {
        mutableStateOf(
            sheet.choice?.voice?.takeIf { id -> catalogue.voices.any { it.id == id } }
                ?: sheet.language?.let { VoiceResolver.voiceFor(it, catalogue, sheet.preferences) },
        )
    }
    var direction by remember(sheet) { mutableStateOf(sheet.narrationDirection) }
    var directionOpen by remember(sheet) { mutableStateOf(false) }
    var applying by remember(sheet) { mutableStateOf(false) }
    // The picker reports the locale it opens on once; only a later pick starts on that locale's first voice.
    var opened by remember(sheet) { mutableStateOf(false) }
    val languages = remember(sheet, locale) { languageChoices(sheet, locale) }
    val unclassified = catalogue.voices.filter { it.languages == null }
    val groups = VoiceResolver.locales(
        catalogue.voices.filter { it.languages != null },
        locale,
        sheet.choice?.voice,
    ).map { (tag, voices) ->
        tag to voices.sortedBy { service.voiceRank(it.id) }.map { candidate -> voiceRow(service, candidate.id, tag, locale) }
    }

    sheet.reason?.let { reason ->
        Note(
            when (reason) {
                ChoiceReason.Missing -> stringResource(R.string.read_aloud_voice_reason_missing)
                ChoiceReason.Ambiguous -> stringResource(R.string.read_aloud_voice_reason_ambiguous)
                ChoiceReason.NoVoice -> stringResource(
                    R.string.read_aloud_voice_reason_no_voice,
                    (sheet.book as? BookLanguage.Known)?.tag?.let { localeLabel(it, locale) }.orEmpty(),
                )
                ChoiceReason.CatalogueFailed -> stringResource(R.string.read_aloud_voice_reason_failed)
            },
        )
    }

    Column(
        Modifier
            .padding(top = 8.dp)
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState()),
    ) {
        if (groups.isNotEmpty()) {
            LanguageVoicePicker(
                groups = groups,
                value = language,
                selected = voice,
                locale = locale,
                asked = sheet.language,
                // A locale picked later starts on its remembered voice, else its first.
                onLocale = { tag ->
                    language = tag
                    val rows = groups.firstOrNull { it.first == tag }?.second.orEmpty()
                    if (opened && rows.none { it.id == voice }) {
                        val remembered = VoiceResolver.voiceFor(tag, catalogue, sheet.preferences)
                        voice = rows.firstOrNull { it.id == remembered }?.id ?: rows.firstOrNull()?.id
                    }
                    opened = true
                },
                onSelect = { voice = it },
                downloading = fetching,
                onDownload = { id -> service.download(id) },
            )
        } else {
            // No voice says what it speaks: the language is the reader's to name, then one of the voices below.
            LanguageDropdown(
                value = language,
                options = languages,
                locale = locale,
                onPick = { choice ->
                    if (choice != language) {
                        language = choice
                        voice = VoiceResolver.voiceFor(choice, catalogue, sheet.preferences)
                    }
                },
            )
            language?.let { said ->
                Note(stringResource(R.string.read_aloud_voice_sheet_none, localeLabel(said, locale)))
            }
        }
        if (unclassified.isNotEmpty()) {
            Text(
                text = stringResource(R.string.read_aloud_voice_sheet_other),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                text = stringResource(
                    R.string.read_aloud_voice_sheet_other_detail,
                    language?.let { localeLabel(it, locale) }.orEmpty(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.selectableGroup()) {
                unclassified.forEach { candidate ->
                    val row = voiceRow(service, candidate.id, null, locale)
                    VoiceChoiceRow(
                        label = row.label,
                        detail = row.detail,
                        previewName = row.label,
                        selected = candidate.id == voice,
                        speaking = false,
                        onSelect = { voice = candidate.id },
                        onPreview = null,
                    )
                }
            }
        }
        if (catalogue.failed) Note(stringResource(R.string.read_aloud_voice_sheet_failed), error = true)
    }

    if (voice?.let { service.needsDownload(it) } == true) {
        Note(stringResource(R.string.read_aloud_voice_sheet_not_downloaded))
    }

    if (sheet.service.supportsNarrationDirection) {
        TextButton(onClick = { directionOpen = !directionOpen }) {
            Text(stringResource(if (direction.isBlank()) R.string.narration_direction_default else R.string.narration_direction_custom))
        }
        if (directionOpen) {
            OutlinedTextField(
                value = direction,
                onValueChange = { direction = it },
                label = { Text(stringResource(R.string.narration_direction)) },
                placeholder = { Text(stringResource(R.string.narration_direction_example)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = { direction = "" }) { Text(stringResource(R.string.book_preferences_clear)) }
        }
    }

    val ready = language != null && voice != null && !applying
    Buttons(
        onSettings = onSettings,
        onCancel = onCancel,
        onApply = {
            val l = language
            val v = voice
            if (l != null && v != null) {
                applying = true
                onApply(l, v, direction)
            }
        }.takeIf { ready },
    )
}

/** [voice] as a picker row: its name, its detail line, and whether the service still has to fetch it. */
@Composable
private fun voiceRow(service: SpeechService, voice: String, tag: String?, locale: Locale): VoiceRowData {
    val detail = service.voiceDetail(voice).ifBlank {
        // A service that says which country a voice is from and nothing else.
        tag?.let { listOfNotNull(VoiceLabel.flag(it), Locale.forLanguageTag(it).getDisplayCountry(locale)).joinToString(" ") }
            .orEmpty()
    }
    return VoiceRowData(
        id = voice,
        label = service.voiceLabel(voice),
        detail = detail,
        downloadable = service.needsDownload(voice),
    )
}

@Composable
private fun Note(text: String, error: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

/** The sheet's buttons; a null [onApply] disables Apply. */
@Composable
private fun Buttons(onSettings: () -> Unit, onCancel: () -> Unit, onApply: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onSettings) { Text(stringResource(R.string.read_aloud_voice_sheet_settings)) }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
            TextButton(onClick = { onApply?.invoke() }, enabled = onApply != null) {
                Text(stringResource(R.string.read_aloud_voice_sheet_apply))
            }
        }
    }
}

/**
 * The languages offered: the book's and the session's first, then the rest
 * by name. Voices that do not say what they speak may be given any
 * language, so then every language is offered.
 */
private fun languageChoices(sheet: VoiceSheet, locale: Locale): List<String> {
    val first = buildList {
        when (val book = sheet.book) {
            is BookLanguage.Known -> add(book.tag)
            is BookLanguage.Ambiguous -> addAll(book.tags)
            BookLanguage.Missing -> Unit
        }
        sheet.choice?.let { add(it.language) }
    }.map(SpeechLanguage::primary).distinct()
    val others = sheet.languages.toMutableSet()
    if (sheet.catalogue.voices.any { it.languages == null }) {
        Locale.getISOLanguages().mapNotNullTo(others) { SpeechLanguage.normalize(it) }
    }
    return first + (others - first.toSet()).sortedBy { localeLabel(it, locale).lowercase(locale) }
}
