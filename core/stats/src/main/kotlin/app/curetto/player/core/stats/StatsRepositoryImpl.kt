package app.curetto.player.core.stats

import app.curetto.player.core.database.dao.PlayEventDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.toEntity
import app.curetto.player.core.database.toRecord
import app.curetto.player.core.database.toSummary
import app.curetto.player.core.model.PlayEventRecord
import app.curetto.player.core.model.RecapReport
import app.curetto.player.core.model.StatsPeriod
import app.curetto.player.core.model.StatsRepository
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Room-backed statistics repository. Play-event insertion is idempotent on `eventUuid`
 * because [PlayEventDao.insert] uses `OnConflictStrategy.IGNORE`.
 */
@Singleton
class StatsRepositoryImpl @Inject constructor(
    private val playEventDao: PlayEventDao,
    private val trackDao: TrackDao
) : StatsRepository {
    override fun observeRecapReport(period: StatsPeriod): Flow<RecapReport> {
        val nowMs = System.currentTimeMillis()
        val zoneId = ZoneId.systemDefault()
        val events = when (period) {
            StatsPeriod.AllTime -> playEventDao.observeAllValidStats()
            StatsPeriod.Last7Days,
            StatsPeriod.ThisMonth,
            StatsPeriod.ThisYear -> {
                val initialRange = StatsPeriodRangeCalculator.rangeFor(
                    period = period,
                    nowMs = nowMs,
                    zoneId = zoneId
                )
                playEventDao.observeValidStatsFrom(initialRange.startMs)
            }
            is StatsPeriod.Custom -> {
                val range = StatsPeriodRangeCalculator.rangeFor(
                    period = period,
                    nowMs = nowMs,
                    zoneId = zoneId
                )
                playEventDao.observeValidStatsBetween(range.startMs, range.endMs)
            }
        }.map { projections ->
            val artistsCache = HashMap<String, List<String>>()
            projections.map { projection -> projection.toRecord(artistsCache) }
        }
        val tracks = trackDao.observeAllTrackProjections()
            .map { projections -> projections.map { projection -> projection.toSummary() } }
        return StatsCalculator.observe(
            events = events,
            currentTracks = tracks,
            period = period,
            nowMs = { System.currentTimeMillis() },
            zoneId = zoneId
        ).flowOn(Dispatchers.Default)
    }

    override suspend fun recordPlayEvent(event: PlayEventRecord) {
        playEventDao.insert(event.toEntity())
    }
}
