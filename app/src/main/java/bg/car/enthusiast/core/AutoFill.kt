package bg.car.enthusiast.core

import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Срок, прочетен от официален регистър. */
data class Found(val kind: Kind, val from: LocalDate?, val to: LocalDate)

/** Чете сроковете от отговорите на официалните регистри и ги записва при колата. */
object AutoFill {
    private val BG_DATE = Regex("""(?<!\d)(\d{1,2})[./-](\d{1,2})[./-](\d{4})(?!\d)""")
    private val ISO_DATE = Regex("""(?<!\d)(\d{4})-(\d{2})-(\d{2})(?!\d)""")

    /** Всички дати в текста, по реда им. */
    fun dates(text: String): List<LocalDate> {
        val bg = BG_DATE.findAll(text).map { m -> m.range.first to m.groupValues.let { Triple(it[3], it[2], it[1]) } }
        val iso = ISO_DATE.findAll(text).map { m -> m.range.first to m.groupValues.let { Triple(it[1], it[2], it[3]) } }
        return (bg + iso).sortedBy { it.first }
            .mapNotNull { (_, d) -> runCatching { LocalDate.of(d.first.toInt(), d.second.toInt(), d.third.toInt()) }.getOrNull() }
            .toList()
    }

    /** Отговорът на BG TOLL. null = няма винетка. Хвърля грешка, ако отговорът не е разпознат. */
    fun vignette(json: String): Found? {
        val j = JSONObject(json)
        val v = j.optJSONObject("vignette")
        if (v == null) {
            // Само изричното „няма винетка“ е отговор. Всичко друго е временна грешка на сайта.
            if (j.optJSONObject("status")?.optString("message").orEmpty().contains("noVignette", ignoreCase = true)) return null
            error("Неочакван отговор от BG TOLL")
        }
        fun date(name: String) = dates(v.optString(name + "Formated")).firstOrNull() ?: dates(v.optString(name)).firstOrNull()
        val to = date("validityDateTo") ?: error("Няма дата в отговора на BG TOLL")
        return Found(Kind.VIGNETTE, date("validityDateFrom"), to)
    }

    private val INSPECTION_TO = Regex("""(?:валиден\s+до|изтекъл\s+на)\s*:?\s*([\d./-]+)""", RegexOption.IGNORE_CASE)

    /** Резултатът на страницата на ИААА: „валиден до“ или „изтекъл на“. */
    fun inspection(pageText: String): Found? =
        INSPECTION_TO.find(pageText)?.let { dates(it.groupValues[1]).firstOrNull() }?.let { Found(Kind.INSPECTION, null, it) }

    /**
     * Период от страница без известен формат: крайната дата е най-късната бъдеща до около година напред,
     * а началната е най-ранната, от която до крайната има най-много година.
     * [ignore] са датите, които са били на страницата още преди проверката.
     */
    fun period(kind: Kind, pageText: String, ignore: Set<LocalDate>, today: LocalDate = LocalDate.now()): Found? {
        val all = dates(pageText).filter { it !in ignore }
        val to = all.filter { !it.isBefore(today) && ChronoUnit.DAYS.between(today, it) <= MAX_DAYS }.maxOrNull() ?: return null
        // Самата днешна дата е по-скоро „към дата“, а не край на застраховката.
        if (to == today && all.none { it.isBefore(today) }) return null
        val from = all.filter { it.isBefore(to) && it != today && ChronoUnit.DAYS.between(it, to) <= MAX_DAYS }.minOrNull()
        return Found(kind, from, to)
    }

    private const val MAX_DAYS = 370L

    fun current(d: Data, carId: Long, kind: Kind): Item? =
        d.items.filter { it.carId == carId && it.kind == kind }.maxByOrNull { it.to ?: LocalDate.MIN }

    /** Без потвърждение се записва само нов или по-късен срок, за да не се развали въведеното на ръка. */
    fun isNewer(d: Data, carId: Long, f: Found): Boolean {
        val old = current(d, carId, f.kind)?.to
        return old == null || f.to.isAfter(old)
    }

    /** Обновява съществуващия срок от този вид или добавя нов. Бележката остава, а цената важи само за стария период. */
    fun apply(d: Data, carId: Long, f: Found, newId: () -> Long): Data {
        if (d.cars.none { it.id == carId }) return d
        val old = current(d, carId, f.kind)
            ?: return d.copy(items = d.items + Item(newId(), carId, f.kind, from = f.from, to = f.to))
        val same = old.to == f.to
        val updated = old.copy(from = f.from ?: old.from.takeIf { same }, to = f.to, cost = old.cost.takeIf { same })
        return d.copy(items = d.items.map { if (it.id == old.id) updated else it })
    }

    /** Колите, чиято винетка изтича скоро или вече е изтекла: струва си да проверим дали не е подновена. */
    fun carsToRefresh(d: Data, today: LocalDate = LocalDate.now()): List<Car> = d.cars.filter { car ->
        val to = current(d, car.id, Kind.VIGNETTE)?.to
        car.plate.isNotBlank() && to != null && ChronoUnit.DAYS.between(today, to) <= d.settings.notifyDays
    }
}
