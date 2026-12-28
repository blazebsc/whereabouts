package app.paralino.core.provider

import app.paralino.core.crypto.CryptoCore
import app.paralino.core.domain.recovery.RecoveryKitCodec
import app.paralino.core.domain.recovery.RecoveryKitException
import app.paralino.core.domain.recovery.RecoveryKitPayload
import app.paralino.core.domain.recovery.RecoveryKitPassphraseException
import app.paralino.core.models.raw.UserCryptoKeyRaw
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import qrcode.raw.ErrorCorrectionLevel
import qrcode.raw.QRCodeProcessor

class RecoveryKitRealCryptoTest {
    @Test
    fun realLibsodiumRoundTripCopiesNoPlaintext() : Unit = runBlocking {
        val crypto = CryptoCore(CryptoFrameworkLibsodiumDesktop())
        val personalKey = crypto.getNewSymmetricKey()
        val identity = crypto.getNewSignatureKeyPair()
        val key = UserCryptoKeyRaw(
            id = "key-1",
            ownerUserId = "user-real",
            encryptedSymmetricKey = "unused-encrypted-symmetric-key",
            encryptedPrivateKey = crypto.encryptDataWithKey(identity.privateKey, personalKey),
            encryptedPublicKey = crypto.encryptDataWithKey(identity.publicKey, personalKey),
            publicKey = identity.publicKey,
            oldMasterKeys = null,
            loginSalt = "login-salt",
            dataSalt = "data-salt",
            loginAlg = "{}",
            dataAlg = "{}",
            schemeVersion = "2.0",
            userKeyVersion = 7,
            encryptedContactEmail = crypto.encryptDataWithKey("recovery-test@example.test", personalKey),
        )
        val payload = RecoveryKitPayload(
            ownerUserId = "user-real",
            keyVersion = 7,
            personalKey = personalKey,
            contactEmail = "recovery-test@example.test",
            key = key,
            createdAtMs = 1_735_000_000_000,
        )
        val codec = RecoveryKitCodec(crypto)
        val passphrase = "a-strong-offline-passphrase"

        val kit = codec.encrypt(payload, passphrase)
        assertTrue(kit.contains(RecoveryKitCodec.ARMOR_BEGIN))
        assertFalse(kit.contains("user-real"))
        assertFalse(kit.contains(personalKey))
        assertFalse(kit.contains("recovery-test@example.test"))
        assertFalse(kit.contains(identity.privateKey))

        assertEquals(payload, codec.decrypt(kit, passphrase))

        val compact = codec.compact(kit)
        assertFalse(compact.contains('\n'))
        val matrix = QRCodeProcessor(compact, ErrorCorrectionLevel.LOW).encode()
        assertTrue(matrix.size > 0)
        assertEquals(payload, codec.decrypt(compact, passphrase))

        assertFailsWith<RecoveryKitPassphraseException> { codec.decrypt(kit, "wrong-passphrase") }

        val tampered = compact.replace("\"d\":\"", "\"d\":\"AA")
        assertFailsWith<RecoveryKitException> { codec.decrypt(tampered, passphrase) }
        Unit
    }
}
