package dev.pclink.core.network

import app.cash.turbine.test
import dev.pclink.core.model.AppError
import dev.pclink.core.model.ErrorCode
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.TokenPair
import dev.pclink.core.model.UserDto
import dev.pclink.core.security.RefreshTokenStore
import dev.pclink.core.security.StoredSession
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class InMemoryStore(var value: StoredSession? = null) : RefreshTokenStore {
    override suspend fun read() = value
    override suspend fun write(session: StoredSession) { value = session }
    override suspend fun clear() { value = null }
}

class SessionManagerTest {
    private lateinit var server: MockWebServer
    private lateinit var store: InMemoryStore
    private lateinit var session: SessionManager
    private lateinit var api: PcLinkApi

    private fun tokenPair(access: String, refresh: String) = PcLinkJson.encodeToString(
        TokenPair.serializer(),
        TokenPair(access, "2026-12-03T12:15:00Z", refresh, "2027-01-03T12:00:00Z", "s1",
            UserDto("u1", "a@b.c", "Ana", true, "pt-BR", "2026-12-01T00:00:00Z")),
    )

    private fun problem(status: Int, code: String) = MockResponse().setResponseCode(status)
        .setHeader("Content-Type", "application/problem+json")
        .setBody("""{"type":"https://pclink.dev/errors/$code","title":"x","status":$status,"code":"$code"}""")

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        store = InMemoryStore(StoredSession("refresh-1", "s1", "u1"))
        val media = "application/json".toMediaType()
        val base = OkHttpClient()
        val refreshApi = Retrofit.Builder().baseUrl(server.url("/api/v1/")).client(base)
            .addConverterFactory(PcLinkJson.asConverterFactory(media)).build().create(AuthRefreshApi::class.java)
        session = SessionManager(store, refreshApi)
        val authed = base.newBuilder().addInterceptor(AuthInterceptor(session)).authenticator(TokenAuthenticator(session)).build()
        api = Retrofit.Builder().baseUrl(server.url("/api/v1/")).client(authed)
            .addConverterFactory(PcLinkJson.asConverterFactory(media)).build().create(PcLinkApi::class.java)
    }

    @After
    fun tearDown() { server.shutdown() }

    @Test
    fun `401 triggers a single refresh, rotates the stored refresh token and retries`() = runTest {
        session.onLogin(PcLinkJson.decodeFromString(TokenPair.serializer(), tokenPair("access-old", "refresh-1")))
        server.enqueue(problem(401, "TOKEN_EXPIRED"))
        server.enqueue(MockResponse().setBody(tokenPair("access-new", "refresh-2")))
        server.enqueue(MockResponse().setBody("[]"))

        val result = apiCall { api.devices() }

        assertTrue(result is dev.pclink.core.model.AppResult.Success)
        assertEquals("Bearer access-old", server.takeRequest().getHeader("Authorization"))
        val refreshReq = server.takeRequest()
        assertEquals("/api/v1/auth/refresh", refreshReq.path)
        assertTrue(refreshReq.body.readUtf8().contains("refresh-1"))
        assertEquals("Bearer access-new", server.takeRequest().getHeader("Authorization"))
        assertEquals("refresh-2", store.value!!.refreshToken)
        assertEquals("access-new", session.currentAccessToken())
    }

    @Test
    fun `concurrent refreshes with the same stale token rotate only once`() = runTest {
        server.enqueue(MockResponse().setBody(tokenPair("access-new", "refresh-2")))
        val outcomes = (1..5).map { async { session.refresh(null) } }.awaitAll()
        assertTrue(outcomes.all { it == RefreshOutcome.Refreshed("access-new") })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `TOKEN_REUSED on refresh logs out and clears stored credentials`() = runTest {
        session.restore()
        session.logouts.test {
            server.enqueue(problem(401, "TOKEN_REUSED"))
            val outcome = session.refresh(null)
            assertEquals(RefreshOutcome.LoggedOut(LogoutReason.TOKEN_REUSED), outcome)
            assertEquals(LogoutReason.TOKEN_REUSED, awaitItem())
        }
        assertNull(store.value)
        assertNull(session.currentAccessToken())
        assertEquals(AuthState.LoggedOut, session.state.value)
    }

    @Test
    fun `server error on refresh keeps the session`() = runTest {
        session.restore()
        server.enqueue(problem(503, "INTERNAL"))
        val outcome = session.refresh(null)
        assertTrue(outcome is RefreshOutcome.Failed)
        assertEquals(ErrorCode.INTERNAL, ((outcome as RefreshOutcome.Failed).error as AppError.Api).code)
        assertEquals("refresh-1", store.value!!.refreshToken)
        assertTrue(session.isLoggedIn)
    }

    @Test
    fun `problem details map to stable codes with field errors`() {
        val e = ErrorMapper.fromHttp(400, """{"status":400,"code":"VALIDATION_FAILED","detail":"bad","errors":{"email":"invalid"}}""")
        assertEquals(ErrorCode.VALIDATION_FAILED, e.code)
        assertEquals("invalid", e.fieldErrors["email"])
        assertEquals(ErrorCode.RATE_LIMITED, ErrorMapper.fromHttp(429, "not json").code)
    }

    @Test
    fun `websocket url uses ticket and ws scheme`() {
        val c = NetworkConfig("https://api.example.com/", "1.0", "o/r", false)
        assertEquals("wss://api.example.com/ws?ticket=abc%2B1", c.webSocketUrl("abc+1"))
        assertEquals("http://10.0.2.2:8080/api/v1/", NetworkConfig("http://10.0.2.2:8080", "1", "o/r", false).apiBaseUrl)
    }
}
