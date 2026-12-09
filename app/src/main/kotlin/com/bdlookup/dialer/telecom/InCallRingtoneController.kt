package com.bdlookup.dialer.telecom

import androidx.core.net.toUri
import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

/**
 * Owns ringing because the app declares `IN_CALL_SERVICE_RINGING=true`, which means Telecom does
 * NOT ring for us. Responsibilities that come with that:
 * - respect the ringer mode (normal / vibrate / silent)
 * - respect Do Not Disturb, including its "calls from" exceptions ([shouldRing])
 * - stop on `InCallService.onSilenceRinger()` (power / volume key)
 * - play a short call-waiting tone, not the full ringtone, while another call is active
 */
class InCallRingtoneController(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var isVibrating = false
    private var waitingToneGenerator: ToneGenerator? = null
    private var waitingToneRunnable: Runnable? = null

    /**
     * Whether an incoming call from [handleUri] may ring under the current Do Not Disturb policy.
     * API 33+: the system's own call filter (contacts / starred / repeat-caller rules).
     * Older: evaluate the policy's priority-call senders ourselves (repeat callers not supported).
     */
    fun shouldRing(handleUri: Uri?, isContact: Boolean, isStarred: Boolean): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return true
        val filter = nm.currentInterruptionFilter
        if (filter == NotificationManager.INTERRUPTION_FILTER_ALL ||
            filter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        ) {
            return true
        }
        if (filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
            filter == NotificationManager.INTERRUPTION_FILTER_ALARMS
        ) {
            return false
        }
        // INTERRUPTION_FILTER_PRIORITY
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && handleUri != null) {
            return runCatching { nm.matchesCallFilter(handleUri) }.getOrElse { legacyPriorityAllows(nm, isContact, isStarred) }
        }
        return legacyPriorityAllows(nm, isContact, isStarred)
    }

    private fun legacyPriorityAllows(nm: NotificationManager, isContact: Boolean, isStarred: Boolean): Boolean {
        val policy = runCatching { nm.notificationPolicy }.getOrNull() ?: return false
        val callsAllowed = policy.priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_CALLS != 0
        if (!callsAllowed) return false
        return when (policy.priorityCallSenders) {
            NotificationManager.Policy.PRIORITY_SENDERS_ANY -> true
            NotificationManager.Policy.PRIORITY_SENDERS_CONTACTS -> isContact
            NotificationManager.Policy.PRIORITY_SENDERS_STARRED -> isStarred
            else -> false
        }
    }

    /** Looks up contact / starred status for DND decisions. Local ContactsProvider query only. */
    fun contactStatus(rawNumber: String): Pair<Boolean, Boolean> {
        if (rawNumber.isBlank()) return false to false
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return false to false
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(rawNumber))
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.STARRED), null, null, null)
                ?.use { c -> if (c.moveToFirst()) true to (c.getInt(0) == 1) else false to false }
                ?: (false to false)
        }.getOrDefault(false to false)
    }

    fun startRinging(customUriString: String?) {
        stopRinging()
        val audioManager = context.getSystemService(AudioManager::class.java) ?: return
        when (audioManager.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> return
            AudioManager.RINGER_MODE_NORMAL -> startTone(customUriString)
        }
        // Vibrate in both NORMAL and VIBRATE modes
        startVibration()
    }

    /**
     * A second call is ringing while the user talks: play the network-style call-waiting beep on the
     * voice-call stream (into the earpiece/headset) every few seconds instead of the full ringtone.
     */
    fun startCallWaitingTone() {
        stopRinging()
        val generator = runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 80) }.getOrNull() ?: return
        waitingToneGenerator = generator
        val runnable = object : Runnable {
            override fun run() {
                runCatching { generator.startTone(ToneGenerator.TONE_SUP_CALL_WAITING, 900) }
                mainHandler.postDelayed(this, CALL_WAITING_REPEAT_MS)
            }
        }
        waitingToneRunnable = runnable
        mainHandler.post(runnable)
    }

    fun stopRinging() {
        runCatching {
            mediaPlayer?.apply {
                if (isPlaying) stop()
                reset()
                release()
            }
        }
        mediaPlayer = null

        waitingToneRunnable?.let { mainHandler.removeCallbacks(it) }
        waitingToneRunnable = null
        waitingToneGenerator?.let { gen ->
            runCatching { gen.stopTone() }
            runCatching { gen.release() }
        }
        waitingToneGenerator = null

        if (isVibrating) {
            runCatching { getVibrator()?.cancel() }
            isVibrating = false
        }
    }

    /** Brief single haptic pulse (~40ms) to confirm call pickup/connect. */
    fun vibrateOnCallAnswered() {
        val vibrator = getVibrator() ?: return
        if (!vibrator.hasVibrator()) return
        runCatching { vibrator.vibrate(VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    /** Subtle distinct double-tick (~30ms + pause + 40ms) to confirm call ended. */
    fun vibrateOnCallEnded() {
        val vibrator = getVibrator() ?: return
        if (!vibrator.hasVibrator()) return
        runCatching { vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0L, 32L, 45L, 40L), -1)) }
    }

    private fun startTone(customUriString: String?) {
        val targetUri = customUriString?.takeIf { it.isNotBlank() }?.let { runCatching { it.toUri() }.getOrNull() }
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val started = startMediaPlayer(targetUri, attrs)
        if (!started && customUriString != null) {
            val fallback = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            if (fallback != null) startMediaPlayer(fallback, attrs)
        }
    }

    private fun startMediaPlayer(uri: Uri, attrs: AudioAttributes): Boolean {
        return runCatching {
            val player = MediaPlayer().apply {
                setAudioAttributes(attrs)
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
            mediaPlayer = player
            true
        }.getOrDefault(false)
    }

    private fun startVibration() {
        val vibrator = getVibrator() ?: return
        if (!vibrator.hasVibrator()) return
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 750, 900), 0)
        runCatching {
            vibrator.vibrate(effect)
            isVibrating = true
        }
    }

    @Suppress("DEPRECATION")
    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        }
    }

    private companion object {
        const val CALL_WAITING_REPEAT_MS = 4_000L
    }
}
