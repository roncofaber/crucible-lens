package crucible.lens.data.auth

import crucible.lens.data.api.ApiClient
import crucible.lens.data.api.ApiResult
import crucible.lens.data.api.FakePhase2AppPreferences
import crucible.lens.data.preferences.decodeCredentials
import crucible.lens.data.preferences.encodeCredentials
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OAuthTest {
    private val issuer = "https://crucible.lbl.gov/api/v3"
    private fun metadata() = OAuthMetadata(issuer, "$issuer/oauth/authorize", "$issuer/oauth/token", "$issuer/oauth/revoke", listOf("S256"), listOf("none"), true)
    private fun pending() = PendingOAuthLogin(metadata(), "v".repeat(43), "state-value", 1000)
    private fun callback(state: String = "state-value", iss: String = issuer) = URLBuilder(OAUTH_REDIRECT_URI).apply {
        parameters.append("state", state)
        parameters.append("iss", iss)
        parameters.append("code", "test-code")
    }.buildString()

    @Test
    fun pkceMatchesRfc7636VectorAndRandomnessHasEnoughEntropy() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", pkceChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val first = secureOAuthValue()
        assertEquals(43, first.length)
        assertTrue(first.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertNotEquals(first, secureOAuthValue())
    }

    @Test
    fun callbackRequiresExactEndpointStateIssuerAndFreshAttempt() {
        val login = pending()
        assertEquals("test-code", login.codeFromCallback(callback(), 2000))
        for (url in listOf(
            callback(state = "wrong"), callback(iss = "$issuer/other"), callback() + "&code=second",
            callback() + "&state=state-value", callback() + "&error=access_denied", callback() + "#fragment",
            callback().replace("/lens/oauth/callback", "/lens/oauth/callback/extra"),
            callback().replace("https://", "http://"), callback().replace("crucible.lbl.gov", "evil.example"),
            callback().replace("https://", "https://user@")
        )) {
            assertFailsWith<IllegalArgumentException> { login.codeFromCallback(url, 2000) }
        }
        assertFailsWith<IllegalArgumentException> { login.codeFromCallback(callback(), 602_000) }
        assertFailsWith<IllegalArgumentException> { login.codeFromCallback(callback(), 999) }
    }

    @Test
    fun discoveryRejectsIssuerAndEndpointSubstitution() {
        metadata().validate(issuer)
        for (bad in listOf(
            metadata().copy(issuer = "https://evil.example"),
            metadata().copy(tokenEndpoint = "https://evil.example/oauth/token"),
            metadata().copy(tokenEndpoint = "$issuer.evil/oauth/token"),
            metadata().copy(tokenEndpoint = "$issuer/oauth/token?x=1"),
            metadata().copy(revocationEndpoint = "http://crucible.lbl.gov/api/v3/oauth/revoke"),
            metadata().copy(includesIssuer = false), metadata().copy(challengeMethods = listOf("plain")),
            metadata().copy(authMethods = listOf("client_secret_basic"))
        )) assertFailsWith<IllegalArgumentException> { bad.validate(issuer) }
    }

    @Test
    fun secureEnvelopePreservesRotatingTokensAndReadsLegacyKeys() {
        val session = OAuthSession("session", issuer, "access-secret", "refresh-secret", 100_000)
        val decoded = decodeCredentials(encodeCredentials(session))
        assertNull(decoded.apiKey)
        assertEquals(session.refreshToken, decoded.oauthSession?.refreshToken)
        assertEquals(session.apiBaseUrl, decoded.oauthSession?.apiBaseUrl)
        assertEquals("legacy-key", decodeCredentials("legacy-key").apiKey)
        assertFalse(session.toString().contains("refresh-secret"))
        assertFailsWith<Exception> { decodeCredentials("crucible-credentials-v1:invalid") }
    }

    @Test
    fun browserLoginExchangesFormWithoutSecretAndConsumesCallbackOnce() = runTest {
        val fixture = Fixture()
        fixture.sessions.startLogin()
        val waiting = assertIs<BrowserLoginState.Waiting>(fixture.sessions.loginState.value)
        val url = io.ktor.http.Url(waiting.authorizationUrl)
        assertEquals(OAUTH_CLIENT_ID, url.parameters["client_id"])
        assertEquals(OAUTH_REDIRECT_URI, url.parameters["redirect_uri"])
        assertEquals("S256", url.parameters["code_challenge_method"])
        assertNull(url.parameters["code_verifier"])
        fixture.sessions.completeLogin(callback(state = url.parameters["state"]!!))
        assertIs<BrowserLoginState.SignedIn>(fixture.sessions.loginState.value)
        assertEquals("access-1", fixture.prefs.oauthSession.value?.accessToken)
        assertEquals(1, fixture.exchanges)
        fixture.sessions.completeLogin(callback(state = url.parameters["state"]!!))
        assertEquals(1, fixture.exchanges)
        assertIs<BrowserLoginState.Error>(fixture.sessions.loginState.value)
    }

    @Test
    fun cancelledLoginCannotExchangeOrPersistACallback() = runTest {
        val fixture = Fixture()
        fixture.sessions.startLogin()
        fixture.sessions.cancelLogin()
        fixture.sessions.completeLogin(callback())
        assertNull(fixture.prefs.oauthSession.value)
        assertEquals(0, fixture.exchanges)
    }

    @Test
    fun concurrentRequestsRotateOnceAndPersistBothTokens() = runTest {
        val fixture = Fixture()
        fixture.installSession(expired = true)
        val tokens = List(8) { async { fixture.sessions.accessToken("session", issuer) } }.awaitAll()
        assertEquals(List(8) { "access-1" }, tokens)
        assertEquals(1, fixture.refreshes)
        assertEquals("refresh-1", fixture.prefs.oauthSession.value?.refreshToken)
        assertEquals("session", fixture.prefs.oauthSession.value?.sessionId)
        assertEquals("account-1", fixture.prefs.activeAccountId.value)
    }

    @Test
    fun requestInterceptorRefreshesBeforeExpiryAndRetriesUnauthorizedOnlyOnce() = runTest {
        val fixture = Fixture()
        fixture.installSession(expired = true)
        val api = ApiClient.withEngine(fixture.engine, fixture.sessions)
        assertIs<ApiResult.Success<*>>(api.service.getProfile())
        assertEquals(listOf<String?>("Bearer access-1"), fixture.apiTokens)
        assertEquals(1, fixture.refreshes)
        fixture.rejectApi = true
        assertIs<ApiResult.Error>(api.service.getProfile())
        assertEquals(listOf<String?>("Bearer access-1", "Bearer access-1", "Bearer access-2"), fixture.apiTokens)
        assertEquals(2, fixture.refreshes)
    }

    @Test
    fun invalidGrantClearsLocalSessionButTransientErrorKeepsIt() = runTest {
        val fixture = Fixture()
        fixture.installSession(expired = true)
        fixture.tokenError = "temporarily_unavailable"
        assertFailsWith<OAuthFailure> { fixture.sessions.accessToken("session", issuer) }
        assertEquals("session", fixture.prefs.oauthSession.value?.sessionId)
        fixture.tokenError = "invalid_grant"
        assertFailsWith<OAuthFailure> { fixture.sessions.accessToken("session", issuer) }
        assertNull(fixture.prefs.oauthSession.value)
        assertNull(fixture.prefs.activeAccountId.value)
    }

    @Test
    fun logoutDeletesLocallyEvenWhenRevocationFailsAndRejectsOldRequests() = runTest {
        val fixture = Fixture()
        fixture.installSession()
        val api = ApiClient.withEngine(fixture.engine, fixture.sessions)
        val oldService = api.service
        fixture.rejectRevoke = true
        assertFalse(fixture.sessions.signOut())
        assertNull(fixture.prefs.oauthSession.value)
        assertNull(fixture.prefs.apiKey.value)
        assertIs<ApiResult.Error>(oldService.getProfile())
        assertEquals(0, fixture.apiTokens.size)
        assertEquals(1, fixture.revocations)
    }

    @Test
    fun lateRefreshCannotResurrectSignedOutSession() = runTest {
        val fixture = Fixture()
        fixture.installSession(expired = true)
        fixture.tokenStarted = CompletableDeferred()
        fixture.releaseToken = CompletableDeferred()
        val refresh = async { runCatching { fixture.sessions.accessToken("session", issuer) } }
        fixture.tokenStarted!!.await()
        val logout = async { fixture.sessions.signOut() }
        testScheduler.runCurrent()
        fixture.releaseToken!!.complete(Unit)
        assertTrue(refresh.await().isFailure)
        logout.await()
        assertNull(fixture.prefs.oauthSession.value)
        assertTrue(fixture.revocations >= 1)
    }

    @Test
    fun logoutFinishesAfterItsCallerIsCancelledWhileRefreshIsRunning() = runTest {
        val fixture = Fixture()
        fixture.installSession(expired = true)
        fixture.tokenStarted = CompletableDeferred()
        fixture.releaseToken = CompletableDeferred()
        val refresh = async { runCatching { fixture.sessions.accessToken("session", issuer) } }
        fixture.tokenStarted!!.await()
        val logout = async { fixture.sessions.signOut() }
        testScheduler.runCurrent()
        logout.cancel()
        fixture.releaseToken!!.complete(Unit)
        refresh.await()
        logout.join()
        assertNull(fixture.prefs.oauthSession.value)
        assertNull(fixture.prefs.activeAccountId.value)
        assertTrue(fixture.revocations >= 1)
    }

    @Test
    fun credentialsAreBoundToServerAndFreshLoginIdentity() = runTest {
        val fixture = Fixture()
        fixture.installSession()
        fixture.prefs.apiBaseUrl.value = "https://other.example/api/"
        assertFailsWith<OAuthFailure> { fixture.sessions.accessToken("session", issuer) }
        assertEquals(0, fixture.refreshes)
        fixture.prefs.apiBaseUrl.value = "$issuer/"
        assertFailsWith<OAuthFailure> { fixture.sessions.accessToken("old-session", issuer) }
    }

    @Test
    fun tokenEndpointRedirectIsNotFollowed() = runTest {
        var requests = 0
        val engine = MockEngine {
            requests++
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example/"))
        }
        assertFailsWith<OAuthFailure> { OAuthClient(engine).exchange(pending(), "code", 1000) }
        assertEquals(1, requests)
    }

    @Test
    fun refreshStorageFailureClearsSpentTokensAndRevokesRenewedSession() = runTest {
        val fixture = Fixture()
        fixture.installSession(expired = true)
        fixture.prefs.failCredentialSave = true
        assertFailsWith<IllegalStateException> { fixture.sessions.accessToken("session", issuer) }
        assertNull(fixture.prefs.oauthSession.value)
        assertNull(fixture.sessions.session)
        assertEquals(1, fixture.revocations)
        assertFailsWith<OAuthFailure> { fixture.sessions.accessToken("session", issuer) }
        assertEquals(1, fixture.refreshes)
    }

    @Test
    fun loginStorageFailureRevokesTokensWithoutSigningIn() = runTest {
        val fixture = Fixture()
        fixture.sessions.startLogin()
        val url = io.ktor.http.Url(assertIs<BrowserLoginState.Waiting>(fixture.sessions.loginState.value).authorizationUrl)
        fixture.prefs.failCredentialSave = true
        fixture.sessions.completeLogin(callback(state = url.parameters["state"]!!))
        assertNull(fixture.prefs.oauthSession.value)
        assertIs<BrowserLoginState.Error>(fixture.sessions.loginState.value)
        assertEquals(1, fixture.revocations)
    }

    @Test
    fun cancelledExchangeFinishesSavingRotatingCredentials() = runTest {
        val fixture = Fixture()
        fixture.sessions.startLogin()
        val url = io.ktor.http.Url(assertIs<BrowserLoginState.Waiting>(fixture.sessions.loginState.value).authorizationUrl)
        fixture.tokenStarted = CompletableDeferred()
        fixture.releaseToken = CompletableDeferred()
        val exchange = async { fixture.sessions.completeLogin(callback(state = url.parameters["state"]!!)) }
        fixture.tokenStarted!!.await()
        exchange.cancel()
        fixture.releaseToken!!.complete(Unit)
        exchange.join()
        assertEquals("refresh-1", fixture.prefs.oauthSession.value?.refreshToken)
    }

    @Test
    fun serverWithoutDiscoveryOffersApiKeyFallback() = runTest {
        val prefs = FakePhase2AppPreferences()
        val sessions = OAuthSessionManager(prefs, OAuthClient(MockEngine { respond("", HttpStatusCode.NotFound) }))
        sessions.startLogin()
        assertTrue(assertIs<BrowserLoginState.Error>(sessions.loginState.value).message.contains("API key"))
        assertNull(prefs.oauthSession.value)
    }

    private inner class Fixture {
        val prefs = FakePhase2AppPreferences()
        var refreshes = 0
        var exchanges = 0
        var revocations = 0
        var rejectApi = false
        var rejectRevoke = false
        var tokenError: String? = null
        var tokenStarted: CompletableDeferred<Unit>? = null
        var releaseToken: CompletableDeferred<Unit>? = null
        val apiTokens = mutableListOf<String?>()
        val engine = MockEngine { request ->
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            when (request.url.encodedPath) {
                "/api/v3/.well-known/oauth-authorization-server" -> respond(
                    """{"issuer":"$issuer","authorization_endpoint":"$issuer/oauth/authorize","token_endpoint":"$issuer/oauth/token","revocation_endpoint":"$issuer/oauth/revoke","code_challenge_methods_supported":["S256"],"token_endpoint_auth_methods_supported":["none"],"authorization_response_iss_parameter_supported":true}""", headers = json
                )
                "/api/v3/oauth/token" -> {
                    assertNull(request.headers[HttpHeaders.Authorization])
                    val fields = (request.body as FormDataContent).formData
                    assertEquals(OAUTH_CLIENT_ID, fields["client_id"])
                    assertNull(fields["client_secret"])
                    if (fields["grant_type"] == "refresh_token") {
                        refreshes++
                        assertEquals(prefs.oauthSession.value?.refreshToken, fields["refresh_token"])
                    } else {
                        exchanges++
                        assertEquals("authorization_code", fields["grant_type"])
                        assertEquals(OAUTH_REDIRECT_URI, fields["redirect_uri"])
                        assertEquals(43, fields["code_verifier"]?.length)
                    }
                    tokenStarted?.complete(Unit)
                    releaseToken?.await()
                    if (tokenError != null) respond("""{"error":"$tokenError"}""", HttpStatusCode.BadRequest, json)
                    else {
                        val n = refreshes + exchanges
                        respond("""{"access_token":"access-$n","refresh_token":"refresh-$n","token_type":"Bearer","expires_in":3600}""", headers = json)
                    }
                }
                "/api/v3/oauth/revoke" -> {
                    assertNull(request.headers[HttpHeaders.Authorization])
                    val fields = (request.body as FormDataContent).formData
                    assertEquals(OAUTH_CLIENT_ID, fields["client_id"])
                    assertTrue(fields["token"]!!.startsWith("refresh-"))
                    revocations++
                    respond("{}", if (rejectRevoke) HttpStatusCode.ServiceUnavailable else HttpStatusCode.OK, json)
                }
                "/api/v3/account/profile" -> {
                    apiTokens += request.headers[HttpHeaders.Authorization]
                    if (rejectApi) respond("{}", HttpStatusCode.Unauthorized, json)
                    else respond("""{"unique_id":"user-1","first_name":"Test","last_name":"User"}""", headers = json)
                }
                else -> error("Unexpected request path")
            }
        }
        val sessions = OAuthSessionManager(prefs, OAuthClient(engine)) { 10_000 }

        fun installSession(expired: Boolean = false) {
            prefs.apiKey.value = null
            prefs.oauthSession.value = OAuthSession("session", issuer, "access-old", "refresh-old", if (expired) 10_000 else 1_000_000)
        }
    }
}
