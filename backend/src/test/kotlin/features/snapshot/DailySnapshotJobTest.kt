package com.brawlpulse.api.features.snapshot

import com.brawlpulse.api.features.player.Player
import com.brawlpulse.api.features.player.PlayerRepository
import com.brawlpulse.api.infrastructure.brawlhalla.BrawlhallaDao
import com.brawlpulse.api.infrastructure.brawlhalla.NotFoundException
import com.brawlpulse.api.infrastructure.brawlhalla.ServerErrorException
import com.brawlpulse.api.infrastructure.brawlhalla.models.v1.PlayerStatsAllV1
import com.brawlpulse.api.infrastructure.brawlhalla.models.v1.PlayerStatsRanked1v1V1
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration

class DailySnapshotJobTest {

    private val playerRepository = mockk<PlayerRepository>()
    private val snapshotsRepository = mockk<DailySnapshotsRepository>(relaxed = true)
    private val bhClient = mockk<BrawlhallaDao>()
    // No real pauses in tests: three immediate retries on a 404.
    private val service = DailySnapshotsService(snapshotsRepository, bhClient, List(3) { Duration.ZERO })

    private fun job(concurrency: Int = 4) = DailySnapshotJob(playerRepository, service, concurrency, Duration.ZERO)

    private fun player(id: Int) = Player(id, 1000 + id, null, "player$id", OffsetDateTime.now())

    private fun all(brawlhallaId: Int) = PlayerStatsAllV1(brawlhallaId, "p$brawlhallaId", 500, 300, JsonArray(emptyList()))
    private fun ranked(brawlhallaId: Int) = PlayerStatsRanked1v1V1(brawlhallaId, "p$brawlhallaId", 40, 25, 2100, 2200)

    @Test
    fun `snapshot keeps all-modes wins and games and ranked 1v1 rating`() = runBlocking {
        coEvery { playerRepository.getAllPlayers() } returns listOf(player(1))
        coEvery { bhClient.getPlayerStatsAllV1(1001) } returns all(1001)
        coEvery { bhClient.getPlayerStatsRanked1v1V1(1001) } returns ranked(1001)
        val saved = slot<SnapshotStats>()
        coEvery { snapshotsRepository.addDailySnapshot(1, capture(saved)) } returns Unit

        job().runDailySnapshot()

        assertEquals(300, saved.captured.wins)
        assertEquals(500, saved.captured.games)
        assertEquals(2100, saved.captured.rating)
        assertEquals(2200, saved.captured.peakRating)
    }

    @Test
    fun `player without ranked 1v1 this season is saved with a 0 rating`() = runBlocking {
        coEvery { playerRepository.getAllPlayers() } returns listOf(player(1))
        coEvery { bhClient.getPlayerStatsAllV1(1001) } returns all(1001)
        coEvery { bhClient.getPlayerStatsRanked1v1V1(1001) } throws NotFoundException("Player not found")
        val saved = slot<SnapshotStats>()
        coEvery { snapshotsRepository.addDailySnapshot(1, capture(saved)) } returns Unit

        job().runDailySnapshot()

        assertEquals(0, saved.captured.rating)
        assertEquals(0, saved.captured.peakRating)
        assertEquals(300, saved.captured.wins)
    }

    @Test
    fun `a failing player does not stop the others`() = runBlocking {
        coEvery { playerRepository.getAllPlayers() } returns (1..5).map(::player)
        coEvery { bhClient.getPlayerStatsAllV1(any()) } answers { all(firstArg()) }
        coEvery { bhClient.getPlayerStatsAllV1(1003) } throws ServerErrorException("503")
        coEvery { bhClient.getPlayerStatsAllV1(1004) } throws NotFoundException("Player not found")
        coEvery { bhClient.getPlayerStatsRanked1v1V1(any()) } answers { ranked(firstArg()) }

        job().runDailySnapshot()

        coVerify(exactly = 3) { snapshotsRepository.addDailySnapshot(any(), any()) }
        coVerify(exactly = 0) { snapshotsRepository.addDailySnapshot(3, any()) }
        coVerify(exactly = 0) { snapshotsRepository.addDailySnapshot(4, any()) }
    }

