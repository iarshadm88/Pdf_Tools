package com.yourname.pdftoolkit.ui.viewer

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.BreakIterator
import java.util.Locale

/** The words of a page, in pieces a voice can say in one go. */
internal object Speech {
    /** Voices refuse more than 4000 letters at once. */
    private const val LONGEST = 1500

    fun sentences(text: String): List<String> {
        val flowing = text.replace(Regex("\\s+"), " ")
            // A word that was divided at the end of a line
            .replace(Regex("(\\p{L})[-\u00AD] (\\p{Ll})"), "$1$2")
            .trim()
        if (flowing.none { it.isLetterOrDigit() }) return emptyList()
        val found = mutableListOf<String>()
        val breaks = BreakIterator.getSentenceInstance(Locale.ENGLISH).apply { setText(flowing) }
        var start = breaks.first()
        var end = breaks.next()
        while (end != BreakIterator.DONE) {
            var rest = flowing.substring(start, end).trim()
            while (rest.length > LONGEST) {
                val cut = rest.lastIndexOf(' ', LONGEST).takeIf { it > 0 } ?: LONGEST
                found += rest.substring(0, cut)
                rest = rest.substring(cut).trim()
            }
            if (rest.any { it.isLetterOrDigit() }) found += rest
            start = end
            end = breaks.next()
        }
        return found
    }

    /** Mostly written in Latin letters, so an English voice can read it. */
    fun isLatin(text: String): Boolean {
        val letters = text.filter { it.isLetter() }.take(400)
        return letters.isEmpty() || letters.count { it.code < 0x250 } * 2 >= letters.length
    }
}

/**
 * Reads the PDF aloud with the phone's own voice.
 *
 * Folix hands the words to the voice the phone has set up. Where there is a choice, one that works
 * without the internet is taken.
 */
internal class ReadAloud(
    context: Context,
    private val scope: CoroutineScope,
    private val pageCount: () -> Int,
    private val textOf: suspend (Int) -> String,
    /** Reading has reached a page, from 0. */
    private val onPage: (Int) -> Unit,
    private val onEnd: (End) -> Unit
) {
    enum class State { OFF, PREPARING, READING, PAUSED }
    enum class End { FINISHED, NO_TEXT, NO_VOICE }

    private val app = context.applicationContext
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var voice: TextToSpeech? = null
    private var job: Job? = null
    private var page = 0
    private var sentence = 0
    private var count = 0
    /** What is being said now. The end of something older must not count for it. */
    @Volatile private var saying: Pair<String, CompletableDeferred<Unit>>? = null

    var state by mutableStateOf(State.OFF)
        private set
    var speed by mutableFloatStateOf(1f)
        private set

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
        // A call, or music in another app
        .setOnAudioFocusChangeListener { if (it < 0) scope.launch { pause() } }.build()

    fun start(from: Int) {
        page = from
        sentence = 0
        read()
    }

    fun pause() {
        if (state != State.READING && state != State.PREPARING) return
        hush()
        state = State.PAUSED
    }

    fun resume() { if (state == State.PAUSED) read() }

    fun turn(by: Int) {
        val target = page + by
        if (state == State.OFF || target !in 0 until pageCount()) return
        page = target
        sentence = 0
        onPage(target)
        if (state != State.PAUSED) read()
    }

    fun nextSpeed() {
        speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.size]
        // Heard at once, from the start of the sentence.
        if (state == State.READING) read()
    }

    fun stop() {
        hush()
        state = State.OFF
        voice?.shutdown()
        voice = null
    }

    private fun hush() {
        job?.cancel()
        job = null
        voice?.stop()
        audio.abandonAudioFocusRequest(focus)
    }

    private fun read() {
        hush()
        state = State.PREPARING
        job = scope.launch {
            val speaker = voice ?: prepare()
            if (speaker == null) {
                end(End.NO_VOICE)
                return@launch
            }
            voice = speaker
            speaker.setSpeechRate(speed)
            audio.requestAudioFocus(focus)
            var blank = 0
            var spoke = false
            while (page < pageCount()) {
                val text = textOf(page)
                val sentences = Speech.sentences(text)
                if (sentences.isEmpty()) {
                    // A scan can have hundreds of pages, and none of them has words.
                    if (++blank >= BLANK_PAGES) break
                } else {
                    blank = 0
                    chooseVoice(speaker, text)
                    if (spoke || sentence == 0) onPage(page)
                    state = State.READING
                    while (sentence < sentences.size) {
                        if (!say(speaker, sentences[sentence])) {
                            end(End.NO_VOICE)
                            return@launch
                        }
                        spoke = true
                        sentence++
                    }
                }
                page++
                sentence = 0
            }
            end(if (spoke) End.FINISHED else End.NO_TEXT)
        }
    }

    private fun end(how: End) {
        // The job that calls this is over, so it must not cancel itself before telling.
        job = null
        voice?.shutdown()
        voice = null
        audio.abandonAudioFocusRequest(focus)
        state = State.OFF
        onEnd(how)
    }

    private suspend fun prepare(): TextToSpeech? {
        val ready = CompletableDeferred<Int>()
        val speaker = TextToSpeech(app) { ready.complete(it) }
        val status = try {
            withTimeoutOrNull(8000) { ready.await() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            speaker.shutdown()
            throw e
        }
        if (status != TextToSpeech.SUCCESS) {
            speaker.shutdown()
            return null
        }
        speaker.setAudioAttributes(attributes)
        fun over(id: String?) { saying?.let { (now, done) -> if (now == id) done.complete(Unit) } }
        speaker.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = over(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = over(utteranceId)
            override fun onError(utteranceId: String?, errorCode: Int) = over(utteranceId)
        })
        return speaker
    }

    /** False when the voice does not take the words at all. */
    private suspend fun say(speaker: TextToSpeech, words: String): Boolean {
        val done = CompletableDeferred<Unit>()
        val id = "folix-${++count}"
        saying = id to done
        if (speaker.speak(words, TextToSpeech.QUEUE_FLUSH, Bundle(), id) != TextToSpeech.SUCCESS) return false
        done.await()
        return true
    }

    private fun chooseVoice(speaker: TextToSpeech, text: String) = try {
        val home = Locale.getDefault()
        val language = if (Speech.isLatin(text) && home.language != "en") Locale.ENGLISH else home
        if (speaker.voice?.locale?.language != language.language) speaker.language = language
        val now = speaker.voice
        if (now != null && now.isNetworkConnectionRequired) speaker.voices
            ?.filter { it.locale.language == now.locale.language && !it.isNetworkConnectionRequired && "notInstalled" !in it.features }
            ?.maxByOrNull { (if (it.locale == now.locale) 1000 else 0) + it.quality }
            ?.let { speaker.voice = it }
        Unit
    } catch (e: Exception) {
        // Some voices do not say what they can do. Then the phone's choice stays.
        Log.w("ReadAloud", "Voice kept: ${e.javaClass.simpleName}")
        Unit
    }

    companion object {
        val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)
        private const val BLANK_PAGES = 25
    }
}

