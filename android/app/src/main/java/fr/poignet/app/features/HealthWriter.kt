package fr.poignet.app.features

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import fr.poignet.app.data.Journal
import fr.poignet.core.HealthSample
import java.time.Instant
import java.time.ZoneId

/**
 * Écrit dans Health Connect les mesures envoyées par la montre (lues dans HealthKit avec l'accord
 * de l'utilisateur sur la montre). Chaque échantillon a un identifiant stable : un renvoi
 * n'entraîne pas de doublon (mise à jour idempotente).
 */
class HealthWriter(private val ctx: Context) {
    val permissions = setOf(
        HealthPermission.getWritePermission(StepsRecord::class),
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(DistanceRecord::class),
        HealthPermission.getWritePermission(SleepSessionRecord::class),
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        HealthPermission.getWritePermission(OxygenSaturationRecord::class),
        HealthPermission.getWritePermission(RestingHeartRateRecord::class),
    )

    fun available() = HealthConnectClient.getSdkStatus(ctx) == HealthConnectClient.SDK_AVAILABLE

    suspend fun granted(): Set<String> =
        if (!available()) emptySet() else HealthConnectClient.getOrCreate(ctx).permissionController.getGrantedPermissions()

    suspend fun write(items: List<HealthSample>, watchModel: String): Int {
        if (!available()) return 0.also { Journal.w("santé", "Health Connect indisponible") }
        val client = HealthConnectClient.getOrCreate(ctx)
        val granted = client.permissionController.getGrantedPermissions()
        val device = Device(type = Device.TYPE_WATCH, manufacturer = "Apple", model = watchModel.ifBlank { null })
        val zone = ZoneId.systemDefault()
        fun meta(s: HealthSample) = Metadata.autoRecorded(device = device, clientRecordId = "pgn-${s.k}-${s.s}-${s.e}-${s.x}", clientRecordVersion = 1)
        fun off(ms: Long) = zone.rules.getOffset(Instant.ofEpochMilli(ms))

        val records = items.mapNotNull { s ->
            val start = Instant.ofEpochMilli(s.s)
            val end = Instant.ofEpochMilli(maxOf(s.e, s.s + 1))
            runCatching {
                when (s.k) {
                    "steps" -> StepsRecord(startTime = start, startZoneOffset = off(s.s), endTime = end, endZoneOffset = off(s.e), count = s.v.toLong().coerceAtLeast(1), metadata = meta(s))
                    "hr" -> HeartRateRecord(startTime = start, startZoneOffset = off(s.s), endTime = end, endZoneOffset = off(s.e),
                        samples = listOf(HeartRateRecord.Sample(time = start, beatsPerMinute = s.v.toLong())), metadata = meta(s))
                    "energy" -> ActiveCaloriesBurnedRecord(startTime = start, startZoneOffset = off(s.s), endTime = end, endZoneOffset = off(s.e), energy = Energy.kilocalories(s.v), metadata = meta(s))
                    "distance" -> DistanceRecord(startTime = start, startZoneOffset = off(s.s), endTime = end, endZoneOffset = off(s.e), distance = Length.meters(s.v), metadata = meta(s))
                    "spo2" -> OxygenSaturationRecord(time = start, zoneOffset = off(s.s), percentage = Percentage(s.v.coerceIn(0.0, 100.0)), metadata = meta(s))
                    "rhr" -> RestingHeartRateRecord(time = start, zoneOffset = off(s.s), beatsPerMinute = s.v.toLong(), metadata = meta(s))
                    "sleep" -> SleepSessionRecord(startTime = start, startZoneOffset = off(s.s), endTime = end, endZoneOffset = off(s.e), metadata = meta(s),
                        stages = listOf(SleepSessionRecord.Stage(start, end, sleepStage(s.x))))
                    "workout" -> ExerciseSessionRecord(startTime = start, startZoneOffset = off(s.s), endTime = end, endZoneOffset = off(s.e), metadata = meta(s),
                        exerciseType = exerciseType(s.x), title = s.x.ifBlank { null })
                    else -> null
                }
            }.getOrNull()
        }.filter { r -> HealthPermission.getWritePermission(r::class) in granted }

        if (records.isEmpty()) return 0
        return runCatching {
            records.chunked(500).forEach { client.insertRecords(it) }
            Journal.i("santé", "${records.size} mesure(s) écrite(s) dans Health Connect")
            records.size
        }.getOrElse { Journal.e("santé", "écriture Health Connect impossible", it); 0 }
    }

    private fun sleepStage(x: String) = when (x) {
        "awake" -> SleepSessionRecord.STAGE_TYPE_AWAKE
        "rem" -> SleepSessionRecord.STAGE_TYPE_REM
        "core" -> SleepSessionRecord.STAGE_TYPE_LIGHT
        "deep" -> SleepSessionRecord.STAGE_TYPE_DEEP
        "inbed" -> SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED
        else -> SleepSessionRecord.STAGE_TYPE_SLEEPING
    }

    private fun exerciseType(x: String) = when (x) {
        "running" -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
        "walking" -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
        "cycling" -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
        "swimming" -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL
        "hiking" -> ExerciseSessionRecord.EXERCISE_TYPE_HIKING
        "yoga" -> ExerciseSessionRecord.EXERCISE_TYPE_YOGA
        "strength" -> ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        "hiit" -> ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
        "elliptical" -> ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL
        "rowing" -> ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE
        "dance" -> ExerciseSessionRecord.EXERCISE_TYPE_DANCING
        else -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
    }

    @Suppress("unused")
    private fun typeName(r: Record) = r::class.simpleName
}
