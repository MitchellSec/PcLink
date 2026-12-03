package dev.pclink.core.data

import dev.pclink.core.data.repo.DefaultCommandsRepository
import dev.pclink.core.data.repo.DefaultUpdatesRepository
import dev.pclink.core.data.repo.UpdateCheck
import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.CommandStatus
import dev.pclink.core.model.CommandType
import dev.pclink.core.model.GitHubReleaseDto
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.WsEnvelope
import dev.pclink.core.network.GitHubApi
import dev.pclink.core.network.NetworkConfig
import dev.pclink.core.network.PcLinkApi
import dev.pclink.core.network.RealtimeChannel
import dev.pclink.core.network.RealtimeState
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class RepositoriesTest {
    private lateinit var server: MockWebServer
    private val media = "application/json".toMediaType()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private inline fun <reified T> retrofit(path: String): T = Retrofit.Builder().baseUrl(server.url(path))
        .client(OkHttpClient()).addConverterFactory(PcLinkJson.asConverterFactory(media)).build().create(T::class.java)

    private fun fakeRealtime(): RealtimeChannel = mockk(relaxed = true) {
        every { events } returns MutableSharedFlow<WsEnvelope>()
        every { state } returns MutableStateFlow(RealtimeState.CONNECTED)
    }

    @Test
    fun `update check handles 404 as no releases`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        val repo = DefaultUpdatesRepository(retrofit<GitHubApi>("/"), NetworkConfig("http://x", "0.1.0", "owner/repo", false))
        assertEquals(AppResult.Success(UpdateCheck.NoReleases), repo.check("0.1.0"))
        assertEquals("/repos/owner/repo/releases/latest", server.takeRequest().path)
    }

    @Test
    fun `update check compares semantic versions`() {
        assertTrue(DefaultUpdatesRepository.isNewer("0.2.0", "0.1.9"))
        assertFalse(DefaultUpdatesRepository.isNewer("0.1.0", "0.1.0"))
        assertTrue(DefaultUpdatesRepository.compare("0.1.0", GitHubReleaseDto("v1.0.0", html_url = "u")) is UpdateCheck.Available)
    }

    @Test
    fun `command execution polls until a terminal status and sends a unique nonce`() = runBlocking {
        val base = """{"id":"c1","deviceId":"d1","type":"POWER_LOCK","params":{},"createdAt":"t","expiresAt":"t""""
        server.enqueue(MockResponse().setResponseCode(202).setBody("$base,\"status\":\"PENDING\"}"))
        server.enqueue(MockResponse().setBody("$base,\"status\":\"RUNNING\"}"))
        server.enqueue(MockResponse().setBody("$base,\"status\":\"SUCCEEDED\",\"result\":{}}"))
        val repo = DefaultCommandsRepository(retrofit<PcLinkApi>("/api/v1/"), fakeRealtime()).apply { pollIntervalMillis = 10 }
        val r = repo.execute("d1", CommandType.POWER_LOCK)
        assertEquals(CommandStatus.SUCCEEDED, (r as AppResult.Success).value.status)
        val post = server.takeRequest()
        assertEquals("/api/v1/devices/d1/commands", post.path)
        val body = post.body.readUtf8()
        assertTrue(body.contains("\"type\":\"POWER_LOCK\"") && Regex("\"nonce\":\"[0-9a-f]{32}\"").containsMatchIn(body))
    }

    @Test
    fun `command execution times out`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(202).setBody(
            """{"id":"c1","deviceId":"d1","type":"POWER_LOCK","status":"PENDING"}"""))
        repeat(20) { server.enqueue(MockResponse().setBody("""{"id":"c1","deviceId":"d1","type":"POWER_LOCK","status":"RUNNING"}""")) }
        val repo = DefaultCommandsRepository(retrofit<PcLinkApi>("/api/v1/"), fakeRealtime()).apply {
            pollIntervalMillis = 20; timeoutMillis = 150
        }
        assertEquals(AppResult.Failure(AppError.Timeout), repo.execute("d1", CommandType.POWER_LOCK))
    }
}
