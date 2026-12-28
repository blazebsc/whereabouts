package app.paralino.core.provider

import app.paralino.core.crypto.AlphabetType
import app.paralino.core.crypto.CipherAlg
import app.paralino.core.crypto.CipherAlgType
import app.paralino.core.crypto.EncodingType
import app.paralino.core.crypto.HashType
import app.paralino.core.crypto.ICryptoServiceProvider
import app.paralino.core.crypto.KDFAlg
import app.paralino.core.crypto.KDFType
import app.paralino.core.crypto.SimpleKeyPairData
import app.paralino.core.utils.exceptions.CryptoException
import app.paralino.core.utils.exceptions.DecryptionException
import app.paralino.core.utils.exceptions.EncryptionException
import app.paralino.core.utils.exceptions.UnsupportedEncryptionSchemeException
import com.sun.jna.Library
import com.sun.jna.Native
import io.viascom.nanoid.NanoId
import java.util.Base64
import java.util.HexFormat

/**
 * Desktop ICryptoServiceProvider over the system libsodium via JNA.
 * Method-for-method mirror of androidApp's CryptoFrameworkLibsodium
 * (same encodings and CipherAlg envelopes) so ciphertext produced on
 * one platform decrypts on the other.
 */
class CryptoFrameworkLibsodiumDesktop : ICryptoServiceProvider {

    interface Sodium : Library {
        fun crypto_aead_xchacha20poly1305_ietf_keygen(k: ByteArray)
        fun crypto_aead_xchacha20poly1305_ietf_encrypt(
            c: ByteArray, clen: LongArray?, m: ByteArray, mlen: Long,
            ad: ByteArray?, adlen: Long, nsec: ByteArray?, npub: ByteArray, k: ByteArray
        ): Int

        fun crypto_aead_xchacha20poly1305_ietf_decrypt(
            m: ByteArray, mlen: LongArray?, nsec: ByteArray?,
            c: ByteArray, clen: Long, ad: ByteArray?, adlen: Long, npub: ByteArray, k: ByteArray
        ): Int

        fun crypto_box_keypair(pk: ByteArray, sk: ByteArray): Int
        fun crypto_box_easy(
            c: ByteArray, m: ByteArray, mlen: Long, nonce: ByteArray, pk: ByteArray, sk: ByteArray
        ): Int

        fun crypto_box_open_easy(
            m: ByteArray, c: ByteArray, clen: Long, nonce: ByteArray, pk: ByteArray, sk: ByteArray
        ): Int

        fun crypto_sign_keypair(pk: ByteArray, sk: ByteArray): Int
        fun crypto_sign(sm: ByteArray, smlen: LongArray?, m: ByteArray, mlen: Long, sk: ByteArray): Int
        fun crypto_sign_open(
            m: ByteArray, mlen: LongArray?, sm: ByteArray, smlen: Long, pk: ByteArray
        ): Int

        fun crypto_kdf_derive_from_key(
            subkey: ByteArray, subkey_len: Long, subkey_id: Long, ctx: ByteArray, key: ByteArray
        ): Int

        fun crypto_pwhash(
            out: ByteArray, outlen: Long, passwd: ByteArray, pwlen: Long,
            salt: ByteArray, opslimit: Long, memlimit: Long, alg: Int
        ): Int

        fun crypto_generichash(
            out: ByteArray, outlen: Long, `in`: ByteArray, inlen: Long, key: ByteArray?, keylen: Long
        ): Int

        fun randombytes_buf(buf: ByteArray, size: Long)
        fun randombytes_random(): Long
    }

    private val sodium: Sodium = Native.load("sodium", Sodium::class.java)

    private val hexEncoder = object {
        fun encode(bytes: ByteArray): String = HexFormat.of().formatHex(bytes)
        fun decode(text: String): ByteArray = HexFormat.of().parseHex(text)
    }
    private val base64Encoder = object {
        fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
        fun decode(text: String): ByteArray = Base64.getDecoder().decode(text)
    }
    private val base64UrlEncoder = object {
        fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        fun decode(text: String): ByteArray = Base64.getUrlDecoder().decode(text)
    }

