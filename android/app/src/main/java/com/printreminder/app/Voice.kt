package com.printreminder.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Speech to text, on the phone itself when it supports that, else with its normal speech service. */
class Voice(private val context: Context, private val onText: (String, Boolean) -> Unit, private val onStop: (String?) -> Unit) : RecognitionListener {
    private var recognizer: SpeechRecognizer? = null

    fun start() {
        stop()
        if (!SpeechRecognizer.isRecognitionAvailable(context) && !SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
            return onStop("This phone has no speech recognition. Type your note instead.")
        listen(SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
    }

    private var local = false

    private fun listen(onDevice: Boolean) {
        local = onDevice
        recognizer = (if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)).also {
            it.setRecognitionListener(this)
            it.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        }
    }

    fun stop() { recognizer?.destroy(); recognizer = null }

    private fun text(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    override fun onPartialResults(b: Bundle?) { text(b).let { if (it.isNotEmpty()) onText(it, false) } }
    override fun onResults(b: Bundle?) { stop(); onStop(null); text(b).let { if (it.isNotEmpty()) onText(it, true) } }
    override fun onError(error: Int) {
        stop()
        // Anything but silence or a missing permission can be a gap in the on-device recognizer, such as no language pack.
        val final = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
        if (local && !final && SpeechRecognizer.isRecognitionAvailable(context)) return listen(false)
        onStop(when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't hear anything."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow the microphone to use voice."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs a connection right now."
            else -> "Voice input stopped. Try again."
        })
    }
    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rms: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(type: Int, params: Bundle?) {}
}
