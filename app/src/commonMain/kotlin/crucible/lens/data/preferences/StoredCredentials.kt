package crucible.lens.data.preferences

import crucible.lens.data.auth.OAuthSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal class StoredCredentials(val apiKey: String? = null, val oauthSession: OAuthSession? = null)

private val credentialJson = Json { ignoreUnknownKeys = true }
private const val CREDENTIAL_PREFIX = "crucible-credentials-v1:"

internal fun decodeCredentials(value: String?): StoredCredentials = when {
    value == null -> StoredCredentials()
    value.startsWith(CREDENTIAL_PREFIX) -> credentialJson.decodeFromString(value.removePrefix(CREDENTIAL_PREFIX))
    else -> StoredCredentials(apiKey = value.takeIf { it.isNotBlank() })
}

internal fun encodeCredentials(session: OAuthSession): String =
    CREDENTIAL_PREFIX + credentialJson.encodeToString(StoredCredentials(oauthSession = session))
