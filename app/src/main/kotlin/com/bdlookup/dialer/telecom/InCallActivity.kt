package com.bdlookup.dialer.telecom

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.telecom.Call
import android.telecom.CallAudioState
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.SwapCalls
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bdlookup.dialer.BDDialerApp
import com.bdlookup.dialer.MainActivity
import com.bdlookup.dialer.R
import com.bdlookup.dialer.domain.BdOperator
import com.bdlookup.dialer.domain.CallerIdentity
import com.bdlookup.dialer.domain.LookupSource
import com.bdlookup.dialer.domain.PhoneFormat
import com.bdlookup.dialer.domain.ThemeMode
import com.bdlookup.dialer.domain.TrustLevel
import com.bdlookup.dialer.ui.components.BlurredPhotoBackdrop
import com.bdlookup.dialer.ui.components.ContactAvatar
import com.bdlookup.dialer.ui.components.InfoChip
import com.bdlookup.dialer.ui.components.OperatorAura
import com.bdlookup.dialer.ui.theme.BDDialerProTheme
import com.bdlookup.dialer.ui.theme.BdEndRed
import com.bdlookup.dialer.ui.theme.BdMotion
import com.bdlookup.dialer.ui.theme.LocalBdPalette
import com.bdlookup.dialer.ui.theme.LocalReduceMotion
import com.bdlookup.dialer.ui.theme.Spacing
import com.bdlookup.dialer.ui.theme.callTimer
import com.bdlookup.dialer.ui.theme.callerName
import com.bdlookup.dialer.ui.theme.darkGlass
import com.bdlookup.dialer.ui.theme.glass
import com.bdlookup.dialer.ui.theme.numberMedium
import kotlinx.coroutines.delay

class InCallActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // android:showWhenLocked / turnScreenOn only exist from API 27; Android 8.0 needs the window flags.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        enableEdgeToEdge()
        handleActionIntent(intent)
        val prefs = (application as? BDDialerApp)?.container?.preferences
        val themeFlow = prefs?.themeMode
        setContent {
            val themeMode = if (themeFlow != null) {
                themeFlow.collectAsStateWithLifecycle().value
            } else {
                ThemeMode.NIGHT
            }
            val rejectTemplates = if (prefs != null) {
                prefs.rejectSmsTemplates.collectAsStateWithLifecycle().value
            } else {
                listOf("I'll call you right back.", "আমি এখন ব্যস্ত আছি, একটু পর কল দিচ্ছি।")
            }
            val notesMap = if (prefs != null) {
                prefs.callNotes.collectAsStateWithLifecycle().value
            } else {
                emptyMap()
            }
            val dynamicColor = prefs?.dynamicColorEnabled?.collectAsStateWithLifecycle()?.value ?: false
            BDDialerProTheme(themeMode = themeMode, dynamicColor = dynamicColor) {
                val state by CallManager.activeCallState.collectAsStateWithLifecycle()
                LaunchedEffect(state) {
                    if (state == null || state?.state == Call.STATE_DISCONNECTED) {
                        finish()
                    }
                }
                state?.let { callState ->
                    val noteKey = callState.normalizedNumber ?: BdOperator.stripToDigits(callState.number)
                    InCallScreen(
                        state = callState,
                        rejectSmsTemplates = rejectTemplates,
                        savedNote = notesMap[noteKey].orEmpty(),
                        onSaveNote = { note ->
                            if (noteKey.isNotBlank()) prefs?.saveCallNote(noteKey, note)
                        },
                        isDeviceLocked = { getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true },
                        onAnswer = { CallManager.answer() },
                        onEnd = { CallManager.rejectOrDisconnect() },
                        onSilenceRinger = { CallManager.silenceRinger() },
                        onRejectWithSms = { msg -> CallManager.rejectWithSms(msg) },
                        onToggleMute = { CallManager.toggleMute() },
                        onToggleSpeaker = { CallManager.toggleSpeaker() },
                        onSelectBluetooth = { CallManager.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH) },
                        onToggleHold = { CallManager.toggleHold() },
                        onSwapCalls = { CallManager.swapCalls() },
                        onMergeCalls = { CallManager.mergeCalls() },
                        onDtmfDown = { CallManager.startDtmf(it) },
                        onDtmfUp = { CallManager.stopDtmf() },
                        onSetAudioRoute = { route -> CallManager.setAudioRoute(route) },
                        onAddCall = {
                            // Opens the app's own keypad; Telecom puts the current call on hold when the new one dials.
                            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        },
                        onRemind = { minutes ->
                            val name = callState.identity?.name ?: callState.number
                            CallReminderReceiver.scheduleReminder(this, callState.number, name, minutes)
                            Toast.makeText(this, "Reminder set for ~$minutes min", Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleActionIntent(intent)
    }

    /** "Answer" from the notification arrives here as an activity intent (no trampoline). */
    private fun handleActionIntent(intent: Intent?) {
        if (intent?.action == ACTION_ANSWER) {
            CallManager.answer()
            intent.action = ACTION_SHOW
        }
    }

    override fun onResume() {
        super.onResume()
        CallManager.refreshSilentNotificationIfVisible()
    }

    // The proximity (screen-off at the ear) wake lock is owned by DialerInCallService, which
    // lives exactly as long as the call; tying it to this activity's lifecycle made it unreliable.

    companion object {
        const val ACTION_SHOW = "com.bdlookup.dialer.action.SHOW_CALL"
        const val ACTION_ANSWER = "com.bdlookup.dialer.action.ANSWER_CALL"
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (CallManager.activeCallState.value?.state == Call.STATE_RINGING) {
                CallManager.silenceRinger()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}

const val END_CALL_TAG = "end_call_pill"
const val CALL_CONTROLS_TAG = "call_controls_grid"

private val OnDark = Color.White
private val OnDarkMuted = Color.White.copy(alpha = 0.72f)

/** mm:ss, or h:mm:ss after an hour. */
internal fun formatCallTimer(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

/**
 * "The Moment": incoming and in-call screen. Always immersive (dark backdrop in every theme):
 * the caller's photo blurred full-bleed, or an operator-coloured aura (red for likely spam) that
 * pulses while ringing. Glass controls sit at the bottom in the thumb zone.
 */
@Suppress("DEPRECATION")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InCallScreen(
    state: ActiveCallUiState,
    rejectSmsTemplates: List<String> = listOf(
        "I'll call you right back.",
        "আমি এখন ব্যস্ত আছি, একটু পর কল দিচ্ছি।",
    ),
    savedNote: String = "",
    onSaveNote: (String) -> Unit = {},
    isDeviceLocked: () -> Boolean = { false },
    onAnswer: () -> Unit,
    onEnd: () -> Unit,
    onSilenceRinger: () -> Unit,
    onRejectWithSms: (String) -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onSelectBluetooth: () -> Unit,
    onToggleHold: () -> Unit,
    onSwapCalls: () -> Unit,
    onMergeCalls: () -> Unit,
    onDtmfDown: (Char) -> Unit,
    onDtmfUp: () -> Unit,
    onSetAudioRoute: (Int) -> Unit = {},
    onAddCall: () -> Unit = {},
    onRemind: (minutes: Int) -> Unit = {},
) {
    val palette = LocalBdPalette.current
    var showDtmfPad by remember { mutableStateOf(false) }
    var showQuickSms by remember { mutableStateOf(false) }
    var showAudioSheet by remember { mutableStateOf(false) }
    // Saveable: a rotation or process restart mid-call keeps the editor and its draft.
    var showNoteEditor by rememberSaveable { mutableStateOf(false) }
    var noteLockedMode by rememberSaveable { mutableStateOf(false) }
    var noteDraft by rememberSaveable { mutableStateOf("") }
    var undoPreviousNote by rememberSaveable { mutableStateOf<String?>(null) }
    var elapsedSec by remember { mutableLongStateOf(0L) }

    val ringing = state.state == Call.STATE_RINGING

    // M-1: a (second) call starts ringing → close the editor so the swipe slider is visible.
    // The draft is kept and reappears if the user opens Note again.
    LaunchedEffect(state.state) {
        if (ringing) {
            showNoteEditor = false
            showAudioSheet = false
        }
    }
    LaunchedEffect(undoPreviousNote) {
        if (undoPreviousNote != null) {
            delay(5_000L)
            undoPreviousNote = null
        }
    }

    if (showNoteEditor) {
        // Drawn in place of the call controls (no Dialog window, no keyguard dismissal), so it can
        // never interact with the lock screen or put the End Call button under the user's finger.
        InCallNoteEditor(
            lockedMode = noteLockedMode,
            draft = noteDraft,
            onDraftChange = { noteDraft = it },
            onSave = {
                val text = noteDraft.trim()
                if (noteLockedMode) {
                    // Locked: append without ever revealing the existing note; offer a 5 s undo.
                    if (text.isNotEmpty()) {
                        undoPreviousNote = savedNote
                        onSaveNote(if (savedNote.isBlank()) text else savedNote + "\n" + text)
                    }
                } else {
                    onSaveNote(text)
                }
                noteDraft = ""
                showNoteEditor = false
            },
            onCancel = { showNoteEditor = false },
        )
        return
    }

    LaunchedEffect(state.state, state.connectTimeMillis) {
        while (state.state == Call.STATE_ACTIVE && state.connectTimeMillis > 0L) {
            elapsedSec = ((System.currentTimeMillis() - state.connectTimeMillis) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }

    val identity = state.identity
    val isSpam = identity != null && (identity.isSpam || identity.trustLevel == TrustLevel.HIGH_RISK || identity.trustLevel == TrustLevel.BLOCKED)
    val operatorColor = Color(state.operator.accentHex)
    val auraColor = if (isSpam) palette.danger else if (state.operator == BdOperator.UNKNOWN) palette.primary else operatorColor
    val statusText = when (state.state) {
        Call.STATE_RINGING -> stringResource(R.string.incall_incoming)
        Call.STATE_DIALING, Call.STATE_CONNECTING -> stringResource(R.string.incall_dialing)
        Call.STATE_HOLDING -> stringResource(R.string.incall_on_hold)
        Call.STATE_ACTIVE -> formatCallTimer(elapsedSec)
        Call.STATE_DISCONNECTING -> stringResource(R.string.incall_ending)
        else -> stringResource(R.string.incall_connected)
    }
    // Private notes are only previewed while the phone is unlocked (re-checked on every state change).
    val unlocked = remember(state.state) { !isDeviceLocked() }

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF05070A))) {
        OperatorAura(color = auraColor, animate = ringing)
        BlurredPhotoBackdrop(photoUri = identity?.photoUri)
        // Bottom scrim keeps the controls readable over any photo.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.65f))),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = Spacing.l, vertical = Spacing.m),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            undoPreviousNote?.let { previous ->
                Row(
                    modifier = Modifier.darkGlass(RoundedCornerShape(20.dp)).padding(start = Spacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Note added", color = OnDark, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = {
                        onSaveNote(previous)
                        undoPreviousNote = null
                    }) { Text("Undo", color = OnDark) }
                }
                Spacer(modifier = Modifier.height(Spacing.xs))
            }

            // Status line + operator / SIM chips
            Text(
                text = statusText,
                color = OnDarkMuted,
                style = if (state.state == Call.STATE_ACTIVE) MaterialTheme.typography.callTimer else MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(Spacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                if (state.operator != BdOperator.UNKNOWN) InfoChip(text = state.operator.displayName, color = operatorColor, onDark = true)
                state.simLabel?.let { InfoChip(text = it, color = Color.White, icon = Icons.Filled.SimCard, onDark = true) }
            }

            // Caller info takes the free space and scrolls if it can't fit (200% font, split screen),
            // so the controls below are never pushed off-screen.
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
            PulsingAvatar(
                name = identity?.name ?: state.number,
                photoUri = identity?.photoUri,
                color = auraColor,
                pulse = ringing || state.state == Call.STATE_DIALING || state.state == Call.STATE_CONNECTING,
            )
            Spacer(modifier = Modifier.height(Spacing.l))

            if (isSpam) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = palette.danger, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.incall_likely_spam), color = palette.danger, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (state.isLookingUp && identity == null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = OnDark)
                    Text(stringResource(R.string.incall_identifying), color = OnDark, style = MaterialTheme.typography.headlineSmall)
                }
            } else {
                val name = identity?.name ?: stringResource(R.string.incall_unknown)
                Text(
                    text = name,
                    color = OnDark,
                    style = if (name.length > 18) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.callerName,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.height(Spacing.xxs))
            Text(PhoneFormat.display(state.number), color = OnDarkMuted, style = MaterialTheme.typography.numberMedium)

            identity?.let { id ->
                Spacer(modifier = Modifier.height(Spacing.s))
                val trustColor = when (id.trustLevel) {
                    TrustLevel.TRUSTWORTHY -> palette.success
                    TrustLevel.SUSPICIOUS -> palette.warning
                    TrustLevel.HIGH_RISK, TrustLevel.BLOCKED -> palette.danger
                }
                val label = when {
                    id.source == LookupSource.CONTACTS -> "Saved contact"
                    else -> "${id.trustLevel.label} • ${id.trustLevel.score}%"
                }
                InfoChip(text = label, color = trustColor, icon = Icons.Filled.Shield, onDark = true)
            }

            if (unlocked && savedNote.isNotBlank()) {
                Spacer(modifier = Modifier.height(Spacing.s))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .darkGlass(RoundedCornerShape(20.dp), alpha = 0.12f)
                        .padding(horizontal = Spacing.m, vertical = Spacing.s),
                ) {
                    Text(stringResource(R.string.incall_note_preview), color = OnDarkMuted, style = MaterialTheme.typography.labelMedium)
                    Text(savedNote, color = OnDark, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }

            }
            }

            if (state.hasSecondCall) {
                SecondCallCard(
                    label = state.secondCallLabel,
                    canMerge = state.canMergeCalls,
                    onSwap = onSwapCalls,
                    onMerge = onMergeCalls,
                )
                Spacer(modifier = Modifier.height(Spacing.s))
            }

            if (ringing) {
                AnimatedVisibility(visible = showQuickSms) {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs), modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.s)) {
                        rejectSmsTemplates.forEach { msg ->
                            Text(
                                text = msg,
                                color = OnDark,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .darkGlass(RoundedCornerShape(20.dp))
                                    .clickable(onClickLabel = "Decline and send this message") { onRejectWithSms(msg) }
                                    .padding(Spacing.m),
                            )
                        }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    GlassChipButton(Icons.AutoMirrored.Filled.Chat, stringResource(R.string.incall_quick_reply), selected = showQuickSms) { showQuickSms = !showQuickSms }
                    GlassChipButton(Icons.Filled.Alarm, "Remind", selected = false) { onRemind(15) }
                    if (!state.isRingerSilenced) {
                        GlassChipButton(Icons.AutoMirrored.Filled.VolumeOff, stringResource(R.string.incall_silence), selected = false, onClick = onSilenceRinger)
                    }
                }
                Spacer(modifier = Modifier.height(Spacing.l))
                // Full horizontal swipe required: prevents pocket answers / declines.
                SwipeAnswerControl(
                    onAnswer = onAnswer,
                    onDecline = onEnd,
                    answerColor = if (isSpam) Color(0xFF7FCFA3) else palette.success,
                    declineColor = palette.danger,
                    trackColor = Color.White.copy(alpha = 0.14f),
                    hintColor = OnDarkMuted,
                )
            } else {
                AnimatedVisibility(visible = showDtmfPad) {
                    DtmfPad(onDtmfDown = onDtmfDown, onDtmfUp = onDtmfUp)
                }
                AnimatedVisibility(visible = !showDtmfPad) {
                    CallControlsGrid(
                        state = state,
                        hasNote = savedNote.isNotBlank(),
                        onToggleMute = onToggleMute,
                        onKeypad = { showDtmfPad = true },
                        onAudio = {
                            if (routeCount(state.supportedAudioRoutes) > 2) showAudioSheet = true else onToggleSpeaker()
                        },
                        onToggleHold = onToggleHold,
                        onAddOrMerge = { if (state.canMergeCalls) onMergeCalls() else onAddCall() },
                        onNote = {
                            // Locked phone: the private note stays hidden; the user can still add to it.
                            noteLockedMode = isDeviceLocked()
                            if (noteDraft.isEmpty()) noteDraft = if (noteLockedMode) "" else savedNote
                            showNoteEditor = true
                        },
                    )
                }
                Spacer(modifier = Modifier.height(Spacing.xl))
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                    if (showDtmfPad) {
                        RoundGlassButton(Icons.Filled.Dialpad, "Hide keypad", active = true, onClick = { showDtmfPad = false })
                    }
                    EndCallPill(onEnd = onEnd, modifier = Modifier.weight(1f, fill = false))
                }
                Spacer(modifier = Modifier.height(Spacing.xs))
            }
        }

        AudioRouteSheet(
            visible = showAudioSheet,
            state = state,
            onSelect = { route ->
                if (route == CallAudioState.ROUTE_BLUETOOTH) onSelectBluetooth() else onSetAudioRoute(route)
                showAudioSheet = false
            },
            onDismiss = { showAudioSheet = false },
        )
    }
}

