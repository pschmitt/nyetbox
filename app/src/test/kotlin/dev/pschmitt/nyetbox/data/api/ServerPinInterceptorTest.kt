package dev.pschmitt.nyetbox.data.api

import dev.pschmitt.nyetbox.data.repository.NetBoxCredentials
import dev.pschmitt.nyetbox.data.repository.ServerProfile
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Tag

/**
 * NBC-493: a pinned request goes to exactly its server, whichever one is active when it is sent.
 */
class ServerPinInterceptorTest {
    private lateinit var serverA: MockWebServer
    private lateinit var serverB: MockWebServer

    @Before
    fun setUp() {
        serverA = MockWebServer().apply { start() }
        serverB = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        serverA.shutdown()
        serverB.shutdown()
    }

    private fun profile(id: String, server: MockWebServer, token: String) =
        ServerProfile(
            id = id,
            displayName = id,
            baseUrl = server.url("/").toString().trimEnd('/'),
            token = token,
            cacheDatabaseName = "$id.db",
        )

    private fun client(active: () -> NetBoxCredentials, profiles: () -> List<ServerProfile>) =
        OkHttpClient.Builder()
            .addInterceptor(DynamicBaseUrlInterceptor({ false }, active, profiles))
            .addInterceptor(AuthInterceptor(active, profiles))
            .build()

    private fun request(pin: ServerPin?) =
        Request.Builder()
            .url("http://netbox.invalid/api/dcim/devices/")
            .apply { if (pin != null) tag(ServerPin::class.java, pin) }
            .build()

    @Test
    fun `a pinned request is sent to its own server even though another one is active`() {
        val a = profile("a", serverA, "token-a")
        val b = profile("b", serverB, "token-b")
        serverA.enqueue(MockResponse().setBody("{}"))
        // B is the active server by the time the request is sent.
        val client = client({ b.credentials }, { listOf(a, b) })

        client.newCall(request(ServerPin("a"))).execute().close()

        assertEquals(1, serverA.requestCount)
        assertEquals(0, serverB.requestCount)
        assertEquals("Token token-a", serverA.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `a connection that is tried reaches only its own server and is not saved`() {
        val a = profile("a", serverA, "token-a")
        serverB.enqueue(MockResponse().setBody("{}"))
        val tried = NetBoxCredentials(serverB.url("/").toString().trimEnd('/'), "token-b")
        val client = client({ a.credentials }, { listOf(a) })

        client.newCall(request(ServerPin.candidate(tried))).execute().close()

        assertEquals(0, serverA.requestCount)
        assertEquals("Token token-b", serverB.takeRequest().getHeader("Authorization"))
        assertEquals("ServerPin(serverId=candidate)", ServerPin.candidate(tried).toString())
    }

    @Test
    fun `an untagged request keeps using the active server`() {
        val a = profile("a", serverA, "token-a")
        val b = profile("b", serverB, "token-b")
        serverB.enqueue(MockResponse().setBody("{}"))
        val client = client({ b.credentials }, { listOf(a, b) })

        client.newCall(request(null)).execute().close()

        assertEquals(0, serverA.requestCount)
        assertEquals("Token token-b", serverB.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `a pinned request for a removed server fails without touching any server`() {
        val b = profile("b", serverB, "token-b")
        val client = client({ b.credentials }, { listOf(b) })

        val failure = runCatching { client.newCall(request(ServerPin("a"))).execute() }

        assertTrue(failure.exceptionOrNull() is ServerChangedIOException)
        assertEquals(0, serverA.requestCount)
        assertEquals(0, serverB.requestCount)
    }

    @Test
    fun `resolveCredentials falls back to the active credentials for untagged requests`() {
        val active = NetBoxCredentials("https://active.example", "t")

        val resolved = resolveCredentials(request(null), active, emptyList())

        assertEquals(active, resolved)
        assertNull(request(null).tag(ServerPin::class.java))
    }

    private interface TaggedApi {
        @GET("ping") suspend fun ping(@Tag server: ServerPin? = null): ResponseBody
    }

    @Test
    fun `retrofit passes the tag through, and a null tag is allowed`() = runBlocking {
        serverA.enqueue(MockResponse().setBody("ok"))
        serverA.enqueue(MockResponse().setBody("ok"))
        val seen = mutableListOf<ServerPin?>()
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    seen += chain.request().tag(ServerPin::class.java)
                    chain.proceed(chain.request())
                }
                .build()
        val api =
            Retrofit.Builder()
                .baseUrl(serverA.url("/"))
                .client(client)
                .build()
                .create(TaggedApi::class.java)

        api.ping().close()
        api.ping(ServerPin("a")).close()

        assertEquals(listOf(null, ServerPin("a")), seen)
    }
}
