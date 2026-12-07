package com.chmouel.liseur.tts

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.ReaderTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** What a speech service may ask of the session in progress when its settings change. */
internal interface SessionControl {
    /** Ends the session: it reads with something that is gone, such as a key. */
    fun stop()

    /** Has the session read on in the voice now saved for its language, from the start of the sentence. */
    suspend fun switchVoice()

    /** The language the session in progress reads in, when it reads with [service]; null otherwise. */
    fun sessionLanguage(service: SpeechService): String?
}

/**
 * One speech service reading aloud can use: what it needs set up, the
 * voice it reads in, and its part of the Read aloud screen and the player.
 * A build offers the services its factory passes to [SpeechReadAloud].
 */
internal interface SpeechService {
    /** Stored as the reader's choice; never changes once released. */
    val id: String

    @get:StringRes
    val label: Int

    /** One line on what it is and where the text goes, under [label] in the picker. */
    @get:StringRes
    val summary: Int

    /** Shown before [label] in the picker, to tell the services apart at a glance. */
    val icon: ImageVector

    /**
     * Whether read aloud may put its own silence between sentences with
     * this service. Only a voice that can be asked one sentence at a time
     * can ([SessionVoice.breaks]).
     */
    val supportsBreaks: Boolean get() = false

    /** Whether it can read with what is saved. */
    val configured: Flow<Boolean>

    /** The voice it reads in, as the settings row names it; blank for none. */
    @Composable
    fun voiceName(): String

    /**
     * Whose address or key on the Services page it reads with, as
     * [com.chmouel.liseur.providers.ServerConnections] names them; null
     * for none.
     */
    fun owner(s: AppSettings): String? = null

    /** What names it in a notice instead of [label], such as a server's host; null for the label. */
    fun noticeName(s: AppSettings): String? = null

    /** Its voice, or its [voice] of that name instead; null when it is not set up. */
    suspend fun voice(s: AppSettings, voice: String? = null): SessionVoice?

    val supportsNarrationDirection: Boolean get() = false

    fun supportsContext(s: AppSettings): Boolean = false

    suspend fun directedVoice(s: AppSettings, voice: String? = null, direction: String = ""): SessionVoice? = voice(s, voice)

    /**
     * The voices it can read with now, with the languages each speaks when
     * known; null when it is not set up. Asking may reach the service.
     */
    suspend fun catalogue(s: AppSettings): VoiceCatalogue?

    /**
     * Saves [voice] as its voice and, with a [language], as the one for
     * that language, in one write; nothing is written, and false returned,
     * once [scope] is no longer what it reads with.
     */
    suspend fun remember(scope: VoiceScope, language: String?, voice: String): Boolean

    /** [voice] as the reader knows it, without its language. */
    @Composable
    fun voiceLabel(voice: String): String

    /**
     * [voice]'s second line, under its name: what kind of voice it is, or
     * that the device still has to download it; blank when it has nothing
     * to add.
     */
    @Composable
    fun voiceDetail(voice: String): String = ""

    /**
     * How early [voice] belongs among the voices of one language in a
     * list, lowest first; 0 for a service whose list is already in order.
     */
    fun voiceRank(voice: String): Int = 0

    /**
     * Whether read aloud still has to download [voice] before it can read
     * with it, which only its Settings can start.
     */
    fun needsDownload(voice: String): Boolean = false

    /**
     * Fetches [voice] so it can read without a network, for a service whose
     * voices are downloaded; false when the service has nothing to fetch.
     */
    suspend fun download(voice: String): Boolean = false

    /** The voice such a service is fetching now, for a row that shows it waiting; nothing for one that fetches none. */
    val fetching: Flow<String?> get() = emptyFlow()

    /** What it reads with, under the voice in the player: its name, with its server and model when it has them. */
    @Composable
    fun sourceLabel(): String = stringResource(label)

    /** Permission needed to reach this service, shown in the reader. */
    @Composable
    fun AccessPrompt(theme: ReaderTheme) = Unit

    /** Its rows on the Read aloud screen; [onManageServices] opens the Services page where keys and servers are set up. */
    @Composable
    fun SettingsRows(feature: SpeechReadAloud, onManageServices: () -> Unit)
}
