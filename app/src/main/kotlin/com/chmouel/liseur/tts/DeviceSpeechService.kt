package com.chmouel.liseur.tts

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.ui.settings.RowDivider
import com.chmouel.liseur.ui.settings.search.SettingsEntries
import com.chmouel.liseur.ui.settings.search.settingsAnchor
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The voices of the device's own speech engine, the one chosen in
 * Android's settings. Only voices that work offline are offered, so no
 * text leaves the device; nothing needs setting up.
 */
internal class DeviceSpeechService(
    private val context: Context,
    private val settings: AppSettingsRepository,
    private val control: SessionControl,
) : SpeechService {
    override val id = DEVICE_SPEECH_PROVIDER_ID
    override val label = R.string.read_aloud_provider_device
    override val summary = R.string.read_aloud_provider_device_summary
    override val icon = Icons.Outlined.PhoneAndroid

    /** The device's engine takes one sentence at a time, so read aloud can put its own breaks in. */
    override val supportsBreaks = true

    private val engine = DeviceTts(context.applicationContext)
    private val mutableConfigured = MutableStateFlow(false)

    override val configured: Flow<Boolean> = flow {
        voices()
        emitAll(mutableConfigured)
    }

    val voice: Flow<String> = settings.settings.map { it.deviceVoice.orEmpty() }.distinctUntilChanged()

    /** The voices last listed, so labels can be shown without asking the engine again. */
    private val listed = MutableStateFlow<List<DeviceVoice>?>(null)

    /** The engine's own default voice, read when [listed] is. */
    val defaultVoice = MutableStateFlow<String?>(null)

    /** The star voice being fetched from the engine, or how the last one fared. */
    private val mutableDownload = MutableStateFlow<VoiceDownload?>(null)

    val download: StateFlow<VoiceDownload?> = mutableDownload

    /** The voice the last session or sample read with, for when none is saved. */
    private val used = MutableStateFlow<String?>(null)

    /** The engine's offline voices, or a failure when there is no engine. */
    suspend fun voices(): Result<List<DeviceVoice>> {
        val result = try {
            val voices = engine.voices()
            defaultVoice.value = engine.defaultVoice()
            listed.value = voices
            Result.success(voices)
        } catch (e: SpeechError) {
            Result.failure(e)
        }
        if (mutableDownload.value?.state != VoiceDownload.State.DOWNLOADING) mutableDownload.value = null
        mutableConfigured.value = deviceSpeechConfigured(result)
        return result
    }

    /**
     * Asks the engine for [id]'s data, which it fetches when asked to
     * speak with a voice it has not downloaded, and waits for it. The
     * engine reports no progress, so the row only says that it is
     * downloading; the voices are listed again once it answers.
     */
    suspend fun downloadVoice(id: String) {
        if (mutableDownload.value?.state == VoiceDownload.State.DOWNLOADING) return
        mutableDownload.value = VoiceDownload(id, VoiceDownload.State.DOWNLOADING)
        val ready = try {
            engine.download(id)
        } catch (e: CancellationException) {
            // The screen that asked is gone: nothing is being fetched, so a later one may ask.
            mutableDownload.value = null
            throw e
        }
        if (ready) voices()
        mutableDownload.value = VoiceDownload(
            id,
            if (ready) VoiceDownload.State.READY else VoiceDownload.State.FAILED,
        )
    }

    override suspend fun voice(s: AppSettings, voice: String?): SessionVoice? {
        val voices = voices().getOrNull() ?: return null
        val chosen = DeviceVoices.pick(voices, voice ?: s.deviceVoice, defaultVoice.value, Locale.getDefault())
            ?: return null
        used.value = chosen.id
        return SessionVoice(
            chosen.id,
            1,
            synthesizer = { text -> engine.synthesize(text, chosen.id) },
            // The engine takes one utterance at a time, so the breaks can be exact.
            breaks = ReadAloudBreaks.of(s.readAloudSentenceBreakMillis, s.readAloudParagraphFactor),
        )
    }

    /** Saves [voice], also as the one for its language, or the one being read when the engine does not say. */
    suspend fun setVoice(voice: String) {
        val before = settings.settings.first()
        val language = listed.value?.firstOrNull { it.id == voice }?.let(::languagesOf)
        val scope = scope()
        val remembered = scope != null &&
            remember(scope, VoiceResolver.settingsLanguage(language, control.sessionLanguage(this)), voice)
        if (!remembered) settings.setDeviceVoice(voice)
        if (settings.settings.first() != before) control.switchVoice()
    }

    private suspend fun scope(): VoiceScope? = engine.engine()?.let { VoiceScope(id, it, "") }

    override suspend fun catalogue(s: AppSettings): VoiceCatalogue? {
        val voices = voices().getOrNull() ?: return null
        val scope = scope() ?: return null
        return VoiceCatalogue(
            scope = scope,
            voices = voices.map { CatalogueVoice(it.id, languagesOf(it)) },
            default = defaultVoice.value,
            global = s.deviceVoice,
            defaults = DeviceVoices.preferred(voices),
        )
    }

    override suspend fun remember(scope: VoiceScope, language: String?, voice: String): Boolean {
        // The engine is chosen in Android's settings, so it is checked before the write rather than in it.
        if (scope() != scope) return false
        return settings.editReadAloudVoice {
            setDeviceVoice(voice)
            language?.let { remember(scope.preference(it, voice)) }
            true
        }
    }

    @Composable
    override fun voiceLabel(voice: String): String {
        val listed by listed.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { if (listed == null) voices() }
        return listed?.firstOrNull { it.id == voice }?.let { deviceVoiceLabel(it) } ?: voice
    }

    @Composable
    override fun voiceDetail(voice: String): String {
        val listed by listed.collectAsStateWithLifecycle()
        val locale = LocalConfiguration.current.locales[0]
        LaunchedEffect(Unit) { if (listed == null) voices() }
        return listed?.firstOrNull { it.id == voice }?.let { deviceVoiceDetail(it, locale) }.orEmpty()
    }

    override fun voiceRank(voice: String): Int =
        listed.value?.firstOrNull { it.id == voice }?.kind?.ordinal ?: DeviceVoices.rank(voice)

    override fun needsDownload(voice: String): Boolean =
        listed.value?.firstOrNull { it.id == voice }?.installed == false

    override suspend fun download(voice: String): Boolean {
        downloadVoice(voice)
        return listed.value?.firstOrNull { it.id == voice }?.installed == true
    }

    override val fetching: Flow<String?> = download
        .map { it?.takeIf { voice -> voice.state == VoiceDownload.State.DOWNLOADING }?.id }

    /** The voice reading: the saved one, else the one last used, else the one a session would pick. */
    @Composable
    private fun current(): DeviceVoice? {
        val stored by voice.collectAsStateWithLifecycle("")
        val used by used.collectAsStateWithLifecycle()
        val listed by listed.collectAsStateWithLifecycle()
        val default by defaultVoice.collectAsStateWithLifecycle()
        val locale = LocalConfiguration.current.locales[0]
        LaunchedEffect(Unit) { if (listed == null) voices() }
        return DeviceVoices.pick(listed.orEmpty(), stored.ifBlank { used }, default, locale)
    }

    @Composable
    override fun voiceName(): String = current()?.let { deviceVoiceLabel(it) }.orEmpty()

    @Composable
    override fun SettingsRows(feature: SpeechReadAloud, onManageServices: () -> Unit) = DeviceRows(feature, this)
}