    override fun createRandomId(length: Int, alphabet: AlphabetType): String {
        return NanoId.generate(size = length, alphabet = alphabet.alphabet)
    }

    override fun createNewSymmetricKey(): String {
        val key = ByteArray(AEAD_KEYBYTES)
        sodium.crypto_aead_xchacha20poly1305_ietf_keygen(key)
        return key.encodeWithCipherAlg()
    }

    override fun createNewSymmetricKeyForDerivation(): String {
        val key = ByteArray(AEAD_KEYBYTES)
        sodium.crypto_aead_xchacha20poly1305_ietf_keygen(key)
        return key.encodeWithCipherAlg(algType = CipherAlgType.DEFAULT_KEY_DERIVE)
    }

    override fun createNewCryptoKeyPair(): SimpleKeyPairData {
        val publicKey = ByteArray(BOX_PKBYTES)
        val secretKey = ByteArray(BOX_SKBYTES)
        check(sodium.crypto_box_keypair(publicKey, secretKey) == 0) { "crypto_box_keypair failed" }
        return SimpleKeyPairData(
            privateKey = secretKey.encodeWithCipherAlg(),
            publicKey = publicKey.encodeWithCipherAlg(),
        )
    }

    override fun createNewSignatureKeyPair(): SimpleKeyPairData {
        val publicKey = ByteArray(SIGN_PKBYTES)
        val secretKey = ByteArray(SIGN_SKBYTES)
        check(sodium.crypto_sign_keypair(publicKey, secretKey) == 0) { "crypto_sign_keypair failed" }
        return SimpleKeyPairData(
            privateKey = secretKey.encodeWithCipherAlg(),
            publicKey = publicKey.encodeWithCipherAlg()
        )
    }

    override fun encryptDataWithSymmetricKey(data: String, key: String): String {
        val decodedKey = key.decodeAsCipherPayload()
        when (decodedKey.algorithm) {
            CipherAlgType.DEFAULT -> {
                return encryptAead(data, decodedKey.decodeData())
                    .encodeWithCipherAlg(algType = CipherAlgType.DEFAULT, payload = null)
            }

            CipherAlgType.DEFAULT_KEY_DERIVE -> {
                val keyId = sodium.randombytes_random()
                val newKey = deriveSymmetricKey(
                    key = decodedKey.data,
                    derivedKeyId = keyId,
                    context = "_derive_"
                )
                return encryptAead(data = data, key = newKey.decodeAsCipherPayload().decodeData())
                    .encodeWithCipherAlg(
                        algType = CipherAlgType.DEFAULT_KEY_DERIVE,
                        payload = base64UrlEncoder.encode(keyId.toString().toByteArray(Charsets.UTF_8))
                    )
            }

            null -> throw UnsupportedEncryptionSchemeException("algorithm: ${decodedKey.algorithm}")
        }
    }

    override fun encryptBytesWithSymmetricKey(data: ByteArray, key: String): ByteArray {
        val decodedKey = key.decodeAsCipherPayload()
        if (decodedKey.algorithm != CipherAlgType.DEFAULT) {
            throw UnsupportedEncryptionSchemeException("algorithm: ${decodedKey.algorithm}")
        }
        return encryptAeadBytes(data = data, key = decodedKey.decodeData())
    }

    private fun encryptAead(data: String, key: ByteArray): ByteArray {
        return encryptAeadBytes(data = data.toByteArray(Charsets.UTF_8), key = key)
    }

    private fun encryptAeadBytes(data: ByteArray, key: ByteArray): ByteArray {
        val nonce = ByteArray(AEAD_NPUBBYTES).also { sodium.randombytes_buf(it, it.size.toLong()) }
        val messageBytes = data
        val cipherBytes = ByteArray(AEAD_ABYTES + messageBytes.size)

        val result = sodium.crypto_aead_xchacha20poly1305_ietf_encrypt(
            cipherBytes, null, messageBytes, messageBytes.size.toLong(),
            null, 0, null, nonce, key
        )
        if (result != 0) throw EncryptionException(message = "Could not encrypt message.")
        return nonce + cipherBytes
    }

