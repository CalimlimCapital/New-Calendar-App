package com.calimlimcapital.wholeday

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

// ---------- Google Meet ----------

private const val MEET_SCOPE = "https://www.googleapis.com/auth/meetings.space.created"

/** Asks Google's Meet API for a brand-new meeting and returns its link. */
private fun createMeetSpace(accessToken: String): String {
    val connection = URL("https://meet.googleapis.com/v2/spaces").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.doOutput = true
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write("{}".toByteArray()) }
        val code = connection.responseCode
        if (code !in 200..299) {
            val detail = connection.errorStream?.bufferedReader()?.readText()?.take(300) ?: ""
            throw IllegalStateException("Google said $code. $detail")
        }
        val body = connection.inputStream.bufferedReader().readText()
        return JSONObject(body).getString("meetingUri")
    } finally {
        connection.disconnect()
    }
}

/**
 * Returns a function that, when called, signs in to Google if needed (one-time consent),
 * creates a Meet link, and hands it to [onLink].
 */
@Composable
fun rememberMeetLinkCreator(onBusy: (Boolean) -> Unit, onLink: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun fail(message: String) {
        onBusy(false)
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    fun createWith(token: String?) {
        if (token == null) { fail("Google didn't give access. Please try again."); return }
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { createMeetSpace(token) } }
            onBusy(false)
            result.onSuccess(onLink).onFailure { fail("Couldn't create a Meet link. ${it.message ?: ""}") }
        }
    }

    // Shown only the first time: Google's own "Allow Wholeday to create meetings?" screen.
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        try {
            val auth = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(res.data)
            createWith(auth.accessToken)
        } catch (e: Exception) {
            fail("Google sign-in was cancelled.")
        }
    }

    return {
        onBusy(true)
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(MEET_SCOPE)))
            .build()
        Identity.getAuthorizationClient(context).authorize(request)
            .addOnSuccessListener { result ->
                val pending = result.pendingIntent
                if (result.hasResolution() && pending != null) {
                    consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                } else {
                    createWith(result.accessToken)
                }
            }
            .addOnFailureListener { fail("Couldn't reach Google sign-in. ${it.message ?: ""}") }
    }
}

// ---------- Phone alarm (Clock app) ----------

/** How early the alarm rings, in minutes before the event starts. */
val alarmChoices = listOf(0 to "When it starts", 10 to "10 minutes before", 30 to "30 minutes before", 60 to "1 hour before")

/**
 * Sets an alarm in the phone's Clock app. Clock apps only take a time of day (no date),
 * so this works for alarms in the next 24 hours.
 */
fun setPhoneAlarm(context: Context, ev: CalendarEvent, minutesBefore: Int) {
    val zone = ZoneId.systemDefault()
    val ringAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(ev.begin), zone).minusMinutes(minutesBefore.toLong())
    val now = LocalDateTime.now(zone)
    when {
        !ringAt.isAfter(now) -> {
            Toast.makeText(context, "That time has already passed.", Toast.LENGTH_LONG).show()
            return
        }
        ringAt.isAfter(now.plusHours(24)) -> {
            Toast.makeText(
                context,
                "Phone alarms can only be set up to 24 hours ahead. Try again on the day.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
    }
    val intent = Intent(AlarmClock.ACTION_SET_ALARM)
        .putExtra(AlarmClock.EXTRA_HOUR, ringAt.hour)
        .putExtra(AlarmClock.EXTRA_MINUTES, ringAt.minute)
        .putExtra(AlarmClock.EXTRA_MESSAGE, ev.title.take(60))
        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
    try {
        context.startActivity(intent)
        Toast.makeText(context, "Alarm set for ${ringAt.toLocalTime().withSecond(0).withNano(0)}", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(context, "No clock app found to set the alarm.", Toast.LENGTH_LONG).show()
    }
}
