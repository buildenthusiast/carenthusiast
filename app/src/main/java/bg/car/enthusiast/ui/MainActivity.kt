package bg.car.enthusiast.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bg.car.enthusiast.core.Texts
import androidx.compose.material3.Icon
import bg.car.enthusiast.BuildConfig
import bg.car.enthusiast.R
import bg.car.enthusiast.cloud.Cloud
import bg.car.enthusiast.core.Data
import bg.car.enthusiast.core.Due
import bg.car.enthusiast.core.Level
import bg.car.enthusiast.core.Rules
import bg.car.enthusiast.data.Json
import bg.car.enthusiast.data.Store
import bg.car.enthusiast.update.Updater
import bg.car.enthusiast.work.Notifier
import bg.car.enthusiast.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Намерената нова версия, обща за целия екран. */
object UpdateState {
    var release by mutableStateOf<Updater.Release?>(null)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
        Scheduler.schedule(this, store.load().settings, replace = false)
        setContent {
            CarTheme {
                Surface(Modifier.fillMaxSize().safeDrawingPadding()) { App(store) }
            }
        }
    }
}

@Composable
fun App(store: Store) {
    var data by remember { mutableStateOf(store.load()) }
    var tab by remember { mutableIntStateOf(0) }
    var carId by remember { mutableStateOf<Long?>(null) }
    // Току-що добавена кола: сроковете ѝ се попълват сами по номера.
    var justAdded by remember { mutableStateOf<Long?>(null) }
    val ctx = LocalContext.current
    var garage by remember { mutableStateOf(Cloud.garageId(ctx)) }
    val change: (((Data) -> Data)) -> Unit = { block ->
        val old = data
        data = store.update(block)
        Cloud.push(ctx, old, data)
    }
    // При всяко отваряне проверяваме дали някой не е споделил гаража си с нас.
    LaunchedEffect(Unit) {
        if (Cloud.email != null) garage = runCatching { Cloud.connect(ctx) }.getOrDefault(garage)
    }
    DisposableEffect(garage) {
        val stop = Cloud.listen(ctx) { data = it }
        onDispose { stop() }
    }

    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val car = if (carId == Rules.PERSONAL_ID) Rules.PERSONAL else data.cars.firstOrNull { it.id == carId }
    if (car != null) {
        BackHandler { carId = null }
        CarScreen(car, data, change, fillNow = car.id == justAdded, onFillStarted = { justAdded = null }, onBack = { carId = null })
        return
    }

    Column {
        BrandHeader()
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            UpdateBanner()
            when (tab) {
                0 -> Upcoming(data, onOpen = { carId = it }, onCars = { tab = 1 })
                1 -> Cars(data, change, onOpen = { carId = it }, onAdded = { justAdded = it; carId = it })
                else -> SettingsScreen(data, change, garage) { garage = it }
            }
        }
        NavigationBar(containerColor = Ink, tonalElevation = 0.dp) {
            listOf(
                Triple("Предстоящи", Icons.Filled.DateRange, 0),
                Triple("Автомобили", Icons.AutoMirrored.Filled.List, 1),
                Triple("Настройки", Icons.Filled.Settings, 2),
            ).forEach { (label, icon, i) ->
                NavigationBarItem(
                    selected = tab == i,
                    onClick = { tab = i },
                    icon = { Icon(icon, null) },
                    label = { Text(label) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Accent,
                        selectedTextColor = Accent,
                        indicatorColor = AccentBg,
                        unselectedIconColor = Muted,
                        unselectedTextColor = Muted,
                    ),
                )
            }
        }
    }
}

