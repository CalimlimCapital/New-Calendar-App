package com.calimlimcapital.wholeday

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