private fun routeCount(mask: Int): Int = listOf(
    CallAudioState.ROUTE_EARPIECE,
    CallAudioState.ROUTE_SPEAKER,
    CallAudioState.ROUTE_BLUETOOTH,
    CallAudioState.ROUTE_WIRED_HEADSET,
).count { mask and it != 0 }

@Composable
private fun PulsingAvatar(name: String, photoUri: String?, color: Color, pulse: Boolean) {
    val reduceMotion = LocalReduceMotion.current
    val animate = pulse && !reduceMotion
    val ring = if (animate) {
        rememberInfiniteTransition(label = "avatarPulse").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
            label = "ring",
        ).value
    } else {
        0f
    }
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(168.dp)) {
        if (animate) {
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .graphicsLayer {
                        val scale = 1f + 0.4f * ring
                        scaleX = scale
                        scaleY = scale
                        alpha = 0.45f * (1f - ring)
                    }
                    .clip(CircleShape)
                    .background(color),
            )
        }
        ContactAvatar(
            name = name,
            photoUri = photoUri,
            accentColor = color,
            size = 120.dp,
            fontSize = 44.sp,
            borderWidth = 0.dp,
        )
    }
}

@Composable
private fun GlassChipButton(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .height(48.dp)
            .darkGlass(RoundedCornerShape(24.dp), alpha = if (selected) 0.30f else 0.14f)
            .semantics { this.selected = selected }
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = OnDark, modifier = Modifier.size(18.dp))
        Text(label, color = OnDark, style = MaterialTheme.typography.labelLarge)
    }
}

