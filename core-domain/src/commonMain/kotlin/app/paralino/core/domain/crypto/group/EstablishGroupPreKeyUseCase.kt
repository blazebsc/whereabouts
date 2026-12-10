package app.paralino.core.domain.crypto.group

import app.paralino.core.crypto.CryptoCore
import app.paralino.core.crypto.SimpleKeyPairData
import app.paralino.core.db.AppPrefs
import app.paralino.core.db.main.keys.PersonalGroupKeyEntity
import app.paralino.core.domain.crypto.user.CryptoUserKeysLocalSource
import app.paralino.core.logg
import app.paralino.core.models.base.BackendDatabaseType
import app.paralino.core.models.raw.PersonalGroupKeyPayload
import app.paralino.core.models.raw.PersonalPreKeyRaw
import app.paralino.core.repo.api.IFunctionsApi
import app.paralino.core.repo.api.IDocumentsApi
import app.paralino.core.repo.api.ServerFunction
import app.paralino.core.repo.api.runAndWait
import app.paralino.core.repo.base.AppConfigRepository
import app.paralino.core.utils.BaseRemoteModule

/**
 * Added members never get a personal_group_keys row (groupCreate seeds it for
 * the creator only), so their group key is undecryptable — the invitee path
 * dead-ends right after being added. The pair itself is recoverable: the
 * member's pre-key bundles (personal_id_keys, one per generated code) hold it
 * encrypted with their own user key, and the group's group_member_keys row
 * pins which pair is the membership key (signature verifies against the
 * identity key).
 *
 * This use case recovers that pair, seeds the local store, and uploads the
 * row so it survives key re-syncs and works on other devices.
 */
class EstablishGroupPreKeyUseCase(
    private val cryptoCore: CryptoCore,
    private val userKeyRepo: CryptoUserKeysLocalSource,
    private val local: CryptoKeyLocalDataSource,
    private val docApi: IDocumentsApi,
    private val functionsApi: IFunctionsApi,
    private val appConfig: AppConfigRepository,
    private val appPrefs: AppPrefs,
) {

    suspend fun establishIfNeeded(groupId: String) {
        val myMemberKey = local.getMemberKeys().firstOrNull {
            it.groupId == groupId && it.ownerUserId == appPrefs.userId
        } ?: return // not a member (yet) — nothing to establish

        val existing = local.getPersonalGroupKeys(
            groupId = groupId,
            includeArchivedKeys = false
        )
        if (existing.isNotEmpty()) return // already established

        val identityPublicKey = userKeyRepo.signatureKeyPair().publicKey
        // the membership public key for this group, recovered from the signed blob
        val membershipPublicKey = cryptoCore.verifySignature(
            data = myMemberKey.signedMembershipPublicKey,
            publicKey = identityPublicKey
        ) ?: run {
            logg.tag("tag_group_pre_key").w("Membership key signature invalid for group $groupId")
            return
        }

        val preKeys = try {
            docApi.listAllDocuments(
                databaseType = BackendDatabaseType.KEYS,
                collectionId = appConfig.resourceIds.collectionPersonalIdKeysID
            ).map { PersonalPreKeyRaw.from(it) }
        } catch (e: Exception) {
            logg.tag("tag_group_pre_key").w("Pre-key fetch failed for group $groupId: ${e.message}")
            return
        }

        for (preKey in preKeys) {
            val version = preKey.userKeyVersion ?: continue
            val pair = try {
                BaseRemoteModule.formatter.decodeFromString<SimpleKeyPairData>(
                    cryptoCore.decryptDataWithKey(
                        data = preKey.encryptedUserKeys,
                        key = userKeyRepo.personalKey(version = version).key
                    )
                )
            } catch (e: Exception) {
                continue // bundle from an older user key version
            }
            if (pair.publicKey != membershipPublicKey) continue

            // found the membership pair — seed locally and persist server-side
            local.savePersonalGroupKey(
                PersonalGroupKeyEntity(
                    id = "pk_local_${groupId.take(12)}_${preKey.id.take(12)}",
                    ownerUserId = appPrefs.userId,
                    encryptedUserKeys = preKey.encryptedUserKeys,
                    groupId = groupId,
                    personalGroupKeyVersion = 0,
                    userKeyVersion = version,
                    isArchived = false
                )
            )
            try {
                functionsApi.runAndWait(
                    function = ServerFunction.KEYS_UPDATE_PERSONAL_GROUP_KEY,
                    data = PersonalGroupKeyPayload(
                        groupId = groupId,
                        encryptedUserKeys = preKey.encryptedUserKeys,
                        userKeyVersion = version
                    )
                )
                logg.tag("tag_group_pre_key").i("Group pre-key established for $groupId")
            } catch (e: Exception) {
                // local copy works for this session; the next refresh re-uploads
                logg.tag("tag_group_pre_key").w("Pre-key upload failed for $groupId: ${e.message}")
            }
            return
        }
        logg.tag("tag_group_pre_key").w("No pre-key bundle matches the membership key for group $groupId")
    }
}
