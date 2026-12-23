package hu.runnerapp

import hu.runnerapp.data.*
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DataTest {
    private val app = testApp
    private val repo = app.repo

    private fun response(changes: String = "{}", time: String = "2026-01-01T00:00:00.000000Z", more: Boolean = false) = MockResponse().setHeader("Content-Type", "application/json").setBody("""{"server_time":"$time","changes":$changes,"has_more":$more}""")

    @Test fun `a Room tablai megegyeznek a kozos semaval`() {
        val schema = Json.parseToJsonElement(File(System.getProperty("shared.dir")!!, "schema.json").readText()).jsonObject.getValue("tables").jsonObject
        assertEquals(schema.keys, SYNC_TABLES.toSet())
        for ((t, cols) in schema) {
            val have = repo.db.openHelper.readableDatabase.query("PRAGMA table_info(`$t`)").use { c -> buildMap { while (c.moveToNext()) put(c.getString(1), c.getString(2)) } }
            assertEquals(t, cols.jsonObject.mapValues { mapOf("text" to "TEXT", "int" to "INTEGER", "real" to "REAL").getValue(it.value.jsonPrimitive.content) } + mapOf("id" to "TEXT", "updated_at" to "TEXT", "deleted" to "INTEGER", "dirty" to "INTEGER"), have)
        }
    }

    @Test fun `a seed betoltodik es nem szamit modositasnak`() = runBlocking {
        repo.seed()
        assertTrue(repo.dao.exercises().first().size >= 150)
        assertTrue(repo.dao.foods().first().size >= 300)
        assertEquals(uid("template", "A"), repo.dao.templates().first().first { it.name == "Otthoni teljes test A" }.id)
        assertEquals(0, SYNC_TABLES.sumOf { repo.db.dirtyRows(it, 500).size })
    }

    @Test fun `mentesnel az updated_at mindig no`() = runBlocking {
        val d = Daily(date = "2026-01-01", updated_at = "2099-01-01T00:00:00.000000Z")
        repo.save(d)
        assertEquals("2099-01-01T00:00:00.000001Z", repo.dao.daily().first().single().updated_at)
    }

    @Test fun `szinkron feltolt letolt es torol`() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            repo.saveWeight(90.0, "2026-01-02")
            app.settings.update { it.copy(serverUrl = "${server.hostName}:${server.port}", token = "titok") }
            server.enqueue(response("""{"daily":[{"id":"x","updated_at":"2026-01-01T00:00:00.000000Z","deleted":0,"date":"2026-01-01","weight_kg":91,"note":null,"ismeretlen":1}]}""", more = true))
            server.enqueue(response("""{"daily":[{"id":"x","updated_at":"2026-01-01T00:00:01.000000Z","deleted":1,"date":"2026-01-01","weight_kg":91}]}""", "2026-01-01T00:00:05.000000Z"))
            assertEquals(SyncResult.Ok(1, 2), app.sync.sync())
            val r1 = server.takeRequest()
            assertEquals("Bearer titok", r1.getHeader("Authorization"))
            assertEquals("/api/sync", r1.path)
            val body = Json.parseToJsonElement(r1.body.readUtf8()).jsonObject
            val row = body.getValue("changes").jsonObject.getValue("daily").jsonArray.single().jsonObject
            assertEquals(90.0, row.getValue("weight_kg").jsonPrimitive.double, 0.0)
            assertFalse("dirty" in row)
            assertEquals("2026-01-01T00:00:00.000000Z", Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject.getValue("since").jsonPrimitive.content)
            assertEquals("2026-01-01T00:00:05.000000Z", app.settings.value.since)
            assertEquals(listOf("2026-01-02"), repo.dao.daily().first().map { it.date })
            assertEquals(0, repo.db.dirtyRows("daily", 10).size)
        } finally { server.shutdown() }
    }

    @Test fun `helyi ujabb modositast a szerver nem ir felul`() = runBlocking {
        repo.saveWeight(90.0, "2026-01-02")
        val id = repo.dao.daily().first().single().id
        repo.db.writeRows("daily", listOf(buildJsonObject { put("id", id); put("updated_at", "2020-01-01T00:00:00.000000Z"); put("deleted", 0); put("date", "2026-01-02"); put("weight_kg", 80) }))
        assertEquals(90.0, repo.dao.daily().first().single().weight_kg!!, 0.0)
    }

    @Test fun `nem elerheto PC eseten csendben kihagyja`() = runBlocking {
        app.settings.update { it.copy(serverUrl = "127.0.0.1:1", token = "x") }
        setNetwork(app, true); assertEquals(SyncResult.Offline, app.sync.sync())
        assertEquals("", app.settings.value.lastSyncError)
    }

    @Test fun `hianyos oraadatbol nem lesz zona es kadencia`() = runBlocking {
        val id = repo.saveRun(Run(start_time = "${today()}T08:00:00.000Z", end_time = "${today()}T08:28:41.000Z", distance_m = 5070.0, duration_s = 1721.0, moving_time_s = 1721.0, avg_cadence = 6.0, steps = 185, run_type = "EASY", source = "HEALTH_CONNECT"), emptyList(),
            (0..90).map { hu.runnerapp.health.Sample(1740.0 + it * 14, 118.0) })
        val v = repo.runView(id)!!
        assertNull(v.metrics.zonesS); assertNull(v.metrics.avgCadence); assertNull(v.metrics.strideM); assertNull(repo.dao.run(id).first()!!.avg_cadence)
    }

    @Test fun `rossz token hibat ad`() = runBlocking {
        val server = MockWebServer().apply { start(); enqueue(MockResponse().setResponseCode(401)) }
        try {
            app.settings.update { it.copy(serverUrl = server.url("/").toString(), token = "x") }
            assertTrue(app.sync.sync() is SyncResult.Error)
        } finally { server.shutdown() }
    }
}