/** 3×2 grid of 64dp round controls: Mute, Keypad, Audio / Hold, Add or Merge, Note. */
@Composable
private fun CallControlsGrid(
    state: ActiveCallUiState,
    hasNote: Boolean,
    onToggleMute: () -> Unit,
    onKeypad: () -> Unit,
    onAudio: () -> Unit,
    onToggleHold: () -> Unit,
    onAddOrMerge: () -> Unit,
    onNote: () -> Unit,
) {
    val onHold = state.state == Call.STATE_HOLDING
    val (audioIcon, audioLabel, audioActive) = when (state.audioRoute) {
        CallAudioState.ROUTE_SPEAKER -> Triple(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.incall_route_speaker), true)
        CallAudioState.ROUTE_BLUETOOTH -> Triple(Icons.Filled.BluetoothAudio, stringResource(R.string.incall_route_bluetooth), true)
        CallAudioState.ROUTE_WIRED_HEADSET -> Triple(Icons.Filled.Headset, stringResource(R.string.incall_route_wired), true)
        else -> Triple(
            if (routeCount(state.supportedAudioRoutes) > 2) Icons.Filled.PhoneInTalk else Icons.AutoMirrored.Filled.VolumeUp,
            if (routeCount(state.supportedAudioRoutes) > 2) stringResource(R.string.incall_audio) else stringResource(R.string.incall_route_speaker),
            false,
        )
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
        modifier = Modifier.fillMaxWidth().testTag(CALL_CONTROLS_TAG),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            LabeledControl(
                icon = if (state.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                label = stringResource(if (state.isMuted) R.string.incall_unmute else R.string.incall_mute),
                active = state.isMuted,
                onClick = onToggleMute,
            )
            LabeledControl(Icons.Filled.Dialpad, stringResource(R.string.incall_keypad), active = false, onClick = onKeypad)
            LabeledControl(audioIcon, audioLabel, active = audioActive, onClick = onAudio)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            LabeledControl(
                icon = if (onHold) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                label = stringResource(if (onHold) R.string.incall_resume else R.string.incall_hold),
                active = onHold,
                onClick = onToggleHold,
            )
            LabeledControl(
                icon = if (state.canMergeCalls) Icons.Filled.CallMerge else Icons.Filled.Add,
                label = stringResource(if (state.canMergeCalls) R.string.incall_merge else R.string.incall_add_call),
                active = false,
                onClick = onAddOrMerge,
            )
            LabeledControl(
                icon = Icons.Filled.EditNote,
                label = stringResource(R.string.incall_note),
                active = hasNote,
                onClick = onNote,
            )
        }
    }
}