    override fun decryptDataWithSymmetricKey(data: String, key: String): String {
        val cipher = data.decodeAsCipherPayload()
        val decodedKey = key.decodeAsCipherPayload()

        val algorithmMatches = when (cipher.algorithm) {
            CipherAlgType.DEFAULT -> decodedKey.algorithm == CipherAlgType.DEFAULT || decodedKey.algorithm == CipherAlgType.DEFAULT_KEY_DERIVE
            CipherAlgType.DEFAULT_KEY_DERIVE -> decodedKey.algorithm == CipherAlgType.DEFAULT || decodedKey.algorithm == CipherAlgType.DEFAULT_KEY_DERIVE
            null -> decodedKey.algorithm == null
        }
        if (!algorithmMatches) throw UnsupportedEncryptionSchemeException("algorithm mismatch")

        when (cipher.algorithm) {
            CipherAlgType.DEFAULT -> return decryptAead(cipher, decodedKey.decodeData())

            CipherAlgType.DEFAULT_KEY_DERIVE -> {
                val keyId = cipher.payload
                    ?.let { String(base64UrlEncoder.decode(it), Charsets.UTF_8) }
                    ?.toLongOrNull()
                    ?: throw UnsupportedEncryptionSchemeException("keyId: ${cipher.payload}")
                val newKey = deriveSymmetricKey(
                    key = decodedKey.data,
                    derivedKeyId = keyId,
                    context = "_derive_"
                )
                return decryptAead(cipher, newKey.decodeAsCipherPayload().decodeData())
            }

            null -> throw UnsupportedEncryptionSchemeException("algorithm: ${cipher.algorithm}")
        }
    }

    override fun decryptBytesWithSymmetricKey(data: ByteArray, key: String): ByteArray {
        val decodedKey = key.decodeAsCipherPayload()
        if (decodedKey.algorithm != CipherAlgType.DEFAULT) {
            throw UnsupportedEncryptionSchemeException("algorithm: ${decodedKey.algorithm}")
        }
        return decryptAeadBytes(source = data, key = decodedKey.decodeData())
    }

    private fun decryptAead(cipher: CipherAlg, key: ByteArray): String {
        return String(decryptAeadBytes(source = cipher.decodeData(), key = key), Charsets.UTF_8)
    }

    private fun decryptAeadBytes(source: ByteArray, key: ByteArray): ByteArray {
        if (source.size < AEAD_NPUBBYTES + AEAD_ABYTES) {
            throw DecryptionException(type = "symmetric", message = "Message too short.")
        }
        val nonce = source.sliceArray(0 until AEAD_NPUBBYTES)
        val cipherBytes = source.sliceArray(AEAD_NPUBBYTES until source.size)
        val messageBytes = ByteArray(cipherBytes.size - AEAD_ABYTES)

        val result = sodium.crypto_aead_xchacha20poly1305_ietf_decrypt(
            messageBytes, null, null,
            cipherBytes, cipherBytes.size.toLong(), null, 0, nonce, key
        )
        if (result != 0) throw DecryptionException(type = "symmetric", message = "Could not decrypt message.")
        return messageBytes
    }

    override fun deriveSymmetricKey(key: String, derivedKeyId: Long, context: String): String {
        val decodedKey = key.decodeAsCipherPayload()
        when (decodedKey.algorithm) {
            CipherAlgType.DEFAULT, CipherAlgType.DEFAULT_KEY_DERIVE -> {
                val derivedKey = ByteArray(KDF_KEYBYTES)
                val ctx = context.toByteArray(Charsets.UTF_8)
                require(ctx.size == 8) { "KDF context must be exactly 8 bytes" }
                val rc = sodium.crypto_kdf_derive_from_key(
                    derivedKey, derivedKey.size.toLong(), derivedKeyId, ctx, decodedKey.decodeData()
                )
                if (rc != 0) throw CryptoException("Could not derive key.")
                return derivedKey.encodeWithCipherAlg()
            }

            else -> throw UnsupportedEncryptionSchemeException(scheme = "algorithm ${decodedKey.algorithm}")
        }
    }

