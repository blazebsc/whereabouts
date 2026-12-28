package app.paralino.core.domain.recovery

import app.paralino.core.crypto.CryptoCore
import app.paralino.core.crypto.GeneratedUserKeys
import app.paralino.core.crypto.testutils.FakeCryptoServiceProvider
import app.paralino.core.domain.crypto.user.CryptoAccountOperationV2
import app.paralino.core.domain.user.mergeOldMasterKeys
import app.paralino.core.models.mappers.UserKeyMapperCore
import app.paralino.core.models.user.OldMasterKeys
import app.paralino.core.models.user.SymmetricCryptoKeyData
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecoveryKitTest {

    private val passphrase = "correct-horse-battery"

    private suspend fun makeKeys(
        cryptoCore: CryptoCore,
        op: CryptoAccountOperationV2,
        userId: String,
        password: String,
        contactEmail: String,
    ): GeneratedUserKeys {
        val generated = op.generateNewKeysForUser(
            loginAlg = cryptoCore.getDefaultLoginKDFAlg(),
            password = password,
            userId = userId,
            contactEmail = contactEmail,
        )
        return generated
    }

    private fun payloadFor(
        keys: GeneratedUserKeys,
        userId: String,
        version: Long,
        contactEmail: String,
    ) = RecoveryKitPayload(
        ownerUserId = userId,
        keyVersion = version,
        personalKey = keys.userPersonalKey,
        contactEmail = contactEmail,
        key = keys.encryptedKeyData.copy(ownerUserId = userId, userKeyVersion = version),
        createdAtMs = 1_735_000_000_000,
    )

    @Test
    fun exportAndDecrypt_validatesPassphraseAndPayload(): Unit = runBlocking {
        val cryptoCore = CryptoCore(FakeCryptoServiceProvider())
        val op = CryptoAccountOperationV2(cryptoCore)
        val keys = makeKeys(cryptoCore, op, "user-1", "pw-one", "user@example.test")
        val codec = RecoveryKitCodec(cryptoCore)
        val payload = payloadFor(keys, "user-1", 3, "user@example.test")

        val kit = codec.encrypt(payload, passphrase)
        assertTrue(kit.contains(RecoveryKitCodec.ARMOR_BEGIN))
        assertTrue(kit.contains(RecoveryKitCodec.ARMOR_END))

        val decrypted = codec.decrypt(kit, passphrase)
        assertEquals(payload, decrypted)
        val pair = UserKeyMapperCore(cryptoCore).mapKeyPair(decrypted.key, decrypted.personalKey)
        assertEquals(keys.signatureKeyPair.privateKey, pair.privateKey)
        assertEquals(keys.signatureKeyPair.publicKey, pair.publicKey)

        // compact QR/text form carries the same envelope
        val compact = codec.compact(kit)
        assertFalse(compact.contains('\n'))
        assertEquals(decrypted, codec.decrypt(compact, passphrase))

        assertFailsWith<RecoveryKitPassphraseException> { codec.decrypt(kit, "wrong-passphrase") }
        assertFailsWith<RecoveryKitException> { codec.encrypt(payload, "short") }
        assertFailsWith<RecoveryKitFormatException> { codec.decrypt("not a kit", passphrase) }

        val tampered = compact.replace("\"d\":\"", "\"d\":\"x")
        assertFailsWith<RecoveryKitException> { codec.decrypt(tampered, passphrase) }
        Unit
    }

    @Test
    fun recoveryDrill_restoresLegacyMasterKeyAfterKeysLost(): Unit = runBlocking {
        val cryptoCore = CryptoCore(FakeCryptoServiceProvider())
        val op = CryptoAccountOperationV2(cryptoCore)
        val userId = "user-drill"
        val oldKeys = makeKeys(cryptoCore, op, userId, "old-account-password", "old@example.test")
        val oldVersion = 4L
        val secret = "encrypted location/trail payload"
        val oldCiphertext = cryptoCore.encryptDataWithKey(secret, oldKeys.userPersonalKey)

        val codec = RecoveryKitCodec(cryptoCore)
        val kit = codec.encrypt(
            payloadFor(oldKeys, userId, oldVersion, "old@example.test"),
            passphrase,
        )

        // Account reset creates a brand-new identity and personal key with no
        // legacy keys; the old ciphertext is unreadable with the new key.
        val newKeys = makeKeys(cryptoCore, op, userId, "new-account-password", "old@example.test")
        val newVersion = 9L
        assertFailsWith<Exception> {
            cryptoCore.decryptDataWithKey(oldCiphertext, newKeys.userPersonalKey)
        }

        // Restore drill: unlock offline kit, verify identity, retain the new
        // key as legacy too, then decrypt the old ciphertext with the recovered key.
        val restored = codec.decrypt(kit, passphrase)
        val restoredPair = UserKeyMapperCore(cryptoCore).mapKeyPair(restored.key, restored.personalKey)
        val recoveredKeys = GeneratedUserKeys(
            userPersonalKey = restored.personalKey,
            signatureKeyPair = restoredPair,
            encryptedKeyData = restored.key,
        )
        val merged = mergeOldMasterKeys(
            oldKey = recoveredKeys,
            existing = OldMasterKeys(keys = emptyList()),
            extraOldMasterKeys = listOf(SymmetricCryptoKeyData(newKeys.userPersonalKey, newVersion)),
        )
        val legacyKeys = merged.keys.associateBy { it.version }
        assertEquals(restored.personalKey, legacyKeys.getValue(oldVersion).key)
        assertEquals(newKeys.userPersonalKey, legacyKeys.getValue(newVersion).key)
        assertEquals(secret, cryptoCore.decryptDataWithKey(oldCiphertext, legacyKeys.getValue(oldVersion).key))
        Unit
    }

    @Test
    fun mergeOldMasterKeys_deduplicatesVersionsAndKeepsRecoveredFirst() {
        val cryptoCore = CryptoCore(FakeCryptoServiceProvider())
        val op = CryptoAccountOperationV2(cryptoCore)
        val keys = runBlocking { makeKeys(cryptoCore, op, "u", "pw", "a@b.c") }
        val oldKey = GeneratedUserKeys(
            userPersonalKey = keys.userPersonalKey,
            signatureKeyPair = keys.signatureKeyPair,
            encryptedKeyData = keys.encryptedKeyData.copy(userKeyVersion = 2),
        )
        val merged = mergeOldMasterKeys(
            oldKey = oldKey,
            existing = OldMasterKeys(keys = listOf(SymmetricCryptoKeyData("old-1", 1))),
            extraOldMasterKeys = listOf(
                SymmetricCryptoKeyData("dup-2", 2),
                SymmetricCryptoKeyData("current-3", 3),
            ),
        )
        assertEquals(listOf(2L, 3L, 1L), merged.keys.map { it.version })
        assertEquals(keys.userPersonalKey, merged.keys.first { it.version == 2L }.key)
    }
}