@Composable
private fun LabeledControl(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    // The whole control (circle + label) is one ≥88×90dp touch target.
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(88.dp)
            .clip(RoundedCornerShape(20.dp))
            .semantics(mergeDescendants = true) {
                role = Role.Button
                selected = active
            }
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        RoundGlassButton(icon = icon, contentDescription = label, active = active, onClick = null)
        Spacer(modifier = Modifier.height(6.dp))
        Text(label, color = OnDarkMuted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RoundGlassButton(icon: ImageVector, contentDescription: String, active: Boolean, onClick: (() -> Unit)?) {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .then(if (active) Modifier.background(Color.White) else Modifier.darkGlass(CircleShape))
            .then(
                if (onClick == null) {
                    Modifier
                } else {
                    Modifier
                        .semantics {
                            role = Role.Button
                            this.contentDescription = contentDescription
                            selected = active
                        }
                        .clickable(onClick = onClick)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (active) Color(0xFF0B0F14) else OnDark, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun EndCallPill(onEnd: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.incall_end)
    Row(
        modifier = modifier
            .width(240.dp)
            .heightIn(min = 64.dp)
            .padding(vertical = 0.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(BdEndRed)
            .testTag(END_CALL_TAG)
            .semantics(mergeDescendants = true) { role = Role.Button }
            .clickable(onClickLabel = label, onClick = onEnd),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
        Spacer(modifier = Modifier.width(Spacing.xs))
        Text(label, color = Color.White, style = MaterialTheme.typography.titleMedium)
    }
}

/** Floating glass card for the other line: Swap / Merge. */
@Composable
private fun SecondCallCard(label: String?, canMerge: Boolean, onSwap: () -> Unit, onMerge: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .darkGlass(RoundedCornerShape(24.dp), alpha = 0.18f)
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(stringResource(R.string.incall_second_call), color = OnDarkMuted, style = MaterialTheme.typography.labelMedium)
        Text(label ?: "Active", color = OnDark, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            GlassChipButton(Icons.Filled.SwapCalls, stringResource(R.string.incall_swap), selected = false, onClick = onSwap)
            if (canMerge) GlassChipButton(Icons.Filled.CallMerge, stringResource(R.string.incall_merge), selected = false, onClick = onMerge)
        }
    }
}

@Composable
private fun DtmfPad(onDtmfDown: (Char) -> Unit, onDtmfUp: () -> Unit) {
    val rows = listOf(
        listOf('1', '2', '3'),
        listOf('4', '5', '6'),
        listOf('7', '8', '9'),
        listOf('*', '0', '#'),
    )
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s), modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m)) {
        rows.forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                row.forEach { ch ->
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .darkGlass(CircleShape)
                            .semantics {
                                role = Role.Button
                                contentDescription = "Key $ch"
                                onClick {
                                    onDtmfDown(ch)
                                    onDtmfUp()
                                    true
                                }
                            }
                            .pointerInput(ch) {
                                // Tone plays for as long as the key is held (IVRs miss very short tones).
                                detectTapGestures(onPress = {
                                    onDtmfDown(ch)
                                    try {
                                        tryAwaitRelease()
                                    } finally {
                                        onDtmfUp()
                                    }
                                })
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(ch.toString(), color = OnDark, style = MaterialTheme.typography.headlineMedium)
                    }
                }
            }
        }
    }
}

