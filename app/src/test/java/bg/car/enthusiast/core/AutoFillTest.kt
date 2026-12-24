package bg.car.enthusiast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AutoFillTest {
    private val today = LocalDate.of(2026, 12, 24)
    private val car = Car(1, "Кола", "CA0000AA")
    private fun d(y: Int, m: Int, day: Int) = LocalDate.of(y, m, day)

    @Test fun vignetteUsesFormattedDates() {
        val f = AutoFill.vignette(
            """{"ok":true,"status":{"code":200},"vignette":{"validityDateFromFormated":"05.03.2026 00:00:00",
               "validityDateToFormated":"04.03.2027 23:59:59","validityDateTo":"2027-03-04T21:59:59"}}""",
        )
        assertEquals(Found(Kind.VIGNETTE, d(2026, 3, 5), d(2027, 3, 4)), f)
    }

    /** Истинският отговор за номер без винетка. */
    @Test fun noVignette() =
        assertNull(AutoFill.vignette("""{"vignette":null,"ok":false,"status":{"code":500,"message":"public.ui.ok.noVignette"}}"""))

    @Test fun otherErrorIsNotNoVignette() {
        assertThrows(IllegalStateException::class.java) {
            AutoFill.vignette("""{"vignette":null,"ok":false,"status":{"code":500,"message":"public.ui.error"}}""")
        }
    }

    @Test fun inspectionValidAndExpired() {
        assertEquals(d(2027, 5, 10), AutoFill.inspection("Има валиден периодичен технически преглед!\nВАЛИДЕН ДО\n10.05.2027")?.to)
        assertEquals(d(2026, 1, 2), AutoFill.inspection("изтекъл на 2026-01-02")?.to)
        assertNull(AutoFill.inspection("Проверка за валиден периодичен технически преглед"))
    }

    @Test fun periodIgnoresOldPageDatesAndToday() {
        val text = "Новина 01.02.2027. Към 24.12.2026 г. Начало 15.06.2026 Край 14.06.2027"
        assertEquals(Found(Kind.CIVIL, d(2026, 6, 15), d(2027, 6, 14)), AutoFill.period(Kind.CIVIL, text, setOf(d(2027, 2, 1)), today))
        assertNull(AutoFill.period(Kind.CIVIL, "Към 24.12.2026 няма застраховка", emptySet(), today))
        assertNull(AutoFill.period(Kind.CIVIL, "изтекла 01.12.2026", emptySet(), today))
    }

    @Test fun applyAddsThenUpdatesSameItem() {
        val added = AutoFill.apply(Data(cars = listOf(car)), 1, Found(Kind.CIVIL, null, d(2027, 1, 1))) { 7 }
        assertEquals(listOf(Item(7, 1, Kind.CIVIL, to = d(2027, 1, 1))), added.items)
        val noted = added.copy(items = added.items.map { it.copy(note = "ДЗИ", cost = 200.0) })
        val next = AutoFill.apply(noted, 1, Found(Kind.CIVIL, d(2027, 1, 2), d(2028, 1, 1))) { 8 }
        assertEquals(listOf(Item(7, 1, Kind.CIVIL, from = d(2027, 1, 2), to = d(2028, 1, 1), note = "ДЗИ")), next.items)
        assertFalse(AutoFill.isNewer(next, 1, Found(Kind.CIVIL, null, d(2027, 1, 1))))
    }

    @Test fun refreshOnlyExpiringVignettes() {
        fun data(to: LocalDate?) = Data(cars = listOf(car), items = listOf(Item(1, 1, Kind.VIGNETTE, to = to)))
        assertTrue(AutoFill.carsToRefresh(data(d(2026, 12, 26)), today).isNotEmpty())
        assertTrue(AutoFill.carsToRefresh(data(d(2026, 12, 1)), today).isNotEmpty())
        assertTrue(AutoFill.carsToRefresh(data(d(2027, 6, 1)), today).isEmpty())
        assertTrue(AutoFill.carsToRefresh(Data(cars = listOf(car)), today).isEmpty())
    }
}
