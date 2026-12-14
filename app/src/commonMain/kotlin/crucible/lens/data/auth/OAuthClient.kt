package crucible.lens.data.auth

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.http.Parameters
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

internal class OAuthFailure(val invalidGrant: Boolean = false, message: String) : Exception(message)

class OAuthClient(engine: HttpClientEngine? = null) {
    private val client = (if (engine == null) HttpClient() else HttpClient(engine)).config {
        followRedirects = false
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 30_000
        }
    }

    internal suspend fun discover(apiBaseUrl: String): OAuthMetadata {
        val issuer = normalizedIssuer(apiBaseUrl)
        val response = client.get("$issuer/.well-known/oauth-authorization-server")
        if (response.status.value !in 200..299) {
            throw OAuthFailure(message = "Browser sign-in is unavailable on this server. You can use an API key instead.")
        }
        return response.body<OAuthMetadata>().also { it.validate(issuer) }
    }

    internal suspend fun exchange(login: PendingOAuthLogin, code: String, now: Long): OAuthSession = tokens(
        login.metadata.tokenEndpoint,
        Parameters.build {
            append("grant_type", "authorization_code")
            append("client_id", OAUTH_CLIENT_ID)
            append("redirect_uri", login.redirectUri)
            append("code", code)
            append("code_verifier", login.verifier)
        },
        login.metadata.issuer, secureOAuthValue(), now, previous = null
    )

    internal suspend fun refresh(session: OAuthSession, now: Long): OAuthSession {
        val metadata = discover(session.apiBaseUrl)
        return tokens(metadata.tokenEndpoint, Parameters.build {
            append("grant_type", "refresh_token")
            append("client_id", OAUTH_CLIENT_ID)
            append("refresh_token", session.refreshToken)
        }, session.apiBaseUrl, session.sessionId, now, previous = session)
    }

    internal suspend fun revoke(session: OAuthSession): Boolean = try {
        val metadata = discover(session.apiBaseUrl)
        client.submitForm(metadata.revocationEndpoint, Parameters.build {
            append("client_id", OAUTH_CLIENT_ID)
            append("token", session.refreshToken)
            append("token_type_hint", "refresh_token")
        }).status.value in 200..299
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }

    private suspend fun tokens(endpoint: String, fields: Parameters, issuer: String, sessionId: String, now: Long, previous: OAuthSession?): OAuthSession {
        val response = client.submitForm(endpoint, fields)
        if (response.status.value !in 200..299) {
            val error = runCatching { response.body<JsonObject>()["error"]?.jsonPrimitive?.content }.getOrNull()
            throw OAuthFailure(
                invalidGrant = error == "invalid_grant",
                message = if (error == "invalid_grant") "Your session has ended. Please sign in again."
                else "Could not complete sign-in (${response.status.value}). Please try again."
            )
        }
        val tokens = response.body<TokenResponse>()
        require(tokens.tokenType.equals("Bearer", ignoreCase = true) && tokens.accessToken.isNotBlank() &&
            tokens.refreshToken.isNotBlank() && tokens.expiresIn in 1..31_536_000) { "The server returned an invalid session." }
        return OAuthSession(
            sessionId, issuer, tokens.accessToken, tokens.refreshToken, now + tokens.expiresIn * 1000,
            userUniqueId = tokens.userUniqueId ?: previous?.userUniqueId,
            authTime = tokens.authTime ?: previous?.authTime
        )
    }
}

@Serializable
private class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("token_type") val tokenType: String,
    @SerialName("expires_in") val expiresIn: Long,
    @SerialName("user_unique_id") val userUniqueId: String? = null,
    @SerialName("auth_time") val authTime: Long? = null
)