/** Всички срокове от всички коли, най-спешните най-отгоре. */
@Composable
private fun Upcoming(data: Data, onOpen: (Long) -> Unit, onCars: () -> Unit) {
    if (data.cars.isEmpty() && data.items.none { it.carId == Rules.PERSONAL_ID }) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Още няма автомобили.", style = MaterialTheme.typography.titleMedium)
                Text("Добави кола с регистрационния ѝ номер и винетката, гражданската и прегледът се попълват от официалните регистри. Ще те подсещам ${data.settings.notifyDays} дни преди всеки от тях.")
                Button(onClick = onCars) { Text("Добави автомобил") }
            }
        }
        return
    }
    val all = Rules.all(data)
    if (all.isEmpty()) {
        Text("Няма въведени срокове. Отвори колата в „Автомобили“ и добави винетка, гражданска и т.н.")
        return
    }
    val hero = all.firstOrNull { it.car.id != Rules.PERSONAL_ID }?.car ?: data.cars.firstOrNull()
    if (hero != null) CarHero(hero, Modifier.clickable { onOpen(hero.id) })
    val urgent = all.filter { it.level == Level.EXPIRED || it.level == Level.SOON }
    val multi = data.cars.size > 1 || all.any { it.car.id == Rules.PERSONAL_ID }
    if (urgent.isNotEmpty()) {
        SectionLabel("Внимание")
        urgent.forEach { DueCard(it, showCar = multi) { onOpen(it.car.id) } }
    }
    val rest = all - urgent.toSet()
    if (rest.isNotEmpty()) {
        SectionLabel("Предстоящи")
        rest.forEach { DueCard(it, showCar = multi) { onOpen(it.car.id) } }
    }
}

@Composable
fun DueCard(d: Due, showCar: Boolean, onClick: () -> Unit) {
    val urgent = d.level == Level.EXPIRED || d.level == Level.SOON
    val (bg, line) = when (d.level) {
        Level.EXPIRED -> RedBg to RedLine
        Level.SOON -> GoldBg to GoldLine
        else -> CardBg to CardBg
    }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = bg),
        border = BorderStroke(1.dp, line),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(d.item.name, fontSize = 16.sp, fontWeight = if (urgent) FontWeight.Bold else FontWeight.Medium)
                if (showCar) Text(d.car.title, color = Muted, fontSize = 13.sp)
                Text(d.text, color = if (urgent) levelColor(d.level).copy(alpha = 0.85f) else Muted, fontSize = 13.sp)
            }
            Text(
                Texts.short(d),
                color = if (urgent) levelColor(d.level) else Muted,
                fontSize = if (urgent) 26.sp else 16.sp,
                fontWeight = if (urgent) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
}

@Composable
private fun Cars(data: Data, change: ((Data) -> Data) -> Unit, onOpen: (Long) -> Unit, onAdded: (Long) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    val all = Rules.all(data)
    // Най-отгоре е колата с най-скоро изтичащ срок.
    val cars = data.cars.sortedBy { car -> all.filter { it.car.id == car.id }.minOfOrNull { it.urgency } ?: Long.MAX_VALUE }
    cars.forEach { car ->
        val dues = all.filter { it.car.id == car.id }
        val worst = dues.firstOrNull()
        CarHero(car, Modifier.clickable { onOpen(car.id) }) {
            val bad = dues.count { it.level == Level.EXPIRED }
            val soon = dues.count { it.level == Level.SOON }
            when {
                bad > 0 -> Text("Изтекли: $bad", color = Red, fontWeight = FontWeight.Bold)
                soon > 0 -> Text("Изтичат скоро: $soon", color = Gold, fontWeight = FontWeight.Bold)
                worst != null -> Text("Най-близко: ${worst.item.name} – ${Texts.short(worst)}", color = Muted)
                else -> Text("Няма въведени срокове", color = Muted, fontSize = 13.sp)
            }
        }
    }
    Button(onClick = { adding = true }, Modifier.fillMaxWidth()) { Text("Добави автомобил") }
    PersonalCard(all.filter { it.car.id == Rules.PERSONAL_ID }) { onOpen(Rules.PERSONAL_ID) }
    if (adding) {
        CarDialog(null, onDismiss = { adding = false }) { car ->
            change { it.copy(cars = it.cars + car) }
            adding = false
            onAdded(car.id)
        }
    }
}

