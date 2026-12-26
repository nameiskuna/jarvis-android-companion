package com.jarvis.companion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.util.Log

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

import java.io.File
import java.io.FileOutputStream

import kotlin.concurrent.thread

class WakeWordService : Service() {

    companion object {
        private const val TAG = "JARVIS_WAKE"
        private const val CHANNEL_ID = "jarvis_wake_channel"
        private const val NOTIFICATION_ID = 1001
        private const val SAMPLE_RATE = 16000

        private const val MODEL_DIR =
            "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"

        private val MODEL_FILES = arrayOf(
            "tokens.txt",
            "bpe.model",
            "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
            "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "keywords.txt"
        )
    }

    @Volatile
    private var isRunning = false

    private var audioRecord: AudioRecord? = null

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        if (isRunning) {
            return START_NOT_STICKY
        }

        startForeground(
            NOTIFICATION_ID,
            createNotification("Starting JARVIS...")
        )

        isRunning = true

        thread(
            start = true,
            name = "JarvisWakeDetection"
        ) {
            runDetection()
        }

        return START_NOT_STICKY
    }

    private fun copyModelAssets(): String {

        val directory = File(filesDir, MODEL_DIR)

        if (!directory.exists()) {
            directory.mkdirs()
        }

        for (name in MODEL_FILES) {

            val outputFile = File(directory, name)

            if (!outputFile.exists() || outputFile.length() == 0L) {

                assets.open("$MODEL_DIR/$name").use { input ->

                    FileOutputStream(outputFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }

        return directory.absolutePath
    }

    private fun runDetection() {

        var spotterForCleanup: KeywordSpotter? = null
        var streamForCleanup: OnlineStream? = null

        try {

            if (
                checkSelfPermission(
                    android.Manifest.permission.RECORD_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                Log.e(TAG, "Microphone permission missing")
                stopSelf()
                return
            }

            Log.i(TAG, "Loading JARVIS model")

            val modelPath = copyModelAssets()

            val transducer =
                OnlineTransducerModelConfig.builder()
                    .setEncoder(
                        "$modelPath/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
                    )
                    .setDecoder(
                        "$modelPath/decoder-epoch-12-avg-2-chunk-16-left-64.onnx"
                    )
                    .setJoiner(
                        "$modelPath/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
                    )
                    .build()

            val modelConfig =
                OnlineModelConfig.builder()
                    .setTransducer(transducer)
                    .setTokens("$modelPath/tokens.txt")
                    .setNumThreads(2)
                    .setProvider("cpu")
                    .setModelType("zipformer2")
                    .build()

            val featureConfig =
                FeatureConfig.builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setFeatureDim(80)
                    .setDither(0.0f)
                    .build()

            val config =
                KeywordSpotterConfig.builder()
                    .setFeatureConfig(featureConfig)
                    .setOnlineModelConfig(modelConfig)
                    .setKeywordsFile("$modelPath/keywords.txt")
                    .setKeywordsScore(3.0f)
                    .setKeywordsThreshold(0.1f)
                    .build()

            val activeSpotter = KeywordSpotter(config)
            spotterForCleanup = activeSpotter

            val activeStream = activeSpotter.createStream()
            streamForCleanup = activeStream

            Log.i(TAG, "Sherpa model loaded")

            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )

            if (minBuffer <= 0) {
                throw IllegalStateException(
                    "Invalid microphone buffer"
                )
            }

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuffer * 2
            )

            audioRecord = recorder

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                throw IllegalStateException(
                    "Microphone initialization failed"
                )
            }

            recorder.startRecording()

            updateNotification("Listening for Hey JARVIS")

            Log.i(TAG, "Wake-word detection started")

            val buffer = ShortArray(1600)

            while (isRunning) {

                val count = recorder.read(
                    buffer,
                    0,
                    buffer.size
                )

                if (count > 0) {

                    val samples = FloatArray(count) {
                        buffer[it] / 32768.0f
                    }

                    activeStream.acceptWaveform(
                        samples,
                        SAMPLE_RATE
                    )

                    while (activeSpotter.isReady(activeStream)) {

                        activeSpotter.decode(activeStream)

                        val result =
                            activeSpotter.getResult(activeStream)

                        if (result.keyword.isNotBlank()) {

                            Log.i(
                                TAG,
                                "WAKE WORD DETECTED: ${result.keyword}"
                            )

                            activeSpotter.reset(activeStream)

                            updateNotification(
                                "Hey JARVIS detected"
                            )
                        }
                    }
                }
            }

        } catch (e: Exception) {

            Log.e(TAG, "Wake detection error", e)

        } finally {

            isRunning = false

            try {
                audioRecord?.let {

                    if (
                        it.recordingState ==
                        AudioRecord.RECORDSTATE_RECORDING
                    ) {
                        it.stop()
                    }

                    it.release()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Audio cleanup error", e)
            }

            audioRecord = null

            try {
                streamForCleanup?.release()
                spotterForCleanup?.release()
            } catch (e: Exception) {
                Log.e(TAG, "Sherpa cleanup error", e)
            }

            Log.i(TAG, "Wake detection stopped")
        }
    }

    private fun createNotificationChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            val channel = NotificationChannel(
                CHANNEL_ID,
                "JARVIS Wake Detection",
                NotificationManager.IMPORTANCE_LOW
            )

            val manager =
                getSystemService(NotificationManager::class.java)

            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(
        message: String
    ): Notification {

        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("J.A.R.V.I.S")
            .setContentText(message)
            .setSmallIcon(
                android.R.drawable.ic_btn_speak_now
            )
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(
        message: String
    ) {

        val manager =
            getSystemService(NotificationManager::class.java)

        manager.notify(
            NOTIFICATION_ID,
            createNotification(message)
        )
    }

    override fun onDestroy() {

        isRunning = false

        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }

        super.onDestroy()

        Log.i(TAG, "JARVIS service destroyed")
    }
}