    override suspend fun deriveKeyFromPassword(password: String, salt: String, alg: KDFAlg): String {
        when (alg.kdfType) {
            KDFType.ARGON2ID -> {
                val saltOutput = ByteArray(PWHASH_SALTBYTES)
                val saltInput = salt.toByteArray(Charsets.UTF_8)
                val hashRc = sodium.crypto_generichash(
                    saltOutput, saltOutput.size.toLong(), saltInput, saltInput.size.toLong(), null, 0
                )
                if (hashRc != 0) throw CryptoException("Error creating password context hash")

                val passwordBytes = password.toByteArray(Charsets.UTF_8)
                val outputKey = ByteArray(alg.keyBytes)
                val result = sodium.crypto_pwhash(
                    outputKey, outputKey.size.toLong(),
                    passwordBytes, passwordBytes.size.toLong(),
                    saltOutput,
                    alg.rounds, alg.memoryBytes,
                    PWHASH_ALG_ARGON2ID13
                )
                if (result != 0) {
                    throw CryptoException(
                        message = "Could not hash your string. This may be due to insufficient " +
                                "memory or your CPU does not support Argon2's instruction set."
                    )
                }

                return when (alg.encodingType) {
                    EncodingType.HEX -> hexEncoder.encode(outputKey)
                    EncodingType.BASE64 -> base64Encoder.encode(outputKey)
                    EncodingType.BASE64_URL, null -> base64UrlEncoder.encode(outputKey)
                }
            }

            null -> throw UnsupportedEncryptionSchemeException(scheme = alg.kdf)
        }
    }

    override fun encryptDataWithKeyPair(data: String, myPrivateKey: String, publicKey: String): String {
        val decodedPrivateKey = myPrivateKey.decodeAsCipherPayload()
        val decodedPublicKey = publicKey.decodeAsCipherPayload()
        if (decodedPrivateKey.algorithm != decodedPublicKey.algorithm) {
            throw UnsupportedEncryptionSchemeException("algorithm mismatch")
        }

        when (decodedPublicKey.algorithm) {
            CipherAlgType.DEFAULT -> {
                val nonce = ByteArray(BOX_NONCEBYTES).also { sodium.randombytes_buf(it, it.size.toLong()) }
                val messageBytes = data.toByteArray(Charsets.UTF_8)
                val cipherBytes = ByteArray(BOX_MACBYTES + messageBytes.size)

                val result = sodium.crypto_box_easy(
                    cipherBytes, messageBytes, messageBytes.size.toLong(),
                    nonce, decodedPublicKey.decodeData(), decodedPrivateKey.decodeData()
                )
                if (result != 0) throw EncryptionException(message = "Could not encrypt your message.")
                return (nonce + cipherBytes).encodeWithCipherAlg()
            }

            else -> throw UnsupportedEncryptionSchemeException("algorithm: ${decodedPublicKey.algorithm}")
        }
    }

    override fun decryptDataWithKeyPair(data: String, myPrivateKey: String, publicKey: String): String {
        val cipher = data.decodeAsCipherPayload()
        val decodedPrivateKey = myPrivateKey.decodeAsCipherPayload()
        val decodedPublicKey = publicKey.decodeAsCipherPayload()
        if (decodedPrivateKey.algorithm != decodedPublicKey.algorithm) {
            throw UnsupportedEncryptionSchemeException("algorithm mismatch")
        }
        if (cipher.algorithm != decodedPublicKey.algorithm) {
            throw UnsupportedEncryptionSchemeException("algorithm mismatch")
        }

        when (cipher.algorithm) {
            CipherAlgType.DEFAULT -> {
                val source = cipher.decodeData()
                val nonce = source.sliceArray(0 until BOX_NONCEBYTES)
                val content = source.sliceArray(BOX_NONCEBYTES until source.size)
                val message = ByteArray(content.size - BOX_MACBYTES)

                val res = sodium.crypto_box_open_easy(
                    message, content, content.size.toLong(),
                    nonce, decodedPublicKey.decodeData(), decodedPrivateKey.decodeData()
                )
                if (res != 0) {
                    throw DecryptionException(type = "keyPair", message = "Could not decrypt your message.")
                }
                return String(message, Charsets.UTF_8)
            }

            else -> throw UnsupportedEncryptionSchemeException("algorithm: ${cipher.algorithm}")
        }
    }

