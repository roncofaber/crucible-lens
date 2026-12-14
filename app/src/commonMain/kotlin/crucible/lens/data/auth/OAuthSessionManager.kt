package crucible.lens.data.auth

import crucible.lens.data.preferences.AppPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock

sealed interface BrowserLoginState {
    data object Idle : BrowserLoginState
    data object Starting : BrowserLoginState
    data class Waiting(val authorizationUrl: String) : BrowserLoginState
    data object Exchanging : BrowserLoginState
    data object SignedIn : BrowserLoginState
    data class Error(val message: String) : BrowserLoginState
}

class OAuthSessionManager(
    private val prefs: AppPreferences,
    private val oauth: OAuthClient,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() }
) {
    private val tokenMutex = Mutex()
    private val generation = MutableStateFlow(0L)
    private val sessionGeneration = MutableStateFlow(0L)
    private var pending: PendingOAuthLogin? = null
    @kotlin.concurrent.Volatile
    private var blockedSessionId: String? = null
    private val _loginState = MutableStateFlow<BrowserLoginState>(BrowserLoginState.Idle)
    val loginState = _loginState.asStateFlow()
    val session get() = prefs.oauthSession.value?.takeIf {
        it.sessionId != blockedSessionId && it.apiBaseUrl == prefs.apiBaseUrl.value.trim().trimEnd('/')
    }

    suspend fun startLogin(stepUp: Boolean = false) {
        cancelLogin()
        val attempt = generation.value
        val apiUrl = prefs.apiBaseUrl.value
        _loginState.value = BrowserLoginState.Starting
        try {
            val stepUpUser = if (stepUp) {
                requireNotNull(session?.let { it.userUniqueId ?: prefs.userProfile.value?.uniqueId }) {
                    "Sign in with your browser to continue."
                }
            } else null
            val metadata = oauth.discover(apiUrl)
            if (generation.value != attempt || prefs.apiBaseUrl.value != apiUrl) return
            val login = PendingOAuthLogin(metadata, secureOAuthValue(), secureOAuthValue(), now(), stepUpUser)
            pending = login
            _loginState.value = BrowserLoginState.Waiting(login.authorizationUrl())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (generation.value == attempt) _loginState.value = BrowserLoginState.Error(loginError(error))
        }
    }

    fun cancelLogin() {
        generation.value += 1
        pending = null
        _loginState.value = BrowserLoginState.Idle
    }

    suspend fun completeLogin(callback: String) {
        val login = pending ?: run {
            _loginState.value = BrowserLoginState.Error("No sign-in is pending. Please start sign-in again.")
            return
        }
        val attempt = generation.value
        pending = null
        _loginState.value = BrowserLoginState.Exchanging
        try {
            val code = login.codeFromCallback(callback, now())
            withContext(NonCancellable) {
                val exchanged = oauth.exchange(login, code, now())
                if (login.stepUpUser != null) {
                    completeStepUp(login, exchanged, attempt)
                    return@withContext
                }
                val tokens = exchanged
                var replaced: OAuthSession? = null
                val saved = try {
                    tokenMutex.withLock {
                        if (generation.value != attempt || normalizedIssuer(prefs.apiBaseUrl.value) != tokens.apiBaseUrl) return@withLock false
                        replaced = prefs.oauthSession.value
                        prefs.deactivateAccount()
                        prefs.saveOAuthSession(tokens)
                        sessionGeneration.value += 1
                        blockedSessionId = null
                        true
                    }
                } catch (error: Exception) {
                    oauth.revoke(tokens)
                    throw error
                }
                if (!saved) {
                    oauth.revoke(tokens)
                    return@withContext
                }
                if (generation.value == attempt) _loginState.value = BrowserLoginState.SignedIn
                replaced?.let { oauth.revoke(it) }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (generation.value == attempt) _loginState.value = BrowserLoginState.Error(loginError(error))
        }
    }

    private suspend fun completeStepUp(login: PendingOAuthLogin, exchanged: OAuthSession, attempt: Long) {
        val replaced = try {
            login.verifyStepUp(exchanged)
            tokenMutex.withLock {
                val current = session?.takeIf { it.apiBaseUrl == exchanged.apiBaseUrl && generation.value == attempt }
                    ?: throw OAuthFailure(message = "Your session has ended. Please sign in again.")
                prefs.saveOAuthSession(exchanged.rebound(sessionId = current.sessionId))
                current
            }
        } catch (error: Exception) {
            oauth.revoke(exchanged)
            throw error
        }
        if (generation.value == attempt) _loginState.value = BrowserLoginState.SignedIn
        oauth.revoke(replaced)
    }

    suspend fun accessToken(sessionId: String, apiBaseUrl: String, rejectedToken: String? = null): String = tokenMutex.withLock {
        val current = requireSession(sessionId, apiBaseUrl)
        if (current.isFresh(now()) && (rejectedToken == null || rejectedToken != current.accessToken)) {
            return@withLock current.accessToken
        }
        val attempt = sessionGeneration.value
        try {
            withContext(NonCancellable) {
                val renewed = oauth.refresh(current, now())
                try {
                    check(sessionGeneration.value == attempt) { "Session changed" }
                    requireSession(sessionId, apiBaseUrl)
                    prefs.saveOAuthSession(renewed)
                } catch (error: Exception) {
                    blockedSessionId = sessionId
                    try {
                        prefs.clearApiKey()
                        prefs.deactivateAccount()
                    } finally {
                        oauth.revoke(renewed)
                    }
                    throw error
                }
                renewed.accessToken
            }
        } catch (error: OAuthFailure) {
            if (error.invalidGrant && session?.sessionId == sessionId) {
                blockedSessionId = sessionId
                prefs.clearApiKey()
                prefs.deactivateAccount()
            }
            throw error
        }
    }

    fun requireSession(sessionId: String, apiBaseUrl: String): OAuthSession =
        session?.takeIf {
            it.sessionId == sessionId && it.apiBaseUrl == apiBaseUrl.trimEnd('/') &&
                it.apiBaseUrl == prefs.apiBaseUrl.value.trimEnd('/')
        } ?: throw OAuthFailure(message = "Your session has ended. Please sign in again.")

    suspend fun signOut(revokeAt: String? = null): Boolean {
        cancelLogin()
        sessionGeneration.value += 1
        blockedSessionId = prefs.oauthSession.value?.sessionId
        return withContext(NonCancellable) {
            val previous = tokenMutex.withLock {
                val value = prefs.oauthSession.value
                prefs.clearApiKey()
                prefs.deactivateAccount()
                value
            }
            previous?.let { oauth.revoke(if (revokeAt == null) it else it.movedTo(normalizedIssuer(revokeAt))) } ?: true
        }
    }

    suspend fun useApiKey(key: String) {
        cancelLogin()
        sessionGeneration.value += 1
        blockedSessionId = prefs.oauthSession.value?.sessionId
        val previous = tokenMutex.withLock {
            val value = prefs.oauthSession.value
            prefs.deactivateAccount()
            prefs.saveApiKey(key)
            value
        }
        previous?.let { oauth.revoke(it) }
    }

    private fun loginError(error: Exception): String = when (error) {
        is OAuthFailure, is IllegalArgumentException -> error.message ?: "Could not sign in. Please try again."
        else -> "Could not complete sign-in or save the session securely. Please try again."
    }
}

object OAuthCallbackHandler {
    private val _callback = MutableStateFlow<String?>(null)
    val callback = _callback.asStateFlow()

    fun handle(url: String): Boolean {
        if (!isOAuthCallback(url)) return false
        _callback.value = url
        return true
    }

    fun consume(): String? = _callback.value.also { _callback.value = null }
}
