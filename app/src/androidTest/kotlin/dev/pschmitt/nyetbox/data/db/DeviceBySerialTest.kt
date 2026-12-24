package dev.pschmitt.nyetbox.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pschmitt.nyetbox.data.api.dto.DeviceDto
import dev.pschmitt.nyetbox.data.repository.toEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceBySerialTest {
    @Test
    fun wholeSerialNumbersMatchWhateverTheirCaseAndSurroundingSpaces() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = database.deviceDao()
            dao.upsertAll(
                listOf(
                        DeviceDto(id = 1, name = "b", serial = "FOC1234X0AB"),
                        DeviceDto(id = 2, name = "A", serial = " foc1234x0ab "),
                        DeviceDto(id = 3, name = "longer", serial = "FOC1234X0AB1"),
                        DeviceDto(id = 4, name = "empty", serial = ""),
                        DeviceDto(id = 5, name = "none"),
                    )
                    .map { it.toEntity() }
            )

            assertEquals(listOf(2, 1), dao.getBySerial("Foc1234x0aB ").map { it.id })
            assertEquals(emptyList<Int>(), dao.getBySerial("FOC1234").map { it.id })
            assertEquals(emptyList<Int>(), dao.getBySerial("FOC%").map { it.id })
        } finally {
            database.close()
        }
    }
}
