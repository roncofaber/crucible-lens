package crucible.lens.data.auth

import crucible.lens.data.util.PlatformCrypto
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.io.encoding.Base64

const val OAUTH_CLIENT_ID = "crucible-lens"
const val OAUTH_REDIRECT_URI = "https://crucible.lbl.gov/lens/oauth/callback"
private const val OAUTH_CALLBACK_PATH = "/lens/oauth/callback"
private val OAUTH_CALLBACK_HOSTS = setOf("crucible.lbl.gov", "staging.crucible.lbl.gov")

// Each official server registers the callback on its own host; other servers register production's.
internal fun oauthRedirectUri(issuer: String): String =
    Url(issuer).host.takeIf { it in OAUTH_CALLBACK_HOSTS }?.let { "https://$it$OAUTH_CALLBACK_PATH" } ?: OAUTH_REDIRECT_URI

@Serializable
class OAuthSession(
    val sessionId: String,
    val apiBaseUrl: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val userUniqueId: String? = null,
    val authTime: Long? = null
) {
    fun isFresh(now: Long): Boolean = now < expiresAt - 60_000

    internal fun rebound(sessionId: String = this.sessionId, apiBaseUrl: String = this.apiBaseUrl) =
        OAuthSession(sessionId, apiBaseUrl, accessToken, refreshToken, expiresAt, userUniqueId, authTime)

    internal fun movedTo(apiBaseUrl: String) = rebound(apiBaseUrl = apiBaseUrl)
}

@Serializable
internal data class OAuthMetadata(
    @SerialName("issuer") val issuer: String,
    @SerialName("authorization_endpoint") val authorizationEndpoint: String,
    @SerialName("token_endpoint") val tokenEndpoint: String,
    @SerialName("revocation_endpoint") val revocationEndpoint: String,
    @SerialName("code_challenge_methods_supported") val challengeMethods: List<String> = emptyList(),
    @SerialName("token_endpoint_auth_methods_supported") val authMethods: List<String> = emptyList(),
    @SerialName("authorization_response_iss_parameter_supported") val includesIssuer: Boolean = false
) {
    fun validate(apiBaseUrl: String) {
        val expected = normalizedIssuer(apiBaseUrl)
        require(issuer == expected && includesIssuer && "S256" in challengeMethods && "none" in authMethods) {
            "This server does not support secure browser sign-in. You can use an API key instead."
        }
        listOf(authorizationEndpoint, tokenEndpoint, revocationEndpoint).forEach {
            require(isApiUrl(it, expected) && Url(it).parameters.isEmpty() && Url(it).fragment.isEmpty()) {
                "The sign-in server returned an untrusted endpoint."
            }
        }
    }
}

internal class PendingOAuthLogin(
    val metadata: OAuthMetadata,
    val verifier: String,
    val state: String,
    val startedAt: Long,
    val stepUpUser: String? = null
) {
    val redirectUri: String = oauthRedirectUri(metadata.issuer)

    fun authorizationUrl(): String = URLBuilder(metadata.authorizationEndpoint).apply {
        parameters.append("response_type", "code")
        parameters.append("client_id", OAUTH_CLIENT_ID)
        parameters.append("redirect_uri", redirectUri)
        parameters.append("state", state)
        parameters.append("code_challenge", pkceChallenge(verifier))
        parameters.append("code_challenge_method", "S256")
        if (stepUpUser != null) {
            parameters.append("max_age", "0")
            parameters.append("required_user", stepUpUser)
        }
    }.buildString()

    fun verifyStepUp(tokens: OAuthSession) {
        val user = stepUpUser ?: return
        require(tokens.userUniqueId == user) { "You signed in with a different account. Sign in again with your own account." }
        require((tokens.authTime ?: 0) * 1000 >= startedAt - 30_000) { "The sign-in was not recent. Please try again." }
    }

    fun codeFromCallback(callback: String, now: Long): String {
        require(isOAuthCallback(callback, redirectUri)) { "Unexpected sign-in callback." }
        require(now - startedAt in 0..600_000) { "Sign-in expired. Please try again." }
        val url = Url(callback)
        require(url.fragment.isEmpty()) { "Unexpected sign-in callback." }
        for (name in listOf("state", "iss", "code", "error")) {
            require(url.parameters.getAll(name).orEmpty().size <= 1) { "Invalid sign-in response." }
        }
        require(url.parameters["state"] == state && url.parameters["iss"] == metadata.issuer) {
            "The sign-in response did not match this request. Please try again."
        }
        require(url.parameters["error"] != "access_denied") { "Sign-in was cancelled." }
        require(url.parameters["error"] == null) { "Sign-in could not be completed. Please try again." }
        return requireNotNull(url.parameters["code"]?.takeIf { it.isNotBlank() }) { "The sign-in response has no code." }
    }
}

fun isOAuthCallback(value: String): Boolean =
    OAUTH_CALLBACK_HOSTS.any { isOAuthCallback(value, "https://$it$OAUTH_CALLBACK_PATH") }

private fun isOAuthCallback(value: String, redirectUri: String): Boolean = runCatching {
    val url = Url(value)
    val expected = Url(redirectUri)
    url.protocol == expected.protocol && url.host == expected.host && url.port == expected.port &&
        url.encodedPath == expected.encodedPath && url.user.isNullOrEmpty() && url.password.isNullOrEmpty()
}.getOrDefault(false)

internal fun normalizedIssuer(value: String): String {
    val url = Url(value.trim())
    require(url.protocol.name == "https" && url.user.isNullOrEmpty() && url.password.isNullOrEmpty() &&
        url.parameters.isEmpty() && url.fragment.isEmpty()) { "Browser sign-in requires an HTTPS API address." }
    return url.toString().trimEnd('/')
}

internal fun isApiUrl(value: String, issuer: String): Boolean = runCatching {
    val url = Url(value)
    val expected = Url(issuer)
    url.protocol == expected.protocol && url.host == expected.host && url.port == expected.port &&
        url.user.isNullOrEmpty() && url.password.isNullOrEmpty() &&
        url.encodedPath.startsWith(expected.encodedPath.trimEnd('/') + "/")
}.getOrDefault(false)

internal fun secureOAuthValue(): String = Base64.UrlSafe.encode(PlatformCrypto.randomBytes(32)).trimEnd('=')

internal fun pkceChallenge(verifier: String): String {
    val digest = PlatformCrypto.sha256Hex(verifier.encodeToByteArray()).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    return Base64.UrlSafe.encode(digest).trimEnd('=')
}