/** In-window bottom sheet (no Dialog window, so it behaves on the lock screen). */
@Composable
private fun AudioRouteSheet(
    visible: Boolean,
    state: ActiveCallUiState,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalBdPalette.current
    val reduceMotion = LocalReduceMotion.current
    BackHandler(enabled = visible, onBack = onDismiss)
    AnimatedVisibility(visible = visible, enter = fadeIn(BdMotion.fade(reduceMotion)), exit = fadeOut(BdMotion.fade(reduceMotion))) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(onClickLabel = "Close", onClick = onDismiss),
        )
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(BdMotion.sheet(reduceMotion)) { it },
            exit = slideOutVertically(BdMotion.sheet(reduceMotion)) { it },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .glass(palette, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), strong = true)
                    .navigationBarsPadding()
                    .padding(Spacing.m),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
            ) {
                Text(stringResource(R.string.incall_audio_route), color = palette.textPrimary, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = Spacing.xs))
                val options = listOf(
                    Triple(CallAudioState.ROUTE_EARPIECE, Icons.Filled.PhoneInTalk, R.string.incall_route_earpiece),
                    Triple(CallAudioState.ROUTE_SPEAKER, Icons.AutoMirrored.Filled.VolumeUp, R.string.incall_route_speaker),
                    Triple(CallAudioState.ROUTE_BLUETOOTH, Icons.Filled.BluetoothAudio, R.string.incall_route_bluetooth),
                    Triple(CallAudioState.ROUTE_WIRED_HEADSET, Icons.Filled.Headset, R.string.incall_route_wired),
                ).filter { (route, _, _) -> state.supportedAudioRoutes and route != 0 }
                options.forEach { (route, icon, labelRes) ->
                    val selected = state.audioRoute == route
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (selected) palette.primary.copy(alpha = 0.16f) else Color.Transparent)
                            .semantics { this.selected = selected }
                            .clickable { onSelect(route) }
                            .padding(horizontal = Spacing.m),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, contentDescription = null, tint = if (selected) palette.primary else palette.textPrimary)
                        Text(
                            stringResource(labelRes),
                            color = palette.textPrimary,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f).padding(start = Spacing.m),
                        )
                        if (selected) Icon(Icons.Filled.Check, contentDescription = "Selected", tint = palette.primary)
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun InCallScreenPreview() {
    BDDialerProTheme(themeMode = ThemeMode.NIGHT) {
        InCallScreen(
            state = ActiveCallUiState(
                number = "01715049481",
                normalizedNumber = "01715049481",
                operator = BdOperator.GRAMEENPHONE,
                state = Call.STATE_RINGING,
                connectTimeMillis = 0L,
                isMuted = false,
                audioRoute = CallAudioState.ROUTE_EARPIECE,
                supportedAudioRoutes = CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER,
                isLookingUp = false,
                identity = CallerIdentity(
                    number = "01715049481",
                    name = "Its Me",
                    operator = BdOperator.GRAMEENPHONE,
                    trustLevel = TrustLevel.TRUSTWORTHY,
                    source = LookupSource.LOCAL_CACHE,
                ),
            ),
            onAnswer = {},
            onEnd = {},
            onSilenceRinger = {},
            onRejectWithSms = {},
            onToggleMute = {},
            onToggleSpeaker = {},
            onSelectBluetooth = {},
            onToggleHold = {},
            onSwapCalls = {},
            onMergeCalls = {},
            onDtmfDown = {},
            onDtmfUp = {},
        )
    }
}

@Composable
private fun InCallNoteEditor(
    lockedMode: Boolean,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalBdPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .systemBarsPadding()
            .padding(Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Text("Call note", color = palette.textPrimary, style = MaterialTheme.typography.headlineSmall)
        if (lockedMode) {
            Text(
                "Your phone is locked, so the saved note for this caller is hidden. " +
                    "Anything you type here is added to it. Unlock your phone to read or edit the full note.",
                color = palette.textMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            placeholder = { Text(if (lockedMode) "Add to note…" else "Type a note for this caller…") },
            minLines = 4,
            maxLines = 8,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            TextButton(onClick = onCancel, modifier = Modifier.height(48.dp)) { Text("Cancel") }
            Button(onClick = onSave, modifier = Modifier.height(48.dp)) { Text(if (lockedMode) "Add to note" else "Save") }
        }
    }
}
