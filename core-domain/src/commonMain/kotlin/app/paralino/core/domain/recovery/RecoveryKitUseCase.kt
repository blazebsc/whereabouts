package app.paralino.core.domain.recovery

import app.paralino.core.crypto.GeneratedUserKeys
import app.paralino.core.crypto.SimpleKeyPairData
import app.paralino.core.db.AppPrefs
import app.paralino.core.domain.crypto.user.CryptoAccountOperationV1
import app.paralino.core.domain.crypto.user.CryptoAccountOperationV2
import app.paralino.core.domain.crypto.user.CryptoUserKeysLocalSource
import app.paralino.core.domain.user.ChangeCredentialsStep
import app.paralino.core.domain.user.ChangeCredentialsUseCase
import app.paralino.core.models.mappers.UserKeyMapperCore
import app.paralino.core.models.raw.SchemeVersion
import app.paralino.core.models.user.SymmetricCryptoKeyData
import app.paralino.core.utils.BaseRemoteModule
import app.paralino.core.utils.exceptions.MissingUserKeyException
import app.paralino.core.utils.exceptions.UnauthorizedException
import app.paralino.core.utils.extensions.nowUTC
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach

class RecoveryKitUseCase(
    private val userKeysLocal: CryptoUserKeysLocalSource,
    private val keyMapper: UserKeyMapperCore,
    private val cryptoAccountOperationV1: CryptoAccountOperationV1,
    private val cryptoAccountOperationV2: CryptoAccountOperationV2,
    private val changeCredentials: ChangeCredentialsUseCase,
    private val appPrefs: AppPrefs,
    private val codec: RecoveryKitCodec,
) {
    /**
     * Creates a password-protected encrypted backup of the active master key
     * and identity key record. The returned string is armored text suitable
     * for saving to a file or printing; decryption happens locally only.
     */
    suspend fun exportKit(passphrase: String): String {
        if (passphrase.length < RecoveryKitCodec.MIN_PASSPHRASE_LENGTH) {
            throw RecoveryKitException(
                "Recovery passphrase must be at least ${RecoveryKitCodec.MIN_PASSPHRASE_LENGTH} characters"
            )
        }
        val personalKey = userKeysLocal.activePersonalKeyWithVersion()
        val rawKey = userKeysLocal.getActiveLocalRawKey()
            ?: throw MissingUserKeyException(localCache = false)
        // Validates the personal key against the stored identity key record.
        keyMapper.mapKeyPair(model = rawKey, userKey = personalKey.key)
        val payload = RecoveryKitPayload(
            ownerUserId = appPrefs.userId,
            keyVersion = personalKey.version,
            personalKey = personalKey.key,
            contactEmail = appPrefs.contactEmail.takeIf { it.isNotBlank() },
            key = rawKey.copy(
                ownerUserId = appPrefs.userId,
                userKeyVersion = personalKey.version,
            ),
            createdAtMs = nowUTC().toEpochMilliseconds(),
        )
        return codec.encrypt(payload = payload, passphrase = passphrase)
    }

    /** Compact single-line form of an exported kit for QR display. */
    fun compactKit(kitText: String): String = codec.compact(kitText)

    /**
     * Decrypts a kit and validates that the personal key matches the embedded
     * identity key record, without touching the network or current keys.
     */
    suspend fun inspectKit(kitText: String, passphrase: String): RecoveryKitPayload {
        val payload = codec.decrypt(kitText, passphrase)
        val keyPair = keyMapper.mapKeyPair(model = payload.key, userKey = payload.personalKey)
        if (keyPair.publicKey != payload.key.publicKey) {
            throw RecoveryKitFormatException("Recovery kit identity key mismatch")
        }
        return payload
    }

    /**
     * Restores a kit into the currently signed-in account.
     *
     * The recovered identity key becomes active (so old group memberships and
     * data owned by it verify again), a fresh personal key is wrapped under
     * [currentPassword], and both the recovered key version and the account's
     * previous active key versions are retained as legacy master keys.
     */
    fun restoreKit(
        kitText: String,
        passphrase: String,
        currentPassword: String,
    ): Flow<ChangeCredentialsStep> {
        return flow {
            if (currentPassword.isBlank()) {
                throw RecoveryKitException("Current account password is required")
            }
            val payload = inspectKit(kitText, passphrase)
            if (payload.ownerUserId != appPrefs.userId) {
                throw RecoveryKitAccountMismatchException()
            }
            val currentRawKey = userKeysLocal.getActiveLocalRawKey()
                ?: throw MissingUserKeyException(localCache = false)
            val currentPersonalKey = userKeysLocal.activePersonalKeyWithVersion()

            // Confirm the current account password against the active key
            // before rotating anything.
            try {
                when (currentRawKey.schemeVersionType) {
                    SchemeVersion.V2_0 -> {
                        cryptoAccountOperationV2.verifyUserKeysChange(
                            oldKey = currentRawKey,
                            oldPassword = currentPassword,
                            oldMasterKey = currentPersonalKey.key,
                        )
                    }

                    SchemeVersion.V1_0 -> {
                        val authKey = cryptoAccountOperationV1.deriveUserAuthKey(
                            salt = currentRawKey.loginSalt,
                            password = currentPassword,
                            alg = BaseRemoteModule.formatter.decodeFromString(currentRawKey.loginAlg),
                        )
                        cryptoAccountOperationV1.verifyUserKeysChange(
                            oldKey = currentRawKey,
                            oldMasterAuthKey = authKey.masterAuthKey,
                            oldMasterKey = currentPersonalKey.key,
                        )
                    }

                    is SchemeVersion.UNKNOWN -> throw RecoveryKitFormatException("Unsupported account encryption scheme")
                }
            } catch (e: RecoveryKitException) {
                throw e
            } catch (e: Exception) {
                throw UnauthorizedException(
                    code = null,
                    type = null,
                    message = "Current account password is incorrect",
                    cause = e,
                )
            }

            if (
                payload.keyVersion == currentRawKey.userKeyVersion &&
                payload.personalKey == currentPersonalKey.key
            ) {
                // Kit matches the active key already; nothing to restore.
                emit(ChangeCredentialsStep.DONE)
                return@flow
            }

            val currentOldKeys = currentRawKey.oldMasterKeys
                ?.takeIf { it.isNotBlank() }
                ?.let { keyMapper.remote2Core(oldMasterKeys = it, userKey = currentPersonalKey.key).keys }
                .orEmpty()
            val preservedKeys = buildList {
                add(SymmetricCryptoKeyData(currentPersonalKey.key, currentRawKey.userKeyVersion))
                addAll(currentOldKeys)
            }.filterNot {
                it.version == payload.keyVersion || it.key == payload.personalKey
            }.distinctBy { it.version }

            val recoveredPair = keyMapper.mapKeyPair(model = payload.key, userKey = payload.personalKey)
            val recoveredKeys = GeneratedUserKeys(
                userPersonalKey = payload.personalKey,
                signatureKeyPair = SimpleKeyPairData(
                    privateKey = recoveredPair.privateKey,
                    publicKey = recoveredPair.publicKey,
                ),
                encryptedKeyData = payload.key,
            )
            val contactEmail = appPrefs.contactEmail.takeIf { it.isNotBlank() } ?: payload.contactEmail
            var restored = false
            emitAll(
                changeCredentials.restoreRecoveredKeys(
                    newPassword = currentPassword,
                    recoveredKeys = recoveredKeys,
                    extraOldMasterKeys = preservedKeys,
                    contactEmail = contactEmail,
                ).onEach { step ->
                    if (step == ChangeCredentialsStep.DONE) {
                        restored = true
                        if (contactEmail != null && appPrefs.contactEmail.isBlank()) {
                            appPrefs.contactEmail = contactEmail
                        }
                    }
                }
            )
            if (!restored) {
                throw RecoveryKitException("Recovery kit restore did not complete")
            }
        }.flowOn(Dispatchers.IO)
    }
}
