package bg.car.enthusiast.online

import android.content.Context
import bg.car.enthusiast.cloud.Cloud
import bg.car.enthusiast.core.AutoFill
import bg.car.enthusiast.core.Found
import bg.car.enthusiast.data.Store
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Справка за винетка по номер: същата, която прави официалната страница check.bgtoll.bg (без код за сигурност). */
object BgToll {
    /** null = за номера няма винетка. Хвърля грешка, ако сайтът не отговори. Вика се извън главната нишка. */
    fun check(plate: String): Found? {
        val c = URL("https://check.bgtoll.bg/check/vignette/plate/BG/" + URLEncoder.encode(plate, "UTF-8"))
            .openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        c.setRequestProperty("Accept", "application/json")
        return try {
            if (c.responseCode != 200) error("BG TOLL отговори с ${c.responseCode}")
            AutoFill.vignette(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    /** На заден план: ако изтичаща винетка вече е подновена, срокът се обновява сам и няма излишно известие. */
    fun refresh(ctx: Context) {
        val store = Store(ctx)
        AutoFill.carsToRefresh(store.load()).forEach { car ->
            val found = runCatching { check(car.plate) }.getOrNull() ?: return@forEach
            val old = store.load()
            if (!AutoFill.isNewer(old, car.id, found)) return@forEach
            val new = store.update { AutoFill.apply(it, car.id, found, Store::newId) }
            Cloud.push(ctx, old, new)
        }
    }
}
