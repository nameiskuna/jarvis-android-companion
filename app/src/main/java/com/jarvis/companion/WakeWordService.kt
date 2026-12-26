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

import kotlin.concurrent.thread

class WakeWordService : Service() {

    companion object {
        private const val TAG = "JARVIS_WAKE"
        private const val CHANNEL_ID = "jarvis_wake_channel"
        private const val NOTIFICATION_ID = 1001

        private const val SAMPLE_RATE = 16000

        private const val MODEL_DIR =
            "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"
    }

    @Volatile
    private var isRunning = false

    private var audioRecord: AudioRecord? = null
    private var detectionThread: Thread? = null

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
            createNotification("Listening for Hey JARVIS")
        )

        isRunning = true

        detectionThread = thread(
            start = true,
            name = "JarvisWakeDetection"
        ) {
            runDetection()
        }

        return START_NOT_STICKY
    }

    private fun runDetection() {

        var spotterForCleanup: KeywordSpotter? = null
        var streamForCleanup: OnlineStream? = null

        try {

            val modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "$MODEL_DIR/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                    decoder = "$MODEL_DIR/decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
                    joiner = "$MODEL_DIR/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
                ),
                tokens = "$MODEL_DIR/tokens.txt",
                numThreads = 2,
                provider = "cpu",
                modelType = "zipformer2"
            )

            val config = KeywordSpotterConfig(
                featConfig = FeatureConfig(
                    SAMPLE_RATE,
                    80,
                    0.0f
                ),
                modelConfig = modelConfig,
                keywordsFile = "$MODEL_DIR/keywords.txt",
                keywordsScore = 3.0f,
                keywordsThreshold = 0.1f
            )

            // Positional arguments for library compatibility
            val spotter = KeywordSpotter(assets, config)
            spotterForCleanup = spotter

            val stream = spotter.createStream()
            streamForCleanup = stream

            Log.i(TAG, "Sherpa model loaded successfully")

            if (
                checkSelfPermission(
                    android.Manifest.permission.RECORD_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                Log.e(TAG, "Microphone permission not granted")
                stopSelf()
                return
            }

            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )

            if (minBuffer <= 0) {
                Log.e(TAG, "Invalid microphone buffer size")
                stopSelf()
                return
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
                Log.e(TAG, "Microphone initialization failed")
                stopSelf()
                return
            }

            recorder.startRecording()

            Log.i(TAG, "JARVIS wake detection started")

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

                    stream.acceptWaveform(
                        samples,
                        SAMPLE_RATE
                    )

                    while (spotter.isReady(stream)) {

                        spotter.decode(stream)

                        val result = spotter.getResult(stream)

                        if (result.keyword.isNotBlank()) {

                            Log.i(
                                TAG,
                                "WAKE WORD DETECTED: ${result.keyword}"
                            )

                            spotter.reset(stream)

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
                Log.e(TAG, "Microphone cleanup error", e)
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

    private fun createNotification(message: String): Notification {

        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("J.A.R.V.I.S")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(message: String) {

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