internal fun deviceSpeechConfigured(voices: Result<List<DeviceVoice>>): Boolean =
    voices.getOrNull()?.any { it.installed } == true

/** A star voice's data being fetched by the engine, or how the last fetch ended. */
internal data class VoiceDownload(val id: String, val state: State) {
    enum class State { DOWNLOADING, READY, FAILED }
}

/**
 * What a voice is called: "Star 04 (male)", "TPC", or "Voice 3" for an id
 * with nothing readable in it. Only the words for a gender are translated.
 */
@Composable
internal fun deviceVoiceLabel(voice: DeviceVoice): String = when (val name = voice.name) {
    is DeviceVoice.Name.Star -> {
        val star = stringResource(R.string.read_aloud_device_voice_star, name.number)
        name.gender?.let { gender ->
            val word = stringResource(
                when (gender) {
                    VoiceLabel.Gender.FEMALE -> R.string.read_aloud_device_voice_female
                    VoiceLabel.Gender.MALE -> R.string.read_aloud_device_voice_male
                },
            )
            stringResource(R.string.read_aloud_device_voice_named, star, word)
        } ?: star
    }
    is DeviceVoice.Name.Code -> name.code
    is DeviceVoice.Name.Numbered -> stringResource(R.string.read_aloud_settings_device_voice_number, name.number)
}

