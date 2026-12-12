package app.paralino.core.models.group

import app.paralino.core.crypto.HashType
import app.paralino.core.crypto.ICryptoHashProvider
import app.paralino.core.utils.BaseRemoteModule
import app.paralino.core.utils.extensions.isoWithOffsetToInstant
import app.paralino.core.utils.extensions.nowUTC
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

@Serializable
data class GroupIntegrity(
    val timeUtc: String,
    val signature: String
) {

    private fun isTimeValid(duration: Duration): Boolean {
        return timeUtc.isoWithOffsetToInstant()
            ?.plus(duration)?.let {
                it > nowUTC() && it < nowUTC().plus(duration)
            } ?: false
    }

    // signature is a hex hash; case differs per platform crypto impl
    // (Android uppercase, desktop lowercase) — compare insensitively
    fun isValidForGroup(signature: String): Boolean {
        return this.signature.equals(signature, ignoreCase = true)
    }

    fun isValidForMember(signature: String): Boolean {
        val timeValidity = isTimeValid(30.days)
        return this.signature.equals(signature, ignoreCase = true) && timeValidity
    }

    fun isValidForDevice(signature: String): Boolean {
        val timeValidity = isTimeValid(14.days)
        return this.signature.equals(signature, ignoreCase = true) && timeValidity
    }

    fun isValidForPersonalSpace(signature: String): Boolean {
        val timeValidity = isTimeValid(14.days)
        return this.signature.equals(signature, ignoreCase = true) && timeValidity
    }

    companion object {
        fun createSignature(
            hashProvider: ICryptoHashProvider,
            serverIntegrity: String,
            memberVerifications: List<String>,
            encryptedMemberPublicKeys: List<String>,
        ): String {
            val ids = buildList {
                add(serverIntegrity)
                addAll(memberVerifications)
                addAll(encryptedMemberPublicKeys)
            }
            val seed = ids.joinToString(separator = ",")
            return hashProvider.computeHash(seed, HashType.GENERIC_256)
        }

        fun createDeviceSafetySignature(
            hashProvider: ICryptoHashProvider,
            groupId: String,
            memberId: String,
            memberVerification: String,
            identityKey: String,
            membershipKey: String,
        ): String {
            return hashProvider.computeHash(
                data = BaseRemoteModule.formatter.encodeToString(
                    listOf(groupId, memberId, memberVerification, identityKey, membershipKey)
                ),
                type = HashType.GENERIC_256
            )
        }
    }
}