@Composable
private fun UpdateBanner() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var file by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        if (UpdateState.release == null) UpdateState.release = withContext(Dispatchers.IO) { runCatching { Updater.latest() }.getOrNull() }?.takeIf { Updater.isNewer(it) }
    }
    val r = UpdateState.release ?: return
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = GoldBg), border = BorderStroke(1.dp, GoldLine)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Има нова версия ${r.versionName}", style = MaterialTheme.typography.titleMedium)
            if (r.notes.isNotBlank()) Text(r.notes, style = MaterialTheme.typography.bodySmall)
            progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            if (error.isNotEmpty()) Text(error, color = Red)
            Button(onClick = {
                val f = file
                if (!Updater.canInstall(ctx)) {
                    Updater.askInstallPermission(ctx)
                } else if (f != null) {
                    Updater.install(ctx, f)
                } else {
                    error = ""
                    progress = 0f
                    scope.launch {
                        try {
                            val downloaded = withContext(Dispatchers.IO) { Updater.download(ctx, r) { p -> progress = p } }
                            file = downloaded
                            Updater.install(ctx, downloaded)
                        } catch (e: Exception) {
                            error = "Грешка: ${e.message ?: e}"
                        } finally {
                            progress = null
                        }
                    }
                }
            }, enabled = progress == null) {
                Text(
                    when {
                        !Updater.canInstall(ctx) -> "Разреши инсталиране"
                        file != null -> "Инсталирай"
                        else -> "Изтегли и инсталирай"
                    },
                )
            }
        }
    }
}

@Composable
private fun SettingsScreen(data: Data, change: ((Data) -> Data) -> Unit, garage: String?, onGarage: (String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Account(garage, onGarage)
    HorizontalDivider()
    var s by remember { mutableStateOf(data.settings) }
    var message by remember { mutableStateOf("") }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            message = runCatching {
                ctx.contentResolver.openOutputStream(uri)!!.use { it.write(Json.write(data).toByteArray()) }
                "Данните са записани във файла."
            }.getOrElse { "Грешка: ${it.message}" }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            message = runCatching {
                val text = ctx.contentResolver.openInputStream(uri)!!.use { it.bufferedReader().readText() }
                val d = Json.parse(text)
                change { d.copy(settings = it.settings) }
                "Заредени: ${d.cars.size} коли, ${d.items.size} срока, ${d.repairs.size} ремонта."
            }.getOrElse { "Грешка: файлът не е разпознат." }
        }
    }

    Text("Известия", style = MaterialTheme.typography.titleMedium)
    Dropdown("Подсещай преди изтичане", s.notifyDays, listOf(1, 2, 3, 5, 7, 10, 14, 21, 30), { bg.car.enthusiast.core.Texts.days(it.toLong()) + " преди" }) {
        s = s.copy(notifyDays = it)
    }
    Dropdown("Час на известието", s.notifyHour, (6..22).toList(), { "%02d:00".format(it) }) {
        s = s.copy(notifyHour = it)
    }
    Dropdown("Подсещай за обслужване", s.kmWarn, listOf(300, 500, 1000, 1500, 2000, 3000), { bg.car.enthusiast.core.Texts.km(it) + " преди" }) {
        s = s.copy(kmWarn = it)
    }
    if (BuildConfig.SELF_UPDATE) Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = s.autoUpdate, onCheckedChange = { s = s.copy(autoUpdate = it) })
        Text("Известие при нова версия")
    }
    Button(onClick = {
        change { it.copy(settings = s.copy(notifiedVersion = it.settings.notifiedVersion)) }
        Scheduler.schedule(ctx, s, replace = true)
        message = "Настройките са запазени."
    }, Modifier.fillMaxWidth()) { Text("Запази") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            scope.launch {
                val n = withContext(Dispatchers.IO) { Notifier.checkDue(ctx) }
                if (n == 0) Notifier.test(ctx)
                message = if (n == 0) "Няма изтичащи срокове. Изпратих пробно известие." else "Изпратени известия: $n"
            }
        }) { Text("Провери сега") }
    }

    HorizontalDivider()
    Text("Архив", style = MaterialTheme.typography.titleMedium)
    Text(
        "Данните се пазят на телефона. Запиши ги във файл (например в Google Drive), за да ги пренесеш на друг телефон.",
        style = MaterialTheme.typography.bodySmall,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { export.launch("car-enthusiast.json") }) { Text("Запиши във файл") }
        OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "*/*")) }) { Text("Зареди от файл") }
    }

    HorizontalDivider()
    Text("Версия", style = MaterialTheme.typography.titleMedium)
    Text("BE Auto ${BuildConfig.VERSION_NAME}")
    if (BuildConfig.SELF_UPDATE) OutlinedButton(onClick = {
        message = "Проверка…"
        scope.launch {
            message = try {
                val r = withContext(Dispatchers.IO) { Updater.latest() }
                when {
                    r == null -> "Още няма издадена версия в GitHub."
                    Updater.isNewer(r) -> {
                        UpdateState.release = r
                        "Има нова версия ${r.versionName}. Натисни „Изтегли и инсталирай“ най-горе."
                    }
                    else -> "Имаш последната версия."
                }
            } catch (e: Exception) {
                "Грешка: ${e.message ?: e}"
            }
        }
    }) { Text("Провери за нова версия") }
    if (message.isNotEmpty()) Text(message)
}

