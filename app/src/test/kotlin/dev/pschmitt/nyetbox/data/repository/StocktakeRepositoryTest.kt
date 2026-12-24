package dev.pschmitt.nyetbox.data.repository

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StocktakeRepositoryTest {
    private val prefs = FakeSharedPreferences()
    private val stocktakes = StocktakeRepository(prefs)
    private val lab = "https://lab.example"

    @Test
    fun `ticks survive a restart and belong to one rack of one server`() {
        stocktakes.save(lab, 4, setOf(1, 2))

        val restarted = StocktakeRepository(prefs)

        assertEquals(setOf(1, 2), restarted.found(lab, 4))
        assertEquals(emptySet<Int>(), restarted.found(lab, 5))
        assertEquals(emptySet<Int>(), restarted.found("https://other.example", 4))
    }

    @Test
    fun `finishing writes every found device once and starts afresh`() = runTest {
        stocktakes.save(lab, 4, setOf(1, 2))
        val written = mutableListOf<Int>()

        val result =
            stocktakes.finish(lab, 4, inRack = setOf(1, 2, 3)) {
                written += it
                Result.success(Unit)
            }

        assertEquals(2, result.getOrThrow())
        assertEquals(listOf(1, 2), written)
        assertEquals(emptySet<Int>(), stocktakes.found(lab, 4))
    }

    @Test
    fun `after an error only the rest is written`() = runTest {
        stocktakes.save(lab, 4, setOf(1, 2, 3))
        val written = mutableListOf<Int>()

        val failed =
            stocktakes.finish(lab, 4, inRack = setOf(1, 2, 3)) {
                if (it == 2) return@finish Result.failure(IllegalStateException())
                written += it
                Result.success(Unit)
            }
        assertTrue(failed.isFailure)
        assertEquals(setOf(2, 3), stocktakes.found(lab, 4))

        stocktakes.finish(lab, 4, inRack = setOf(1, 2, 3)) {
            written += it
            Result.success(Unit)
        }
        assertEquals(listOf(1, 2, 3), written)
    }

    @Test
    fun `a device moved out of the rack meanwhile gets no entry`() = runTest {
        stocktakes.save(lab, 4, setOf(1, 2))
        val written = mutableListOf<Int>()

        stocktakes.finish(lab, 4, inRack = setOf(1)) {
            written += it
            Result.success(Unit)
        }

        assertEquals(listOf(1), written)
        assertEquals(emptySet<Int>(), stocktakes.found(lab, 4))
    }

    @Test
    fun `finishing twice at once writes nothing twice`() = runTest {
        stocktakes.save(lab, 4, setOf(1, 2))
        val written = mutableListOf<Int>()

        List(2) {
                async {
                    stocktakes.finish(lab, 4, inRack = setOf(1, 2)) {
                        yield()
                        written += it
                        Result.success(Unit)
                    }
                }
            }
            .awaitAll()

        assertEquals(listOf(1, 2), written)
    }
}