    @Test
    fun `no more than concurrency players are in flight`() = runBlocking {
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()
        coEvery { playerRepository.getAllPlayers() } returns (1..40).map(::player)
        coEvery { bhClient.getPlayerStatsAllV1(any()) } coAnswers {
            val now = inFlight.incrementAndGet()
            maxInFlight.updateAndGet { maxOf(it, now) }
            delay(5)
            inFlight.decrementAndGet()
            all(firstArg())
        }
        coEvery { bhClient.getPlayerStatsRanked1v1V1(any()) } answers { ranked(firstArg()) }

        job(concurrency = 4).runDailySnapshot()

        assertEquals(4, maxInFlight.get())
        coVerify(exactly = 40) { snapshotsRepository.addDailySnapshot(any(), any()) }
    }

    @Test
    fun `a second run is skipped while one is in progress`() = runBlocking {
        val release = CompletableDeferred<Unit>()
        coEvery { playerRepository.getAllPlayers() } coAnswers { release.await(); emptyList() }
        val job = job()

        var firstResult = false
        val first = launch { firstResult = job.runDailySnapshot() }
        delay(50)
        val secondResult = job.runDailySnapshot()
        release.complete(Unit)
        first.join()

        assertFalse(secondResult)
        assertTrue(firstResult)
        coVerify(exactly = 1) { playerRepository.getAllPlayers() }
    }

    @Test
    fun `a spurious 404 on mode all is retried before giving up`() = runBlocking {
        coEvery { playerRepository.getAllPlayers() } returns listOf(player(1))
        coEvery { bhClient.getPlayerStatsAllV1(1001) } throwsMany
            listOf(NotFoundException("Player not found"), NotFoundException("Player not found")) andThen all(1001)
        coEvery { bhClient.getPlayerStatsRanked1v1V1(1001) } returns ranked(1001)

        job().runDailySnapshot()

        coVerify(exactly = 3) { bhClient.getPlayerStatsAllV1(1001) }
        coVerify(exactly = 1) { snapshotsRepository.addDailySnapshot(1, any()) }
    }

    @Test
    fun `a spurious 404 on ranked 1v1 does not store a 0 rating`() = runBlocking {
        coEvery { playerRepository.getAllPlayers() } returns listOf(player(1))
        coEvery { bhClient.getPlayerStatsAllV1(1001) } returns all(1001)
        coEvery { bhClient.getPlayerStatsRanked1v1V1(1001) } throws NotFoundException("Player not found") andThen ranked(1001)
        val saved = slot<SnapshotStats>()
        coEvery { snapshotsRepository.addDailySnapshot(1, capture(saved)) } returns Unit

        job().runDailySnapshot()

        assertEquals(2100, saved.captured.rating)
    }

    @Test
    fun `players failing the first pass are retried in a second pass`() = runBlocking {
        coEvery { playerRepository.getAllPlayers() } returns (1..3).map(::player)
        coEvery { bhClient.getPlayerStatsAllV1(any()) } answers { all(firstArg()) }
        // Fails the whole first pass (1 call + 3 retries), succeeds in the second.
        coEvery { bhClient.getPlayerStatsAllV1(1002) } throwsMany List(4) { NotFoundException("Player not found") } andThen all(1002)
        coEvery { bhClient.getPlayerStatsRanked1v1V1(any()) } answers { ranked(firstArg()) }

        job().runDailySnapshot()

        coVerify(exactly = 3) { snapshotsRepository.addDailySnapshot(any(), any()) }
        coVerify(exactly = 1) { snapshotsRepository.addDailySnapshot(2, any()) }
        coVerify(exactly = 5) { bhClient.getPlayerStatsAllV1(1002) }
    }

    @Test
    fun `resume only snapshots players without a snapshot since the date`() = runBlocking {
        val since = java.time.LocalDate.of(2026, 11, 25)
        coEvery { playerRepository.getPlayersWithoutSnapshotSince(since) } returns listOf(player(7))
        coEvery { bhClient.getPlayerStatsAllV1(1007) } returns all(1007)
        coEvery { bhClient.getPlayerStatsRanked1v1V1(1007) } returns ranked(1007)

        job().runDailySnapshot(resumeSince = since)

        coVerify(exactly = 0) { playerRepository.getAllPlayers() }
        coVerify(exactly = 1) { snapshotsRepository.addDailySnapshot(7, any()) }
    }
}
