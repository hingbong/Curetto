package app.curetto.player.core.scanner

import app.curetto.player.core.database.dao.FilterRuleDao
import app.curetto.player.core.database.dao.TrackDao
import app.curetto.player.core.database.dao.TrackOverrideDao
import app.curetto.player.core.database.entity.TrackOverrideEntity
import app.curetto.player.core.database.toDomain
import app.curetto.player.core.database.toEntity
import app.curetto.player.core.database.toSummary
import app.curetto.player.core.model.ExclusionAuditItem
import app.curetto.player.core.model.FilterRepository
import app.curetto.player.core.model.FilterRule
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Filter rules and the exclusion audit list. Rule mutations immediately re-evaluate every stored
 * track (via [LibraryScanner.reapplyFilters]), and force-include changes are written to both
 * `track_overrides` and `tracks.isForceIncluded`. Exempted tracks are removed from
 * [observeExcludedTracks].
 */
@Singleton
class FilterRepositoryImpl @Inject constructor(
    private val filterRuleDao: FilterRuleDao,
    private val trackDao: TrackDao,
    private val trackOverrideDao: TrackOverrideDao,
    private val scanner: LibraryScanner
) : FilterRepository {
    override fun observeRules(): Flow<List<FilterRule>> =
        filterRuleDao.observeRules().map { entities -> entities.map { it.toDomain() } }

    override fun observeExcludedTracks(): Flow<List<ExclusionAuditItem>> = combine(
        trackDao.observeAllTrackProjections(),
        filterRuleDao.observeRules()
    ) { projections, ruleEntities ->
        val compiled = FilterEngine.compile(ruleEntities.map { it.toDomain() })
        projections.asSequence()
            .filter { it.isExcluded && !it.isForceIncluded }
            .map { projection ->
                val track = projection.toSummary()
                val matched = compiled.firstMatch(FilterTrack.from(track))
                ExclusionAuditItem(track = track, matchedRuleName = matched?.name)
            }
            .toList()
            .sortedWith { left, right ->
                SortKeyGenerator.compareTracks(left.track, right.track)
            }
    }

    override suspend fun upsertRule(rule: FilterRule) {
        withContext(Dispatchers.IO) {
            filterRuleDao.upsert(rule.toEntity())
            scanner.reapplyFilters()
        }
    }

    override suspend fun toggleRule(ruleId: Long, enabled: Boolean) {
        withContext(Dispatchers.IO) {
            filterRuleDao.setEnabled(ruleId, enabled)
            scanner.reapplyFilters()
        }
    }

    override suspend fun deleteRule(ruleId: Long) {
        withContext(Dispatchers.IO) {
            filterRuleDao.deleteRule(ruleId)
            scanner.reapplyFilters()
        }
    }

    override suspend fun setForceIncluded(trackFingerprint: String, forceInclude: Boolean) {
        withContext(Dispatchers.IO) {
            trackOverrideDao.upsert(
                TrackOverrideEntity(
                    trackFingerprint = trackFingerprint,
                    isForceIncluded = forceInclude
                )
            )
            trackDao.setForceIncludedByFingerprint(trackFingerprint, forceInclude)
        }
    }
}
