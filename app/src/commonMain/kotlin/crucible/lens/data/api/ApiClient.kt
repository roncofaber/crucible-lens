package crucible.lens.data.api

import crucible.lens.data.model.PrivilegeMode
import crucible.lens.data.auth.OAuthSessionManager
import crucible.lens.data.auth.isApiUrl
import crucible.lens.data.preferences.AppPreferences
import crucible.lens.platform.isDebugBuild
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

class ApiClient private constructor(engine: HttpClientEngine?, private val sessions: OAuthSessionManager?) {
    constructor(sessions: OAuthSessionManager? = null) : this(null, sessions)

    companion object {
        internal fun withEngine(engine: HttpClientEngine, sessions: OAuthSessionManager? = null): ApiClient = ApiClient(engine, sessions)
    }

    @kotlin.concurrent.Volatile
    private var apiKey: String = ""
    @kotlin.concurrent.Volatile
    private var baseUrl: String = AppPreferences.DEFAULT_API_BASE_URL
    @kotlin.concurrent.Volatile
    private var _service: CrucibleApiService? = null
    private var serviceSessionId: String? = null
    private var oauthHttpClient: HttpClient? = null

    private val _privilegeMode = MutableStateFlow(PrivilegeMode.Normal)
    val privilegeMode: StateFlow<PrivilegeMode> = _privilegeMode.asStateFlow()

    fun setApiKey(key: String) {
        if (apiKey == key) return
        apiKey = key
        _privilegeMode.value = PrivilegeMode.Normal
        _service = null // Force recreation with new API key
    }

    fun setBaseUrl(url: String) {
        val normalized = url.trim().trimEnd('/') + "/"
        if (baseUrl == normalized) return
        baseUrl = normalized
        _privilegeMode.value = PrivilegeMode.Normal
        _service = null // Force recreation with new URL
    }

    fun setPrivilegeMode(mode: PrivilegeMode) {
        if (_privilegeMode.value == mode) return
        _privilegeMode.value = mode
        _service?.privilegeMode = mode
    }

    fun getBaseUrl() = baseUrl

    fun getApiKey() = apiKey

    fun getAuthenticationId(): String = sessions?.session?.takeIf { it.apiBaseUrl == baseUrl.trimEnd('/') }?.sessionId ?: apiKey

    private val httpClient: HttpClient = if (engine == null) HttpClient {
        configureApiClient()
    } else HttpClient(engine) {
        configureApiClient()
    }

    internal val gcsClient: HttpClient = if (engine != null) httpClient else HttpClient {
        install(HttpTimeout) {
            requestTimeoutMillis = 10 * 60_000
            connectTimeoutMillis = 30_000
            socketTimeoutMillis = 10 * 60_000
        }
    }

    private fun HttpClientConfig<*>.configureApiClient() {
        // Ktor defaults expectSuccess to false, meaning a non-2xx response (e.g. a 409 from
        // POST /resources/{id}/metadata when metadata already exists) is returned as a normal
        // response rather than thrown — and .body<Unit>() unconditionally succeeds regardless of
        // status, so any ApiResult<Unit> call would silently report success on a failed request.
        // Setting this true makes safeCall's existing ResponseException handler actually catch it.
        expectSuccess = true
        followRedirects = false
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                isLenient = true
            })
        }
        install(Logging) {
            level = if (isDebugBuild) LogLevel.INFO else LogLevel.NONE
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis  = 30_000
        }
    }

    val service: CrucibleApiService
        get() {
            val sessionId = sessions?.session?.takeIf { it.apiBaseUrl == baseUrl.trimEnd('/') }?.sessionId
            if (sessionId != serviceSessionId) {
                _service = null
                _privilegeMode.value = PrivilegeMode.Normal
                serviceSessionId = sessionId
                oauthHttpClient?.close()
                oauthHttpClient = null
            }
            return _service ?: run {
                val requestClient = if (sessionId == null) httpClient else oauthHttpClient ?: oauthClient(sessionId, baseUrl).also {
                    oauthHttpClient = it
                }
                CrucibleApiService(requestClient, gcsClient, baseUrl, if (sessionId == null) apiKey else "", _privilegeMode.value).also {
                    _service = it
                }
            }
        }

    private fun oauthClient(sessionId: String, issuer: String): HttpClient = httpClient.config {}.also { client ->
        client.plugin(HttpSend).intercept { request ->
            check(isApiUrl(request.url.buildString(), issuer)) { "Refusing to send a session outside its API" }
            val manager = checkNotNull(sessions)
            val token = manager.accessToken(sessionId, issuer)
            request.headers[HttpHeaders.Authorization] = "Bearer $token"
            val response = execute(request)
            if (response.response.status == HttpStatusCode.Unauthorized && !response.response.requiresRecentSignIn()) {
                val renewed = manager.accessToken(sessionId, issuer, rejectedToken = token)
                request.headers[HttpHeaders.Authorization] = "Bearer $renewed"
                execute(request)
            } else {
                response
            }
        }
    }
}
