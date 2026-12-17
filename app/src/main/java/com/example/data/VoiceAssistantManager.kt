package com.example.data

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

class VoiceAssistantManager(context: Context) {
    private val appContext = context.applicationContext

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    val isRecognitionAvailable: Boolean
        get() = runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

    init {
        initTts()
    }

    private fun initTts() {
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                ttsReady = (status == TextToSpeech.SUCCESS)
                if (ttsReady) {
                    tts?.setLanguage(Locale.FRENCH)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            _isSpeaking.value = true
                        }

                        override fun onDone(utteranceId: String?) {
                            _isSpeaking.value = false
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            _isSpeaking.value = false
                        }
                    })
                }
            }
        }
    }

    fun clearError() {
        _voiceError.value = null
    }

    fun startListening(
        languageTag: String = "fr-FR",
        onFinalResult: (String) -> Unit
    ) {
        _voiceError.value = null
        if (!isRecognitionAvailable) {
            _voiceError.value = "La reconnaissance vocale n'est pas disponible sur cet appareil."
            return
        }

        stopSpeaking()
        stopListening()

        runCatching {
            val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _isListening.value = true
                    _partialTranscript.value = ""
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    _isListening.value = false
                }

                override fun onError(error: Int) {
                    _isListening.value = false
                    _voiceError.value = mapSpeechError(error)
                }

                override fun onResults(results: Bundle?) {
                    _isListening.value = false
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                        .trim()
                    if (text.isNotBlank()) {
                        _partialTranscript.value = text
                        onFinalResult(text)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (partial.isNotBlank()) {
                        _partialTranscript.value = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer.startListening(intent)
        }.onFailure {
            _isListening.value = false
            _voiceError.value = it.localizedMessage ?: "Erreur lors du démarrage du micro."
        }
    }

    fun stopListening() {
        _isListening.value = false
        runCatching {
            speechRecognizer?.stopListening()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
    }

    fun speak(text: String, languageCode: String = "fr") {
        val clean = cleanForSpeech(text)
        if (clean.isBlank()) return
        if (!ttsReady) {
            _voiceError.value = "Synthèse vocale en cours d'initialisation..."
            return
        }
        val locale = when (languageCode.lowercase()) {
            "en" -> Locale.US
            "es" -> Locale("es", "ES")
            "de" -> Locale.GERMAN
            "ar" -> Locale("ar")
            else -> Locale.FRENCH
        }
        tts?.setLanguage(locale)
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "yafatou_${System.currentTimeMillis()}")
    }

    fun stopSpeaking() {
        _isSpeaking.value = false
        runCatching { tts?.stop() }
    }

    fun release() {
        stopListening()
        stopSpeaking()
        runCatching { tts?.shutdown() }
        tts = null
    }

    private fun cleanForSpeech(markdown: String): String {
        return markdown
            .replace(Regex("```[\\s\\S]*?```"), " bloc de code ")
            .replace(Regex("[#*_`>]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(3800)
    }

    private fun mapSpeechError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Erreur audio du microphone."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Permission microphone requise."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Erreur réseau pour la dictée vocale."
        SpeechRecognizer.ERROR_NO_MATCH -> "Aucune parole reconnue. Réessayez."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Aucune voix détectée."
        else -> "Reconnaissance vocale interrompue (code $code)."
    }
}
