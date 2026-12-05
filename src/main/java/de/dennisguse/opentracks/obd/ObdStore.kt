package de.dennisguse.opentracks.obd

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

enum class AdapterType(val label: String) {
    CLASSIC("Bluetooth"),
    BLE("Bluetooth LE"),
    WIFI("Wi-Fi"),
    SIMULATOR("Simulador");

    companion object {
        fun of(name: String?) = values().firstOrNull { it.name == name } ?: CLASSIC
    }
}

data class AdapterConfig(
    val type: AdapterType = AdapterType.CLASSIC,
    val address: String? = null,
    val name: String? = null,
    val wifiHost: String = "192.168.0.10",
    val wifiPort: Int = 35000,
    /** Connect when a trip starts recording (and disconnect when it ends). */
    val autoConnect: Boolean = false,
    val displacementL: Double = 1.33
) {
    val isReady get() = type == AdapterType.SIMULATOR || type == AdapterType.WIFI || address != null
}

/** OBD samples per trip, in their own database so the track database keeps its schema. */
class ObdStore private constructor(context: Context) :
    SQLiteOpenHelper(context, "cartracks_obd.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE samples (
                _id INTEGER PRIMARY KEY AUTOINCREMENT,
                track_id INTEGER NOT NULL,
                time_ms INTEGER NOT NULL,
                rpm REAL, speed REAL, coolant REAL, load REAL, throttle REAL,
                maf REAL, map REAL, iat REAL, stft REAL, ltft REAL, volts REAL, fuel_lph REAL
            )"""
        )
        db.execSQL("CREATE INDEX samples_track ON samples(track_id, time_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun insert(trackId: Long, samples: List<ObdSample>) {
        if (samples.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (s in samples) {
                db.insert("samples", null, ContentValues().apply {
                    put("track_id", trackId)
                    put("time_ms", s.timeMs)
                    putOrNull("rpm", s.rpm); putOrNull("speed", s.speedKmh); putOrNull("coolant", s.coolantC)
                    putOrNull("load", s.loadPct); putOrNull("throttle", s.throttlePct); putOrNull("maf", s.mafGs)
                    putOrNull("map", s.mapKpa); putOrNull("iat", s.iatC); putOrNull("stft", s.stftPct)
                    putOrNull("ltft", s.ltftPct); putOrNull("volts", s.volts); putOrNull("fuel_lph", s.fuelLph)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun samples(trackId: Long): List<ObdSample> =
        readableDatabase.query("samples", null, "track_id = ?", arrayOf(trackId.toString()), null, null, "time_ms").use { c ->
            val list = ArrayList<ObdSample>(c.count)
            while (c.moveToNext()) {
                list += ObdSample(
                    timeMs = c.getLong(c.getColumnIndexOrThrow("time_ms")),
                    rpm = c.d("rpm"), speedKmh = c.d("speed"), coolantC = c.d("coolant"),
                    loadPct = c.d("load"), throttlePct = c.d("throttle"), mafGs = c.d("maf"),
                    mapKpa = c.d("map"), iatC = c.d("iat"), stftPct = c.d("stft"), ltftPct = c.d("ltft"),
                    volts = c.d("volts"), fuelLph = c.d("fuel_lph")
                )
            }
            list
        }

    fun summary(trackId: Long): ObdTripSummary? = ObdTripSummary.from(samples(trackId))

    fun deleteTrack(trackId: Long) {
        writableDatabase.delete("samples", "track_id = ?", arrayOf(trackId.toString()))
    }

    private fun ContentValues.putOrNull(key: String, v: Double?) = if (v != null && v.isFinite()) put(key, v) else putNull(key)
    private fun Cursor.d(col: String): Double? = getColumnIndexOrThrow(col).let { if (isNull(it)) null else getDouble(it) }

    companion object {
        private const val PREFS = "CarTracksObd"

        @Volatile private var instance: ObdStore? = null

        fun get(context: Context): ObdStore =
            instance ?: synchronized(this) { instance ?: ObdStore(context.applicationContext).also { instance = it } }

        fun config(context: Context): AdapterConfig {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return AdapterConfig(
                type = AdapterType.of(p.getString("adapter_type", null)),
                address = p.getString("adapter_address", null),
                name = p.getString("adapter_name", null),
                wifiHost = p.getString("wifi_host", null) ?: "192.168.0.10",
                wifiPort = p.getInt("wifi_port", 35000),
                autoConnect = p.getBoolean("auto_connect", false),
                displacementL = p.getFloat("displacement_l", 1.33f).toDouble()
            )
        }

        fun saveConfig(context: Context, c: AdapterConfig) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("adapter_type", c.type.name)
                .putString("adapter_address", c.address)
                .putString("adapter_name", c.name)
                .putString("wifi_host", c.wifiHost)
                .putInt("wifi_port", c.wifiPort)
                .putBoolean("auto_connect", c.autoConnect)
                .putFloat("displacement_l", c.displacementL.toFloat())
                .apply()
        }

        fun lastDtcReport(context: Context): DtcReport? {
            val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("last_dtc", null) ?: return null
            return runCatching {
                val o = JSONObject(json)
                fun list(k: String) = o.optJSONArray(k)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
                DtcReport(
                    timeMs = o.getLong("time"),
                    milOn = o.optBoolean("mil"),
                    reportedCount = if (o.has("count")) o.getInt("count") else null,
                    stored = list("stored"), pending = list("pending"), permanent = list("permanent")
                )
            }.getOrNull()
        }

        fun saveDtcReport(context: Context, r: DtcReport) {
            val o = JSONObject()
                .put("time", r.timeMs)
                .put("mil", r.milOn)
                .put("stored", JSONArray(r.stored))
                .put("pending", JSONArray(r.pending))
                .put("permanent", JSONArray(r.permanent))
            r.reportedCount?.let { o.put("count", it) }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last_dtc", o.toString()).apply()
        }
    }
}
