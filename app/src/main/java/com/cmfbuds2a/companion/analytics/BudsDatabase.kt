package com.cmfbuds2a.companion.analytics

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "battery_ticks")
data class BatteryTickEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val leftPercent: Int?,
    val rightPercent: Int?,
    val casePercent: Int?,
    val leftCharging: Boolean,
    val rightCharging: Boolean,
    val caseCharging: Boolean,
    val ancModeName: String,
)

@Dao
interface BatteryTickDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tick: BatteryTickEntity)

    @Query("SELECT * FROM battery_ticks ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 200): Flow<List<BatteryTickEntity>>

    @Query("SELECT * FROM battery_ticks ORDER BY timestampMs ASC")
    suspend fun getAllAscending(): List<BatteryTickEntity>

    @Query("DELETE FROM battery_ticks")
    suspend fun clearAll()
}

@Database(
    entities = [BatteryTickEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class BudsDatabase : RoomDatabase() {
    abstract fun batteryTickDao(): BatteryTickDao
}

data class BurnRateReport(
    val ancOnPctPerHour: Double?,
    val ancOffPctPerHour: Double?,
    val averageImbalancePct: Double?,
    val maxImbalancePct: Int,
    val estimatedMinutesLeftAncOn: Int?,
    val estimatedMinutesLeftAncOff: Int?,
    val totalSamples: Int,
)

/**
 * Computes real %/hr battery burn rates (ANC On vs. Off), remaining runtime estimates,
 * and L/R cell drain imbalance from passive `0xE001` / `0x4007` ticks.
 */
object BatteryAnalyticsEngine {
    // Hardware spec fallback rates (CMF Buds 2a: ~8h ANC off = 12.5%/hr, ~5h ANC on = 20%/hr)
    private const val FALLBACK_ANC_ON_RATE = 20.0
    private const val FALLBACK_ANC_OFF_RATE = 12.5

    fun compute(ticks: List<BatteryTickEntity>, currentLowestPercent: Int?): BurnRateReport {
        val sorted = ticks.sortedBy { it.timestampMs }
        val ancOnRates = mutableListOf<Double>()
        val ancOffRates = mutableListOf<Double>()
        val imbalances = mutableListOf<Int>()

        for (tick in sorted) {
            val l = tick.leftPercent
            val r = tick.rightPercent
            if (l != null && r != null && !tick.leftCharging && !tick.rightCharging) {
                imbalances.add(kotlin.math.abs(l - r))
            }
        }

        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val curr = sorted[i]
            val dtHours = (curr.timestampMs - prev.timestampMs) / 3_600_000.0
            if (dtHours < 0.03 || dtHours > 6.0) continue
            if (prev.leftCharging || curr.leftCharging || prev.rightCharging || curr.rightCharging) continue

            val pl = listOfNotNull(prev.leftPercent, prev.rightPercent).averageOrNull() ?: continue
            val cl = listOfNotNull(curr.leftPercent, curr.rightPercent).averageOrNull() ?: continue
            val drop = pl - cl
            if (drop <= 0.0 || drop > 50.0) continue

            val rate = drop / dtHours
            if (curr.ancModeName == "ANC_ON" && prev.ancModeName == "ANC_ON") {
                ancOnRates.add(rate)
            } else if (curr.ancModeName == "OFF" && prev.ancModeName == "OFF") {
                ancOffRates.add(rate)
            }
        }

        val onRate = ancOnRates.takeIf { it.isNotEmpty() }?.average()
        val offRate = ancOffRates.takeIf { it.isNotEmpty() }?.average()
        val estOn = currentLowestPercent?.let { ((it / (onRate ?: FALLBACK_ANC_ON_RATE)) * 60.0).toInt() }
        val estOff = currentLowestPercent?.let { ((it / (offRate ?: FALLBACK_ANC_OFF_RATE)) * 60.0).toInt() }

        return BurnRateReport(
            ancOnPctPerHour = onRate,
            ancOffPctPerHour = offRate,
            averageImbalancePct = imbalances.takeIf { it.isNotEmpty() }?.average(),
            maxImbalancePct = imbalances.maxOrNull() ?: 0,
            estimatedMinutesLeftAncOn = estOn,
            estimatedMinutesLeftAncOff = estOff,
            totalSamples = sorted.size,
        )
    }

    fun formatDuration(minutes: Int?): String {
        if (minutes == null || minutes <= 0) return "--"
        val h = minutes / 60
        val m = minutes % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    private fun List<Int>.averageOrNull(): Double? = if (isEmpty()) null else average()
}
