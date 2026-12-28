package com.printreminder.app

import android.accounts.Account
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import com.printreminder.app.core.OpenTask
import com.printreminder.app.core.Planner
import com.printreminder.app.core.TasksApi
import com.printreminder.app.core.TasksHttpError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/**
 * Google Tasks for the accounts the user connected. Google Play services keeps the sign-in; the app only
 * holds a short-lived token while reading. It works only for builds registered in Google Cloud, see the README.
 */
object GoogleTasks {
    private const val SCOPE = "https://www.googleapis.com/auth/tasks.readonly"
    private const val FRESH_MS = 5 * 60_000L

    private class Read(val tasks: List<OpenTask>, val at: Long)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Read>()
    private val trouble = MutableStateFlow<Map<String, String>>(emptyMap())
    /** What is wrong, by account. Accounts that work are left out. */
    val problems = trouble.asStateFlow()

    private fun account(name: String) = Account(name, CalendarSync.GOOGLE)

    /** Needs a background thread. If the result has a resolution, the user has to agree on screen first. */
    fun authorize(c: Context, name: String): AuthorizationResult = await(Identity.getAuthorizationClient(c)
        .authorize(AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).setAccount(account(name)).build()))

    /** Whether the user agreed on Google's screen. */
    fun agreed(c: Context, data: Intent?) = SCOPE in Identity.getAuthorizationClient(c).getAuthorizationResultFromIntent(data).grantedScopes

    fun forget(c: Context, name: String) {
        cache.remove(name)
        trouble.value -= name
        Identity.getAuthorizationClient(c).revokeAccess(RevokeAccessRequest.builder().setAccount(account(name)).setScopes(listOf(Scope(SCOPE))).build())
            .addOnFailureListener { Log.w("GoogleTasks", "Could not hand back access", it) }
    }

    fun stale(names: List<String>, force: Boolean) = names.filter { n -> force || cache[n].let { it == null || SystemClock.elapsedRealtime() - it.at > FRESH_MS } }

    /** Reads these accounts again. One that fails keeps what was read before. */
    fun refresh(c: Context, names: List<String>) = names.forEach { name ->
        try {
            cache[name] = Read(read(c, name), SystemClock.elapsedRealtime())
            trouble.value -= name
        } catch (e: Exception) {
            Log.w("GoogleTasks", "Read failed", e)
            trouble.value += name to explain(e)
        }
    }

    private class SignIn : IOException()

    private fun read(c: Context, name: String, retry: Boolean = true): List<OpenTask> {
        val token = authorize(c, name).let { if (it.hasResolution()) null else it.accessToken } ?: throw SignIn()
        return try { TasksApi(token).open(LocalDate.now().minusDays(1)) } catch (e: TasksHttpError) {
            if (e.code != 401 || !retry) throw e
            await(Identity.getAuthorizationClient(c).clearToken(ClearTokenRequest.builder().setToken(token).build()))
            read(c, name, retry = false)
        }
    }

    /** Null when the account hasn't been read since the app started. */
    fun events(name: String): List<Planner.CalEvent>? = cache[name]?.tasks?.map {
        Planner.CalEvent("${prefix(name)}${it.id}", it.due?.let { d -> Planner.startOf(d) }, it.title, allDay = it.due != null, Planner.Kind.TASK)
    }

    fun prefix(name: String) = "${Planner.TASK_KEY}$name/"

    fun explain(e: Throwable): String {
        val setup = "Google doesn't know this app yet. Finish the Google Tasks setup in the README."
        return when {
            e is SignIn -> "Google needs you to sign in again. Remove this account, then connect it again."
            e is TasksHttpError && e.code == 403 && ("accessNotConfigured" in e.body || "SERVICE_DISABLED" in e.body) -> "The Google Tasks API is turned off in your Google Cloud project."
            e is TasksHttpError -> "Google Tasks gave an error (${e.code}). Try again later."
            e is ApiException && e.statusCode == CommonStatusCodes.DEVELOPER_ERROR || listOf("UNREGISTERED_ON_API_CONSOLE", "28444", "eveloper console").any { it in e.message.orEmpty() } -> setup
            e is ApiException && e.statusCode != CommonStatusCodes.NETWORK_ERROR -> "Google sign-in failed (${e.statusCode}). If it keeps happening, check the Google Tasks setup in the README."
            else -> "Couldn't reach Google Tasks. Check the internet connection."
        }
    }

    private fun <T> await(t: com.google.android.gms.tasks.Task<T>): T =
        try { Tasks.await(t, 20, TimeUnit.SECONDS) } catch (e: ExecutionException) { throw e.cause ?: e }
}
