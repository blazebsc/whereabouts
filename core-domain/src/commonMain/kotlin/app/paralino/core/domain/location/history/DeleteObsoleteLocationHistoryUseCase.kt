package app.paralino.core.domain.location.history

import app.paralino.core.db.AppPrefs
import app.paralino.core.db.MainDatabaseHelper
import app.paralino.core.logg
import app.paralino.core.models.base.asGroupOrSpaceId
import app.paralino.core.models.data
import app.paralino.core.models.group.UserGroup
import app.paralino.core.repo.base.RemoteConfigRepository
import app.paralino.core.repo.group.UserGroupLocalDataSource
import app.paralino.core.repo.user.UserPersonalSpaceLocalDataSource
import app.paralino.core.utils.extensions.historyDateKeyForApi
import app.paralino.core.utils.extensions.nowUTC
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

class DeleteObsoleteLocationHistoryUseCase(
    private val database: MainDatabaseHelper,
    private val userGroupLocalDataSource: UserGroupLocalDataSource,
    private val userPersonalSpaceLocalDataSource: UserPersonalSpaceLocalDataSource,
    private val remoteConfigRepository: RemoteConfigRepository,
    private val deletePendingLocation: DeletePendingLocationUseCase,
    private val deletePeriod: DeleteLocationHistoryPeriodUseCase,
    private val appPrefs: AppPrefs,
) {

    suspend fun deleteObsoleteHistory() {
        try {
            val today = nowUTC().toLocalDateTime(TimeZone.currentSystemDefault()).date
            val config = remoteConfigRepository.getConfigOnce()

            // fork: per-user retention overrides the plan limit. -1 = keep
            // forever; any positive value purges older history locally AND
            // on the server (the server holds the ciphertext — local-only
            // deletion would leave the archive intact).
            val userRetentionDays = appPrefs.locationRetentionDays.takeIf { it > 0 }

            // Delete obsolete personal space history
            userPersonalSpaceLocalDataSource.personalSpaceState.value.data?.let { personalSpace ->
                val planConfig = personalSpace.plan
                val historyDays: Int = (userRetentionDays
                    ?: planConfig.personalHistoryDaysLimit.takeIf { planConfig.isPersonalHistoryEnabled } ?: 0).toInt()

                // Only delete if history is not unlimited and is enabled
                if (!planConfig.hasUnlimitedPersonalHistory || (userRetentionDays != null)) {
                    val cutoffDate = today.minus(DatePeriod(days = historyDays + 2))
                    val cutoffDateKey = cutoffDate.historyDateKeyForApi()

                    logg.tag("delete_obsolete_history").d("Deleting personal history older than $cutoffDateKey (limit: $historyDays days)")

                    // server-side: the ciphertext archive must be purged too
                    runCatching {
                        deletePeriod.deleteHistory(
                            groupId = UserGroup.groupPersonalDevicesId.asGroupOrSpaceId(),
                            locationIds = emptyList(),
                            deleteForAllDevices = true,
                            startDate = null,
                            endDate = cutoffDate
                        )
                    }.onFailure {
                        logg.tag("delete_obsolete_history").e("Server-side personal history purge failed", it)
                    }
                    
                    database.locationHistoryDao.deletePersonalHistoryByDateRange(
                        locationIds = emptyList(), // not used when deleteForAllDevices is true
                        deleteForAllDevices = true,
                        startDate = null,
                        endDate = cutoffDateKey
                    )

                    deletePendingLocation.clearPendingAndCachedEntries(
                        groupOrSpaceId = UserGroup.groupPersonalDevicesId.asGroupOrSpaceId(),
                        startDate = null,
                        endDate = cutoffDate,
                        locationIds = emptyList(),
                        deleteForAllDevices = true,
                    )
                }

                database.personalLocalHistoryKeyDao.clearUnusedSyncedKeys()
            }

            // Delete obsolete group history
            userGroupLocalDataSource.allGroupsState.value.data?.forEach { groupMetadata ->
                val group = groupMetadata.group
                val planConfig = group.planConfig(config)
                val groupHistoryDays: Int = (userRetentionDays ?: planConfig.historyDaysLimit).toInt()

                // Only delete if history is not unlimited and is enabled
                if (!planConfig.hasUnlimitedGroupHistory || (userRetentionDays != null)) {
                    val cutoffDate = today.minus(DatePeriod(days = groupHistoryDays + 2))
                    val cutoffDateKey = cutoffDate.historyDateKeyForApi()

                    logg.tag("delete_obsolete_history").d("Deleting group ${group.id} history older than $cutoffDateKey (limit: ${groupHistoryDays} days)")

                    // server-side purge of the group's ciphertext archive
                    runCatching {
                        deletePeriod.deleteHistory(
                            groupId = group.id.asGroupOrSpaceId(),
                            locationIds = emptyList(),
                            deleteForAllDevices = true,
                            startDate = null,
                            endDate = cutoffDate
                        )
                    }.onFailure {
                        logg.tag("delete_obsolete_history").e("Server-side group history purge failed", it)
                    }

                    database.locationHistoryDao.deleteGroupHistoryByDateRange(
                        groupId = group.id,
                        memberUserId = null, // deleting for all members
                        locationIds = emptyList(), // not used when deleteForAllDevices is true
                        deleteForAllDevices = true,
                        startDate = null,
                        endDate = cutoffDateKey
                    )

                    deletePendingLocation.clearPendingAndCachedEntries(
                        groupOrSpaceId = group.id.asGroupOrSpaceId(),
                        startDate = null,
                        endDate = cutoffDate,
                        locationIds = emptyList(),
                        deleteForAllDevices = true,
                    )
                }

                database.groupLocalHistoryKeyDao.deleteAllInactiveKeys(groupId = group.id)
            }
            
            logg.tag("delete_obsolete_history").d("Obsolete history cleanup completed")
        } catch (e: Exception) {
            logg.tag("delete_obsolete_history").e("Error deleting obsolete history", e)
        }
    }
}

