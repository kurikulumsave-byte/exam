package com.example.security

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import com.example.R

class ExamCompletionAudioPlayer(private val context: Context) {

    private var mediaPlayer: MediaPlayer? = null
    private var previousAlarmVolume: Int? = null

    fun playCompletionAudioAtStandardVolume() {
        stopAndRelease()

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audioManager != null) {
            try {
                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
                val standardVol = (maxVol * STANDARD_VOLUME_RATIO).toInt().coerceIn(1, maxVol)
                if (currentVol < standardVol) {
                    previousAlarmVolume = currentVol
                    audioManager.setStreamVolume(AudioManager.STREAM_ALARM, standardVol, 0)
                }
            } catch (_: SecurityException) {
                // Some OEM DND modes restrict programmatic stream volume adjustment;
                // USAGE_ALARM still plays at the system's active alarm level.
            } catch (_: Exception) {
            }
        }

        try {
            val afd = context.resources.openRawResourceFd(R.raw.exam_completed_audio) ?: return
            val player = MediaPlayer()
            mediaPlayer = player

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
            } else {
                @Suppress("DEPRECATION")
                player.setAudioStreamType(AudioManager.STREAM_ALARM)
            }

            player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()

            player.setVolume(1.0f, 1.0f)
            player.setOnCompletionListener {
                stopAndRelease()
            }
            player.setOnErrorListener { _, _, _ ->
                stopAndRelease()
                true
            }
            player.prepare()
            player.start()
        } catch (_: Exception) {
            stopAndRelease()
        }
    }

    fun stopAndRelease() {
        try {
            mediaPlayer?.apply {
                if (isPlaying) {
                    stop()
                }
                release()
            }
        } catch (_: Exception) {
        }
        mediaPlayer = null

        val prevVol = previousAlarmVolume
        previousAlarmVolume = null
        if (prevVol != null) {
            try {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                audioManager?.setStreamVolume(AudioManager.STREAM_ALARM, prevVol, 0)
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val STANDARD_VOLUME_RATIO = 0.75f
    }
}
