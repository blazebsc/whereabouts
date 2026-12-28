package app.paralino.core.domain.recovery

import app.paralino.core.crypto.AlphabetType
import app.paralino.core.crypto.CryptoCore
import app.paralino.core.crypto.EncodingType
import app.paralino.core.crypto.KDFAlg
import app.paralino.core.crypto.KDFType
import app.paralino.core.models.raw.UserCryptoKeyRaw
import app.paralino.core.utils.exceptions.CryptoException
import app.paralino.core.utils.extensions.nowUTC
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class RecoveryKitPayload(
    @SerialName("u") val ownerUserId: String,
    @SerialName("v") val keyVersion: Long,
    @SerialName("p") val personalKey: String,
    @SerialName("c") val contactEmail: String? = null,
    @SerialName("k") val key: UserCryptoKeyRaw,
    @SerialName("t") val createdAtMs: Long,
)

@Serializable
data class RecoveryKitEnvelope(
    @SerialName("f") val format: String = RecoveryKitCodec.FORMAT,
    @SerialName("v") val version: Int = RecoveryKitCodec.VERSION,
    @SerialName("t") val createdAtMs: Long,
    @SerialName("s") val salt: String,
    @SerialName("a") val kdf: KDFAlg,
    @SerialName("d") val data: String,
)

open class RecoveryKitException(message: String, cause: Throwable? = null) : Exception(message, cause)
class RecoveryKitFormatException(message: String = "Not a valid recovery kit", cause: Throwable? = null) :
    RecoveryKitException(message, cause)
class RecoveryKitPassphraseException(cause: Throwable? = null) :
    RecoveryKitException("Incorrect recovery passphrase or damaged kit", cause)
class RecoveryKitAccountMismatchException :
    RecoveryKitException("This recovery kit belongs to a different account")

/**
 * Formats and encrypts the offline account key kit.
 *
 * Only public envelope fields (format, version, timestamp, salt, KDF
 * parameters and AEAD ciphertext) are visible in the exported text/file/QR.
 * The master key and key record are only ever present inside the encrypted
 * payload, so the server never sees them.
 */
class RecoveryKitCodec(
    private val cryptoCore: CryptoCore,
) {
    companion object {
        const val FORMAT = "whereabouts-recovery-kit"
        const val VERSION = 1
        const val MIN_PASSPHRASE_LENGTH = 10
        const val ARMOR_BEGIN = "-----BEGIN WHEREABOUTS RECOVERY KIT-----"
        const val ARMOR_END = "-----END WHEREABOUTS RECOVERY KIT-----"
        private const val KDF_CONTEXT = "prlnrecv"
        private const val KDF_KEY_ID = 1L
        private const val ARMOR_LINE_LENGTH = 76
        private const val KDF_MEMORY_MB = 64L
        private const val KDF_ROUNDS = 4L

        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }

    private fun kdfAlg(): KDFAlg = KDFAlg(
        encoding = EncodingType.BASE64_URL.key,
        kdf = KDFType.ARGON2ID.key,
        memoryMb = KDF_MEMORY_MB,
        rounds = KDF_ROUNDS,
        keyBytes = 32,
    )

    suspend fun encrypt(payload: RecoveryKitPayload, passphrase: String): String {
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) {
            throw RecoveryKitException("Recovery passphrase must be at least $MIN_PASSPHRASE_LENGTH characters")
        }
        val createdAt = payload.createdAtMs.takeIf { it > 0 } ?: nowUTC().toEpochMilliseconds()
        val salt = cryptoCore.randomId(length = 32, alphabet = AlphabetType.EXTENDED)
        val (seed, effectiveAlg) = deriveWithFallback(passphrase, salt, kdfAlg())
        val encryptionKey = cryptoCore.deriveSymmetricKey(
            key = seed,
            derivedKeyId = KDF_KEY_ID,
            context = KDF_CONTEXT,
        )
        val encryptedData = cryptoCore.encryptDataWithKey(
            data = json.encodeToString(payload.copy(createdAtMs = createdAt)),
            key = encryptionKey,
        )
        val envelope = RecoveryKitEnvelope(
            createdAtMs = createdAt,
            salt = salt,
            kdf = effectiveAlg,
            data = encryptedData,
        )
        return armor(json.encodeToString(envelope))
    }

    suspend fun decrypt(text: String, passphrase: String): RecoveryKitPayload {
        val envelopeJson = compact(text)
        val envelope = try {
            json.decodeFromString<RecoveryKitEnvelope>(envelopeJson)
        } catch (e: Exception) {
            throw RecoveryKitFormatException(cause = e)
        }
        if (envelope.format != FORMAT) {
            throw RecoveryKitFormatException("Unsupported recovery kit format")
        }
        if (envelope.version > VERSION) {
            throw RecoveryKitFormatException("This recovery kit needs a newer app version")
        }
        val seed = try {
            cryptoCore.deriveKeyFromPassword(
                password = passphrase,
                salt = envelope.salt,
                alg = envelope.kdf,
            )
        } catch (e: CryptoException) {
            throw RecoveryKitException("Could not derive recovery key: ${e.message}", e)
        }
        val encryptionKey = cryptoCore.deriveSymmetricKey(
            key = seed,
            derivedKeyId = KDF_KEY_ID,
            context = KDF_CONTEXT,
        )
        val plaintext = try {
            cryptoCore.decryptDataWithKey(data = envelope.data, key = encryptionKey)
        } catch (e: Exception) {
            throw RecoveryKitPassphraseException(e)
        }
        val payload = try {
            json.decodeFromString<RecoveryKitPayload>(plaintext)
        } catch (e: Exception) {
            throw RecoveryKitFormatException("Recovery kit payload is invalid", e)
        }
        if (
            payload.personalKey.isBlank() ||
            payload.key.encryptedPrivateKey.isBlank() ||
            payload.key.encryptedPublicKey.isBlank() ||
            payload.key.publicKey.isBlank() ||
            payload.key.userKeyVersion != payload.keyVersion ||
            payload.key.ownerUserId != payload.ownerUserId
        ) {
            throw RecoveryKitFormatException("Recovery kit payload is incomplete")
        }
        return payload
    }

    /** Compact single-line form suitable for QR display/import. */
    fun compact(text: String): String {
        val trimmed = text.trim()
        var body = trimmed
        if (body.contains(ARMOR_BEGIN)) {
            body = body.substringAfter(ARMOR_BEGIN)
                .substringBefore(ARMOR_END)
        }
        return body.filterNot { it.isWhitespace() }
    }

    private fun armor(json: String): String = buildString {
        appendLine(ARMOR_BEGIN)
        json.chunked(ARMOR_LINE_LENGTH).forEach { appendLine(it) }
        appendLine(ARMOR_END)
    }

    private suspend fun deriveWithFallback(
        passphrase: String,
        salt: String,
        alg: KDFAlg,
    ): Pair<String, KDFAlg> {
        var current = alg
        while (true) {
            try {
                val seed = cryptoCore.deriveKeyFromPassword(
                    password = passphrase,
                    salt = salt,
                    alg = current,
                )
                return seed to current
            } catch (e: CryptoException) {
                if (!e.message.orEmpty().contains("insufficient memory", ignoreCase = true) || current.memoryMb <= 32) {
                    throw e
                }
                current = current.copy(
                    memoryMb = (current.memoryMb / 2).coerceAtLeast(32),
                    rounds = current.rounds * 2,
                )
            }
        }
    }
}
