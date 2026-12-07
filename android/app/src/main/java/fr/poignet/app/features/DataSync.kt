package fr.poignet.app.features

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioManager
import android.app.NotificationManager
import android.os.BatteryManager
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import fr.poignet.app.data.Journal
import fr.poignet.core.B64
import fr.poignet.core.CalEvent
import fr.poignet.core.CalendarSync
import fr.poignet.core.Contact
import fr.poignet.core.Contacts
import fr.poignet.core.MsgCodec
import fr.poignet.core.NextAlarm
import fr.poignet.core.PhoneStatus
import fr.poignet.core.Weather
import fr.poignet.core.sha256
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Collecte des données à synchroniser vers la montre. Chaque fonction est sans effet si l'autorisation manque. */
object DataSync {
    private fun Context.has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    fun status(ctx: Context): PhoneStatus {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val am = ctx.getSystemService(AudioManager::class.java)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        return PhoneStatus(
            bat = if (level >= 0 && scale > 0) level * 100 / scale else -1, chg = plugged,
            ringer = when (am.ringerMode) { AudioManager.RINGER_MODE_SILENT -> "silent"; AudioManager.RINGER_MODE_VIBRATE -> "vibrate"; else -> "normal" },
            dnd = nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL,
        )
    }

    /** Événements des 14 prochains jours (max 300), avec rappels. */
    fun calendar(ctx: Context, days: Int = 14): CalendarSync? {
        if (!ctx.has(Manifest.permission.READ_CALENDAR)) return null
        val from = System.currentTimeMillis() - 3600_000
        val to = from + days * 86_400_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, from); android.content.ContentUris.appendId(it, to)
        }.build()
        val proj = arrayOf(
            CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.DISPLAY_COLOR, CalendarContract.Instances.HAS_ALARM,
        )
        val events = ArrayList<CalEvent>()
        runCatching {
            ctx.contentResolver.query(uri, proj, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext() && events.size < 300) {
                    val eventId = c.getLong(0)
                    val begin = c.getLong(2)
                    val reminders = if (c.getInt(8) != 0) reminders(ctx, eventId) else emptyList()
                    events += CalEvent(
                        k = B64.encode(sha256("$eventId|$begin".toByteArray())).take(16),
                        title = c.getString(1).orEmpty().take(200), s = begin, e = c.getLong(3), ad = c.getInt(4) != 0,
                        loc = c.getString(5).orEmpty().take(200), cal = c.getString(6).orEmpty().take(60), col = c.getInt(7), rm = reminders,
                    )
                }
            }
        }.onFailure { Journal.e("sync", "lecture du calendrier impossible", it) }
        val h = B64.encode(sha256(MsgCodec.json.encodeToString(kotlinx.serialization.builtins.ListSerializer(CalEvent.serializer()), events).toByteArray())).take(16)
        return CalendarSync(h, from, to, events)
    }

    private fun reminders(ctx: Context, eventId: Long): List<Int> = runCatching {
        ctx.contentResolver.query(
            CalendarContract.Reminders.CONTENT_URI, arrayOf(CalendarContract.Reminders.MINUTES),
            "${CalendarContract.Reminders.EVENT_ID}=?", arrayOf(eventId.toString()), null,
        )?.use { c -> buildList { while (c.moveToNext()) add(c.getInt(0)) }.filter { it >= 0 }.distinct().sorted() } ?: emptyList()
    }.getOrDefault(emptyList())

    /** Contacts avec numéro, en lots de 150 (la liaison BLE reste réactive). */
    fun contacts(ctx: Context): List<Contacts> {
        if (!ctx.has(Manifest.permission.READ_CONTACTS)) return emptyList()
        val map = LinkedHashMap<String, Pair<MutableSet<String>, Boolean>>()
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.STARRED),
                null, null, "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} COLLATE LOCALIZED ASC",
            )?.use { c ->
                while (c.moveToNext() && map.size < 3000) {
                    val name = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                    val num = c.getString(1)?.replace(" ", "") ?: continue
                    val e = map.getOrPut(name) { mutableSetOf<String>() to (c.getInt(2) != 0) }
                    e.first += num
                }
            }
        }.onFailure { Journal.e("sync", "lecture des contacts impossible", it) }
        val all = map.map { (n, v) -> Contact(n.take(80), v.first.take(4).toList(), v.second) }
        val h = B64.encode(sha256(all.joinToString("\n") { it.n + it.p.joinToString(",") + it.fav }.toByteArray())).take(16)
        val parts = all.chunked(150).ifEmpty { listOf(emptyList()) }
        return parts.mapIndexed { i, items -> Contacts(i, parts.size, h, items) }
    }

    fun nextAlarm(ctx: Context): NextAlarm {
        val info = ctx.getSystemService(AlarmManager::class.java).nextAlarmClock ?: return NextAlarm(null)
        return NextAlarm(info.triggerTime, info.showIntent?.creatorPackage.orEmpty())
    }

    private val http by lazy { OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build() }

    /**
     * Météo via Open-Meteo (gratuit, sans compte ni clé). Désactivée par défaut : seule la position
     * approximative (arrondie à ~1 km) est envoyée au service.
     */
    @SuppressLint("MissingPermission")
    fun weather(ctx: Context): Weather? {
        if (!ctx.has(Manifest.permission.ACCESS_COARSE_LOCATION)) return null
        val lm = ctx.getSystemService(LocationManager::class.java)
        val loc = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
            .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }.maxByOrNull { it.time } ?: return null
        val lat = "%.2f".format(java.util.Locale.US, loc.latitude)
        val lon = "%.2f".format(java.util.Locale.US, loc.longitude)
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1"
        return runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                val j = JSONObject(r.body!!.string())
                val cur = j.getJSONObject("current")
                val daily = j.getJSONObject("daily")
                val place = runCatching {
                    @Suppress("DEPRECATION")
                    android.location.Geocoder(ctx, java.util.Locale.FRANCE).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()?.locality
                }.getOrNull() ?: ""
                Weather(place, cur.getDouble("temperature_2m"), cur.getInt("weather_code"),
                    daily.getJSONArray("temperature_2m_max").getDouble(0), daily.getJSONArray("temperature_2m_min").getDouble(0), System.currentTimeMillis())
            }
        }.onFailure { Journal.w("météo", "indisponible : ${it.javaClass.simpleName}") }.getOrNull()
    }
}