    override fun signData(data: String, myPrivateKey: String): String {
        val decodedPrivateKey = myPrivateKey.decodeAsCipherPayload()
        when (decodedPrivateKey.algorithm) {
            CipherAlgType.DEFAULT -> {
                val messageBytes = data.toByteArray(Charsets.UTF_8)
                val signedMessage = ByteArray(SIGN_BYTES + messageBytes.size)
                val result = sodium.crypto_sign(
                    signedMessage, null, messageBytes, messageBytes.size.toLong(), decodedPrivateKey.decodeData()
                )
                if (result != 0) throw CryptoException("Could not sign your message.")
                return signedMessage.encodeWithCipherAlg()
            }

            else -> throw UnsupportedEncryptionSchemeException("algorithm: ${decodedPrivateKey.algorithm}")
        }
    }

    override fun verifySignature(data: String, publicKey: String): String? {
        val signedData = data.decodeAsCipherPayload()
        val decodedPublicKey = publicKey.decodeAsCipherPayload()
        if (signedData.algorithm != decodedPublicKey.algorithm) {
            throw UnsupportedEncryptionSchemeException("algorithm mismatch")
        }

        when (signedData.algorithm) {
            CipherAlgType.DEFAULT -> {
                val signedMessageBytes = signedData.decodeData()
                val messageBytes = ByteArray(signedMessageBytes.size - SIGN_BYTES)
                val result = sodium.crypto_sign_open(
                    messageBytes, null, signedMessageBytes, signedMessageBytes.size.toLong(),
                    decodedPublicKey.decodeData()
                )
                if (result != 0) return null
                return String(messageBytes, Charsets.UTF_8)
            }

            else -> throw UnsupportedEncryptionSchemeException("algorithm: ${signedData.algorithm}")
        }
    }

    override fun computeHash(data: String, type: HashType, encodingType: EncodingType): String {
        val message = data.toByteArray(Charsets.UTF_8)
        val hash = ByteArray(type.bytes)
        val res = sodium.crypto_generichash(hash, hash.size.toLong(), message, message.size.toLong(), null, 0)
        if (res != 0) throw CryptoException("Could not hash the message.")

        return when (encodingType) {
            EncodingType.HEX -> hexEncoder.encode(hash)
            EncodingType.BASE64 -> base64Encoder.encode(hash)
            EncodingType.BASE64_URL -> base64UrlEncoder.encode(hash)
        }
    }

    private fun ByteArray.encodeWithCipherAlg(
        algType: CipherAlgType = CipherAlgType.DEFAULT,
        payload: String? = null
    ): String {
        return CipherAlg(
            algType = algType,
            encodingType = EncodingType.BASE64_URL,
            payload = payload,
            data = base64UrlEncoder.encode(this)
        ).encode(skipTagsIfDefault = true)
    }

    private fun String.decodeAsCipherPayload(): CipherAlg = CipherAlg.decode(this)

    private fun CipherAlg.decodeData(): ByteArray = when (encodingType) {
        EncodingType.HEX -> hexEncoder.decode(data)
        EncodingType.BASE64 -> base64Encoder.decode(data)
        EncodingType.BASE64_URL -> base64UrlEncoder.decode(data)
        null -> throw UnsupportedEncryptionSchemeException("encoding: ${encodingType}")
    }

    private companion object {
        const val AEAD_KEYBYTES = 32
        const val AEAD_NPUBBYTES = 24
        const val AEAD_ABYTES = 16
        const val BOX_PKBYTES = 32
        const val BOX_SKBYTES = 32
        const val BOX_NONCEBYTES = 24
        const val BOX_MACBYTES = 16
        const val SIGN_PKBYTES = 32
        const val SIGN_SKBYTES = 64
        const val SIGN_BYTES = 64
        const val KDF_KEYBYTES = 32
        const val PWHASH_SALTBYTES = 16
        const val PWHASH_ALG_ARGON2ID13 = 2
    }
}