/**
 * The line under a voice's name: the locale it speaks, which is what tells
 * an English (United Kingdom) voice from an English (United States) one,
 * then where it is made, whether it is an ML Kit one, and whether the
 * engine still has to download it.
 */
@Composable
internal fun deviceVoiceDetail(voice: DeviceVoice, locale: Locale): String {
    val parts = buildList {
        DeviceVoices.localeName(voice.language, locale).takeIf { it.isNotBlank() }?.let(::add)
        add(
            stringResource(
                if (voice.needsNetwork) R.string.read_aloud_device_voice_network else R.string.read_aloud_device_voice_on_device,
            ),
        )
        if (voice.kind == DeviceVoice.Kind.ML_KIT) add(stringResource(R.string.read_aloud_device_voice_ml_kit))
        if (!voice.installed) add(stringResource(R.string.read_aloud_device_voice_not_downloaded))
    }
    return parts.reduce { detail, part -> stringResource(R.string.read_aloud_device_voice_detail, detail, part) }
}

private sealed interface DeviceListing {
    data object Loading : DeviceListing
    data class Loaded(val voices: List<DeviceVoice>) : DeviceListing
    data object Failed : DeviceListing
}

@Composable
private fun DeviceRows(feature: SpeechReadAloud, service: DeviceSpeechService) {
    val context = LocalContext.current
    val stored by service.voice.collectAsState(initial = "")
    val default by service.defaultVoice.collectAsState()
    val download by service.download.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    val preview = rememberVoicePreview(feature)
    val sample = sampleSentence()
    var listing by remember { mutableStateOf<DeviceListing>(DeviceListing.Loading) }
    // The locale picked while the screen is open; nothing picked yet shows the one of the voice in use.
    var picked by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    // Coming back from Android's settings may bring new voices.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            listing = service.voices().fold({ DeviceListing.Loaded(it) }, { DeviceListing.Failed })
        }
    }

    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(text = stringResource(R.string.read_aloud_settings_voice), style = MaterialTheme.typography.bodyLarge)
        when (val l = listing) {
            DeviceListing.Loading -> Text(
                text = stringResource(R.string.read_aloud_settings_device_voices_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DeviceListing.Failed -> Text(
                text = stringResource(R.string.read_aloud_settings_device_voices_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            is DeviceListing.Loaded -> if (l.voices.isEmpty()) {
                Text(
                    text = stringResource(R.string.read_aloud_settings_device_voices_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Text(
                    text = stringResource(R.string.read_aloud_settings_voice_pick_detail),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val selected = DeviceVoices.pick(l.voices, stored, default, locale)?.id
                val groups = DeviceVoices.grouped(l.voices, locale).map { (tag, voices) ->
                    tag to voices.map { voice ->
                        val label = deviceVoiceLabel(voice)
                        VoiceRowData(
                            id = voice.id,
                            label = label,
                            detail = deviceVoiceDetail(voice, locale),
                            speaking = preview.playing == voice.id,
                            onPlay = {
                                if (preview.playing == voice.id) {
                                    preview.stop()
                                } else {
                                    preview.play(sample(tag), voice.id)
                                }
                            },
                            downloadable = service.needsDownload(voice.id),
                        )
                    }
                }
                LanguageVoicePicker(
                    groups = groups,
                    value = picked.ifBlank { null },
                    selected = selected,
                    locale = locale,
                    onLocale = { picked = it },
                    onSelect = { id -> scope.launch { service.setVoice(id) } },
                    modifier = Modifier.settingsAnchor(SettingsEntries.ReadAloudDeviceVoice),
                    downloading = download?.takeIf { it.state == VoiceDownload.State.DOWNLOADING }?.id,
                    onDownload = { service.downloadVoice(it) },
                )
                DeviceDownloadOutcome(download, l.voices)
            }
        }
        PreviewError(preview, Modifier.padding(top = 4.dp))
    }
    RowDivider()
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.read_aloud_settings_device_privacy),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = {
                try {
                    context.startActivity(Intent(TTS_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
                }
            },
        ) {
            Text(stringResource(R.string.read_aloud_settings_device_open))
        }
    }
}

/** Android's text-to-speech settings, where voices are added; not a public constant. */
private const val TTS_SETTINGS = "com.android.settings.TTS_SETTINGS"

/** What a voice row offers while the engine does not have the voice's data yet. */
internal sealed interface VoiceDownloadAction {
    /** Fetch the voice, which the engine does in its own time. */
    data class Available(val onDownload: () -> Unit) : VoiceDownloadAction

    /** The engine is fetching it; it reports no progress, only that it is working. */
    data object Waiting : VoiceDownloadAction
}

/** How the last download of a star voice ended, under the list. */
@Composable
private fun DeviceDownloadOutcome(download: VoiceDownload?, voices: List<DeviceVoice>) {
    val finished = download?.takeIf { it.state != VoiceDownload.State.DOWNLOADING } ?: return
    val name = voices.firstOrNull { it.id == finished.id }?.let { deviceVoiceLabel(it) } ?: return
    val failed = finished.state == VoiceDownload.State.FAILED
    Text(
        text = stringResource(
            if (failed) R.string.read_aloud_device_voice_download_failed else R.string.read_aloud_device_voice_ready,
            name,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/**
 * One connection to the default speech engine, opened when a voice is
 * needed and closed once nothing has used it for a while. Each sentence
 * is synthesized to a throwaway file, the audio being taken as the engine
 * makes it.
 */
private class DeviceTts(private val context: Context) {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var tts: TextToSpeech? = null
    private var users = 0
    private var closing: Job? = null

    /** Voice and request go together; the engine reads the voice when the request is queued. */
    private val queueing = Mutex()
    private val pending = ConcurrentHashMap<String, Utterance>()
    private val ids = AtomicLong()

    private class Utterance {
        var sampleRate = 0
        var encoding = 0
        var channels = 0
        val chunks = AudioChunks()
        val done = CompletableDeferred<Unit>()
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) = Unit

        override fun onBeginSynthesis(utteranceId: String, sampleRateInHz: Int, audioFormat: Int, channelCount: Int) {
            pending[utteranceId]?.apply {
                sampleRate = sampleRateInHz
                encoding = audioFormat
                channels = channelCount
            }
        }

        override fun onAudioAvailable(utteranceId: String, audio: ByteArray) {
            val utterance = pending[utteranceId] ?: return
            // The framework has already copied the chunk out of the Binder
            // buffer to hand it over; retaining the reference is all that
            // happens on this thread, so it returns at once. Joining the
            // chunks into one array waits until the utterance is done.
            if (!utterance.chunks.add(audio)) {
                utterance.done.completeExceptionally(SpeechError.InvalidResponse("too much audio"))
            }
        }

        override fun onDone(utteranceId: String) {
            pending[utteranceId]?.done?.complete(Unit)
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) = onError(utteranceId, TextToSpeech.ERROR)

        override fun onError(utteranceId: String, errorCode: Int) {
            pending[utteranceId]?.done?.completeExceptionally(SpeechError.InvalidResponse("engine error $errorCode"))
        }

        override fun onStop(utteranceId: String, interrupted: Boolean) {
            pending[utteranceId]?.done?.completeExceptionally(SpeechError.InvalidResponse("stopped"))
        }
    }

    private suspend fun <T> use(block: suspend (TextToSpeech) -> T): T {
        val engine = lock.withLock {
            closing?.cancel()
            (tts ?: open().also { tts = it }).also { users++ }
        }
        try {
            return block(engine)
        } finally {
            lock.withLock {
                users--
                if (users == 0) {
                    closing = scope.launch {
                        delay(IDLE_MILLIS)
                        lock.withLock {
                            if (users == 0) {
                                tts?.shutdown()
                                tts = null
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun open(): TextToSpeech = withContext(Dispatchers.Main) {
        val status = CompletableDeferred<Int>()
        val engine = TextToSpeech(context) { status.complete(it) }
        if (status.await() != TextToSpeech.SUCCESS) {
            engine.shutdown()
            throw SpeechError.InvalidResponse("no speech engine")
        }
        engine.setOnUtteranceProgressListener(listener)
        engine
    }

    suspend fun voices(): List<DeviceVoice> = use { tts -> DeviceVoices.offline(engineVoices(tts)) }

    /** The package of the engine voices come from, or null when there is no engine. */
    suspend fun engine(): String? = try {
        use { it.defaultEngine }
    } catch (_: SpeechError) {
        null
    }

    suspend fun defaultVoice(): String? = try {
        use { it.defaultVoice?.name }
    } catch (_: SpeechError) {
        null
    }

    suspend fun synthesize(text: String, voiceId: String): SpeechAudio {
        // A long utterance can come back with a clause dropped from its
        // middle, with no silence after it to betray the loss, so long
        // sentences are said in clause pieces short enough to be spoken
        // whole, and joined here.
        val pieces = clausePieces(text)
        if (pieces.size == 1) return synthesizePiece(text, voiceId)
        val pcms = pieces.map { synthesizePiece(it, voiceId).pcm }
        val joined = ByteArray(pcms.sumOf { it.size })
        var at = 0
        for (pcm in pcms) {
            pcm.copyInto(joined, at)
            at += pcm.size
        }
        return SpeechAudio(joined)
    }

    private suspend fun synthesizePiece(text: String, voiceId: String): SpeechAudio {
        val audio = synthesizeOnce(text, voiceId)
        // An engine can hand back audio that ends mid-word, with none of the
        // silence a finished utterance carries after it. Such a sentence is
        // re-said in two clause halves, whose own endings are joined here.
        if (!endsAbruptly(audio.pcm)) return audio
        val halves = clauseHalves(text) ?: return audio
        val first = synthesizeOnce(halves.first, voiceId)
        val second = synthesizeOnce(halves.second, voiceId)
        val joined = ByteArray(first.pcm.size + second.pcm.size)
        first.pcm.copyInto(joined)
        second.pcm.copyInto(joined, first.pcm.size)
        return SpeechAudio(joined)
    }

    private suspend fun synthesizeOnce(text: String, voiceId: String): SpeechAudio {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return synthesizeTo(text, voiceId, memory = null)
        return try {
            synthesizeTo(text, voiceId, memory = memfd())
        } catch (e: SpeechError) {
            // An engine that refuses a descriptor, or errors saying to it,
            // says the sentence to a file instead; nothing was played.
            synthesizeTo(text, voiceId, memory = null)
        }
    }

    private suspend fun synthesizeTo(text: String, voiceId: String, memory: ParcelFileDescriptor?): SpeechAudio = use { tts ->
        val id = "liseur-${ids.incrementAndGet()}"
        val utterance = Utterance()
        val file = if (memory == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            File.createTempFile("speech", ".wav", context.cacheDir)
        } else {
            null
        }
        pending[id] = utterance
        try {
            queueing.withLock {
                val voice = tts.voices?.firstOrNull { it.name == voiceId } ?: throw SpeechError.InvalidVoice()
                tts.voice = voice
                val requested = if (memory != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    requestToMemory(tts, text, memory, id)
                } else {
                    tts.synthesizeToFile(text, Bundle(), checkNotNull(file), id)
                }
                if (requested != TextToSpeech.SUCCESS) {
                    throw SpeechError.InvalidResponse("engine refused the request")
                }
            }
            utterance.done.await()
            // The WAV written for a finished utterance is the whole of it as
            // the engine made it; the callback chunks are a copy Binder
            // carries, and can drop under load. The chunks stay as the
            // fallback for an engine whose WAV this cannot read.
            val written = writtenPcm(memory, file)
            val pcm = written ?: DeviceVoices.toSpeechPcm(
                utterance.chunks.toByteArray(),
                utterance.sampleRate,
                utterance.encoding,
                utterance.channels,
            ) ?: throw SpeechError.InvalidResponse("unknown audio format ${utterance.encoding}")
            if (pcm.isEmpty()) throw SpeechError.InvalidResponse("no audio")
            SpeechAudio(pcm)
        } finally {
            pending.remove(id)
            memory?.close()
            file?.delete()
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun requestToMemory(tts: TextToSpeech, text: String, memory: ParcelFileDescriptor, id: String): Int =
        tts.synthesizeToFile(text, Bundle(), memory, id)

    /** An in-memory file for one utterance, or null when the platform refuses one. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun memfd(): ParcelFileDescriptor? = try {
        val descriptor = Os.memfd_create("liseur-speech.wav", OsConstants.MFD_CLOEXEC)
        try {
            ParcelFileDescriptor.dup(descriptor)
        } finally {
            Os.close(descriptor)
        }
    } catch (e: Exception) {
        null
    }

    /**
     * The WAV a finished utterance wrote to [memory] or [file], as speech
     * PCM; null when there is nothing readable there, so the callback
     * chunks are used instead.
     */
    private fun writtenPcm(memory: ParcelFileDescriptor?, file: File?): ByteArray? {
        val bytes = try {
            when {
                memory != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> readAll(memory)
                file != null && file.length() > 0 -> file.readBytes()
                else -> return null
            }
        } catch (e: Exception) {
            return null
        }
        if (!WavPcm.isWav(bytes)) return null
        return try {
            WavPcm.toSpeechPcm(bytes)
        } catch (e: Exception) {
            null
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun readAll(memory: ParcelFileDescriptor): ByteArray {
        val descriptor = memory.fileDescriptor
        Os.lseek(descriptor, 0, OsConstants.SEEK_SET)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = Os.read(descriptor, buffer, 0, buffer.size)
            if (read <= 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /**
     * Asks the engine for [voiceId], and waits until it can speak with it.
     * An engine fetches the data of a voice it lacks when it is asked to
     * speak with it, and says nothing of how far along it is; so this asks
     * for one word, which the caller never hears, and waits for it to be
     * spoken or for the voice to be reported installed. False when the
     * engine did not have it in time.
     */
    suspend fun download(voiceId: String): Boolean = use { tts ->
        val voice = tts.voices?.firstOrNull { it.name == voiceId } ?: return@use false
        if (installed(voice)) return@use true
        val id = "liseur-voice-${ids.incrementAndGet()}"
        val utterance = Utterance()
        val file = File.createTempFile("voice", ".wav", context.cacheDir)
        pending[id] = utterance
        try {
            val asked = queueing.withLock {
                tts.voice = voice
                tts.synthesizeToFile(WARM_UP, Bundle(), file, id) == TextToSpeech.SUCCESS
            }
            if (!asked) return@use false
            withTimeoutOrNull(DOWNLOAD_MILLIS) {
                try {
                    utterance.done.await()
                    true
                } catch (_: Exception) {
                    false
                }
            } ?: (tts.voices?.firstOrNull { it.name == voiceId }?.let(::installed) ?: false)
        } finally {
            pending.remove(id)
            file.delete()
        }
    }

    private fun installed(voice: Voice): Boolean =
        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty()

    private fun engineVoices(tts: TextToSpeech): List<EngineVoice> = tts.voices.orEmpty().map { voice ->
        val features = voice.features.orEmpty()
        EngineVoice(
            name = voice.name,
            language = voice.locale.toLanguageTag(),
            needsNetwork = voice.isNetworkConnectionRequired,
            installed = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features,
            quality = voice.quality,
            latency = voice.latency,
            features = features,
        )
    }

    companion object {
        /** Long enough to stay open between sentences and across a short pause. */
        const val IDLE_MILLIS = 60_000L

        /** How long an engine gets to fetch a voice before the download is reported as failed. */
        const val DOWNLOAD_MILLIS = 120_000L

        /** The one word asked for to make an engine fetch a voice; it is written to a file and dropped. */
        const val WARM_UP = "Liseur."
    }
}

/** What the engine says [voice] speaks, normalized; null when its tag is not a language. */
private fun languagesOf(voice: DeviceVoice): Set<String>? = SpeechLanguage.normalize(voice.language)?.let(::setOf)

/**
 * One utterance's audio chunks as the engine's callbacks hand them over,
 * retained without copying so a callback thread only keeps the reference
 * and returns; [toByteArray] joins them, once, after the utterance is
 * done. [add] is false past [SpeechAudio.MAX_PCM_BYTES] × 4 of raw audio,
 * the native rate making up to four times what is played.
 */
internal class AudioChunks(private val maxBytes: Int = SpeechAudio.MAX_PCM_BYTES * 4) {
    private val parts = mutableListOf<ByteArray>()

    var byteCount: Int = 0
        private set

    @Synchronized
    fun add(part: ByteArray): Boolean {
        if (byteCount + part.size > maxBytes) return false
        parts.add(part)
        byteCount += part.size
        return true
    }

    @Synchronized
    fun toByteArray(): ByteArray {
        val joined = ByteArray(byteCount)
        var at = 0
        for (part in parts) {
            part.copyInto(joined, at)
            at += part.size
        }
        return joined
    }
}

/**
 * Whether 16-bit mono [pcm] ends mid-word: under 200 ms of near-silence at
 * its end while the last quarter second is still loud. A finished utterance
 * from a device voice ends with a longer stretch of silence than that.
 */
internal fun endsAbruptly(pcm: ByteArray): Boolean {
    val frames = pcm.size / 2
    if (frames == 0) return false
    fun sample(frame: Int): Int {
        val at = frame * 2
        return pcm[at].toInt() and 0xFF or (pcm[at + 1].toInt() shl 8)
    }
    var trailing = 0
    var at = frames - 1
    while (at >= 0 && sample(at) in -SILENCE..SILENCE) {
        trailing++
        at--
    }
    if (trailing * 1000L >= 200L * SpeechAudio.SAMPLE_RATE) return false
    val window = minOf(frames, SpeechAudio.SAMPLE_RATE / 4)
    var sum = 0.0
    for (frame in frames - window until frames) {
        val value = sample(frame)
        sum += value.toDouble() * value
    }
    return kotlin.math.sqrt(sum / window) > 300.0
}

/** Near-silence in a device voice's PCM, in 16-bit sample units. */
private const val SILENCE = 200

/**
 * [text] cut in two at a clause mark past its first third, the mark staying
 * with the first half; null when the text is too short or has no such mark.
 */
internal fun clauseHalves(text: String): Pair<String, String>? {
    if (text.length < 80) return null
    val lo = (text.length * 0.35).toInt()
    val hi = (text.length * 0.70).toInt()
    for (mark in listOf(';', ':')) {
        val at = text.lastIndexOf(mark, hi)
        if (at >= lo) return halvesAt(text, at)
    }
    val comma = text.lastIndexOf(',', hi)
    if (comma >= lo) return halvesAt(text, comma)
    val space = text.lastIndexOf(' ', text.length / 2)
    if (space > 0) return text.substring(0, space) to text.substring(space + 1).trim()
    return null
}

/** Longest text asked of a device voice in one utterance; longer sentences are said in clause pieces. */
private const val MAX_UNSPLIT_CHARS = 160

/**
 * [text] in pieces of at most [maxChars] each, split repeatedly at clause
 * marks by [clauseHalves]; a text with no mark to split at stays whole.
 */
internal fun clausePieces(text: String, maxChars: Int = MAX_UNSPLIT_CHARS): List<String> {
    if (text.length <= maxChars) return listOf(text)
    val halves = clauseHalves(text) ?: return listOf(text)
    return clausePieces(halves.first, maxChars) + clausePieces(halves.second, maxChars)
}

private fun halvesAt(text: String, mark: Int): Pair<String, String>? {
    val second = text.substring(mark + 1).trim()
    return if (second.isEmpty()) null else text.substring(0, mark + 1) to second
}