/** Takes the place of the main actions while the PDF is read aloud. */
@Composable
internal fun ReadAloudBar(reader: ReadAloud, page: Int, pageCount: Int, onStop: () -> Unit) = FloatingSurface(
    Modifier.padding(horizontal = 12.dp, vertical = 12.dp).widthIn(max = 520.dp).fillMaxWidth(), RoundedCornerShape(30.dp)
) {
    val paused = reader.state == ReadAloud.State.PAUSED
    Row(Modifier.padding(8.dp).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        val speed = if (reader.speed % 1f == 0f) "${reader.speed.toInt()}×" else "${reader.speed}×"
        val label = stringResource(R.string.viewer_read_speed, speed)
        Box(
            Modifier.size(56.dp).clip(CircleShape).clickable(role = Role.Button) { reader.nextSpeed() }
                .semantics { contentDescription = label },
            Alignment.Center
        ) { Text(speed, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Visible) }
        LightboxIconButton(LightboxIcons.Previous, stringResource(R.string.viewer_read_previous), { reader.turn(-1) }, enabled = page > 1)
        val action = stringResource(if (paused) R.string.viewer_read_resume else R.string.viewer_read_pause)
        Box(
            Modifier.size(60.dp).clip(CircleShape).background(Lightbox.colors.accent)
                .clickable(role = Role.Button) { if (paused) reader.resume() else reader.pause() }
                .semantics { contentDescription = action },
            Alignment.Center
        ) {
            if (reader.state == ReadAloud.State.PREPARING) CircularProgressIndicator(
                Modifier.size(24.dp), color = Lightbox.colors.onAccent, strokeWidth = 2.dp
            ) else Icon(if (paused) LightboxIcons.Play else LightboxIcons.Pause, null, tint = Lightbox.colors.onAccent)
        }
        LightboxIconButton(LightboxIcons.Next, stringResource(R.string.viewer_read_next), { reader.turn(1) }, enabled = page < pageCount)
        LightboxIconButton(LightboxIcons.Close, stringResource(R.string.viewer_read_stop), onStop, Modifier.size(56.dp))
    }
}
