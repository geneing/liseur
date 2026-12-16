package com.chmouel.liseur.translate

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.chmouel.liseur.R
import com.chmouel.liseur.ui.LocalEInk
import kotlinx.coroutines.flow.flowOf

/** A language list the panel shows instead of the translation. */
private enum class LookupPicking { Source, Target }

/** What came back for one word translation. */
private sealed interface LookupOutcome {
    data class Done(val text: String) : LookupOutcome
    data class Failed(val error: TranslationError) : LookupOutcome
}

/**
 * The translation pane of the word lookup sheet: the word in the remembered
 * target language, with the source and target language buttons under it.
 * The chosen service is the reader's translation service; an unconfigured
 * one offers the translation settings instead of sending anything.
 */
@Composable
internal fun WordTranslationPanel(
    feature: ServiceTranslate,
    word: String,
    declared: List<String>,
    storedSource: String?,
    storedTarget: String?,
    onPairChange: (String?, String?) -> Unit,
) {
    val ui = LocalConfiguration.current.locales[0]
    val service by feature.service.collectAsState(initial = null)
    val choice by feature.choice.collectAsState(initial = null)
    val chosen by feature.chosen.collectAsState()
    val globalTarget by remember(feature) { feature.target }.collectAsState(initial = null)
    val configured by remember(service) { service?.configured ?: flowOf(null) }
        .collectAsState(initial = null)
    val fallbackSource = remember(declared) { TranslationLanguages.source(declared) }
    var pickedSource by remember { mutableStateOf(storedSource) }
    var pickedTarget by remember { mutableStateOf(storedTarget) }
    LaunchedEffect(storedSource) { if (storedSource != null) pickedSource = storedSource }
    LaunchedEffect(storedTarget) { if (storedTarget != null) pickedTarget = storedTarget }
    val source = pickedSource ?: fallbackSource
    val target = pickedTarget ?: TranslationLanguages.target(globalTarget, ui)
    var picking by rememberSaveable { mutableStateOf<LookupPicking?>(null) }
    var settings by remember { mutableStateOf<Boolean?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed++ }
    var offered by remember(service, source) { mutableStateOf<Map<String, PairState>?>(null) }
    var offeredKnown by remember(service, source) { mutableStateOf(false) }
    LaunchedEffect(service, source, resumed) {
        val current = service ?: return@LaunchedEffect
        current.refresh()
        offered = current.targets(source)
        offeredKnown = true
    }

    val current = service
    val ready = chosen && configured == true
    val step = if (current == null || configured == null || !offeredKnown) {
        null
    } else {
        TranslationStep.of(word, ready, current.detectsLanguage, source, target, offered)
    }
    var askedTarget by rememberSaveable(word) { mutableStateOf(false) }
    LaunchedEffect(step) {
        if (step == TranslationStep.Same && !askedTarget && picking == null) {
            askedTarget = true
            picking = LookupPicking.Target
        }
    }
    var outcome by remember { mutableStateOf<LookupOutcome?>(null) }
    LaunchedEffect(step, word, source, target, choice, attempt) {
        outcome = null
        if (step != TranslationStep.Translate || current == null) return@LaunchedEffect
        outcome = try {
            LookupOutcome.Done(feature.translate(current, word, source, target))
        } catch (error: TranslationError) {
            LookupOutcome.Failed(error)
        }
    }
    val destination by produceState<String?>(null, current, choice) {
        value = current?.let { feature.destination(it) }
    }
    var downloading by remember { mutableStateOf(false) }

    when (picking) {
        LookupPicking.Source -> SourcePicker(
            service = current,
            selected = source,
            pinned = remember(declared, source) {
                (TranslationLanguages.declared(declared) + listOfNotNull(source)).distinct()
            },
            onPick = {
                pickedSource = it
                picking = null
                onPairChange(it, target)
            },
            onBack = { picking = null },
        )
        LookupPicking.Target -> TargetPicker(
            service = current,
            source = source,
            selected = target,
            pinned = listOfNotNull(
                storedTarget,
                target,
                TranslationLanguages.of(ui.toLanguageTag()),
            ).distinct(),
            prompt = if (step == TranslationStep.Same && source != null) {
                stringResource(R.string.translation_same_choose, TranslationLanguages.name(source, ui))
            } else {
                null
            },
            onPick = {
                pickedTarget = it
                picking = null
                onPairChange(source, it)
            },
            onBack = { picking = null },
        )
        null -> {
            val hasDownloads by produceState(false, current) { value = current?.hasDownloads() == true }
            val sourceName = source?.let { TranslationLanguages.name(it, ui) }
            val targetName = TranslationLanguages.name(target, ui)
            val name = destination ?: stringResource(current?.label ?: R.string.translation_provider_device)
            val body: Body = when (step) {
                null -> Body.Busy
                TranslationStep.TooLong -> Body.Message(stringResource(R.string.translation_too_long))
                TranslationStep.NotSetUp -> Body.Message(
                    stringResource(R.string.translation_not_set_up),
                    stringResource(R.string.translation_open_settings),
                ) { settings = false }
                TranslationStep.NeedsSource -> Body.Message(
                    stringResource(R.string.translation_needs_source),
                    stringResource(R.string.translation_choose_language),
                    onAction = { picking = LookupPicking.Source },
                )
                TranslationStep.Same -> Body.Message(
                    stringResource(R.string.translation_same, targetName),
                    stringResource(R.string.translation_choose_language),
                    onAction = { picking = LookupPicking.Target },
                )
                TranslationStep.NotDownloaded -> notDownloaded(sourceName.orEmpty(), targetName, hasDownloads) {
                    downloading = true
                }
                TranslationStep.Unsupported -> unsupported(sourceName.orEmpty(), targetName) { settings = it }
                TranslationStep.Translate -> when (val result = outcome) {
                    null -> Body.Busy
                    is LookupOutcome.Done -> Body.Text(result.text)
                    is LookupOutcome.Failed -> failure(
                        result.error,
                        name,
                        sourceName.orEmpty(),
                        targetName,
                        hasDownloads,
                        onRetry = { attempt++ },
                        onSettings = { settings = it },
                        onDownload = { downloading = true },
                    )
                }
            }
            val eInk = LocalEInk.current
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // The translation fades in where "Translating…" was; e-paper shows it at once.
                Crossfade(
                    targetState = body,
                    animationSpec = if (eInk) snap() else tween(220),
                    label = "word translation",
                ) {
                    BodyContent(it)
                }
                LanguageRow(
                    sourceTag = source,
                    targetTag = target,
                    sourceName = sourceName ?: stringResource(
                        if (current?.detectsLanguage == true) R.string.translation_detected
                        else R.string.translation_choose_language,
                    ),
                    targetName = targetName,
                    copyable = (body as? Body.Text)?.text,
                    onPickSource = { picking = LookupPicking.Source },
                    onPickTarget = { picking = LookupPicking.Target },
                )
                if (body is Body.Text) {
                    if (current?.credited == true) {
                        current.Credit(MaterialTheme.colorScheme.surface, Modifier.padding(top = 4.dp))
                    } else {
                        Text(
                            text = destination?.let { stringResource(R.string.translation_attribution_service, it) }
                                ?: stringResource(R.string.translation_attribution_device),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (downloading && current != null) {
                current.Downloads(
                    source = source,
                    target = target,
                    onReady = {
                        downloading = false
                        resumed++
                        attempt++
                    },
                    onDismiss = { downloading = false },
                )
            }
        }
    }

    settings?.let { services ->
        val close: () -> Unit = { settings = null }
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) { feature.SettingsScreen(onBack = close, services = services) }
        }
    }
}