/** Вход с Google и споделяне на колите с други хора. */
@Composable
private fun Account(garage: String?, onGarage: (String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var members by remember { mutableStateOf<List<String>>(emptyList()) }
    var newMail by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    val me = Cloud.email

    fun act(block: suspend () -> String) {
        busy = true
        message = ""
        scope.launch {
            message = try {
                block()
            } catch (e: Exception) {
                "Грешка: ${e.message ?: e}"
            }
            members = runCatching { Cloud.members(ctx) }.getOrDefault(members)
            busy = false
        }
    }

    LaunchedEffect(garage) {
        members = runCatching { Cloud.members(ctx) }.getOrDefault(emptyList())
    }

    Text("Профил и споделяне", style = MaterialTheme.typography.titleMedium)
    if (me == null || garage == null) {
        Text(
            "Влез с Google, за да се пазят колите в облака и да ги споделиш със семейството. " +
                "Всички, които добавиш, виждат и променят едни и същи коли и получават известията.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = {
            act {
                val mail = if (Cloud.email == null) Cloud.signIn(ctx) else Cloud.email!!
                onGarage(Cloud.connect(ctx))
                "Влезе като $mail. Данните са качени в облака."
            }
        }, enabled = !busy) { Text("Вход с Google") }
    } else {
        Text("Влязъл като $me")
        Text("Достъп до колите имат:", style = MaterialTheme.typography.bodySmall)
        members.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m, Modifier.weight(1f))
                if (m != me) {
                    TextButton(onClick = { act { Cloud.removeMember(ctx, m); "$m е премахнат." } }, enabled = !busy) {
                        Text("Махни", color = Red)
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Gmail на човек за споделяне", newMail, Modifier.weight(1f)) { newMail = it }
            OutlinedButton(onClick = {
                val mail = newMail.trim()
                act {
                    Cloud.addMember(ctx, mail)
                    newMail = ""
                    "Добавен е $mail. Нека инсталира приложението и влезе с този Google акаунт."
                }
            }, enabled = !busy && newMail.contains('@')) { Text("Добави") }
        }
        TextButton(onClick = {
            Cloud.signOut(ctx)
            onGarage(null)
            message = "Излезе от профила. Данните остават на телефона."
        }) { Text("Изход") }
        TextButton(onClick = { confirmDelete = true }, enabled = !busy) { Text("Изтрий профила", color = Red) }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Изтриване на профила") },
            text = {
                Text(
                    "Имейлът ти ще бъде махнат от споделените гаражи, а гараж, в който си сам, ще бъде изтрит от облака " +
                        "заедно с колите, сроковете и ремонтите. Данните на този телефон остават. Google ще поиска да потвърдиш акаунта.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    act {
                        Cloud.signIn(ctx)
                        Cloud.deleteAccount(ctx)
                        onGarage(null)
                        "Профилът е изтрит. Данните остават само на телефона."
                    }
                }) { Text("Изтрий", color = Red) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отказ") } },
        )
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotEmpty()) Text(message)
}

/** Шофьорската книжка и другите лични документи, които не са към кола. */
@Composable
private fun PersonalCard(dues: List<Due>, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = CardBg),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Шофьорска книжка", fontSize = 16.sp, fontWeight = FontWeight.Medium)
            val worst = dues.firstOrNull()
            when {
                worst == null -> Text("Добави срока на книжката, за да те подсетя месец преди да изтече.", color = Muted, fontSize = 13.sp)
                worst.level == Level.EXPIRED || worst.level == Level.SOON ->
                    Text("${worst.item.name}: ${worst.text}", color = levelColor(worst.level), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                else -> Text("${worst.item.name}: ${worst.text}", color = Muted, fontSize = 13.sp)
            }
        }
    }
}
