package com.meridian.finance

import com.meridian.finance.data.repository.PortfolioRepository
import com.meridian.finance.security.EnvelopeCryptoEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

class EnvelopeCryptoEngineTest {

    @Test
    fun wrapAndUnwrapDekWithPin_roundTripsIdentically() {
        val dek = EnvelopeCryptoEngine.generateRandomDek()
        assertEquals(32, dek.size)

        val slot = EnvelopeCryptoEngine.wrapDekWithPin(
            dek = dek,
            pin = "482910".toCharArray(),
            iterations = 10_000
        )
        val unwrapped = EnvelopeCryptoEngine.unwrapDekWithPin(slot, "482910".toCharArray())
        assertArrayEquals(dek, unwrapped)
    }

    @Test
    fun unwrapDekWithWrongPin_rejectsWithAeadBadTag() {
        val dek = EnvelopeCryptoEngine.generateRandomDek()
        val slot = EnvelopeCryptoEngine.wrapDekWithPin(
            dek = dek,
            pin = "123456".toCharArray(),
            iterations = 10_000
        )
        try {
            EnvelopeCryptoEngine.unwrapDekWithPin(slot, "654321".toCharArray())
            fail("Expected AEADBadTagException for wrong PIN")
        } catch (_: AEADBadTagException) {
            // Expected authenticated encryption rejection
        }
    }

    @Test
    fun unwrapDekWithTamperedCiphertext_rejectsWithAeadBadTag() {
        val dek = EnvelopeCryptoEngine.generateRandomDek()
        val slot = EnvelopeCryptoEngine.wrapDekWithPin(
            dek = dek,
            pin = "908172".toCharArray(),
            iterations = 10_000
        )
        val tamperedBytes = EnvelopeCryptoEngine.decodeBase64(slot.ciphertextBase64).also {
            it[0] = (it[0].toInt() xor 0xFF).toByte()
        }
        val tamperedSlot = slot.copy(ciphertextBase64 = EnvelopeCryptoEngine.encodeBase64(tamperedBytes))

        try {
            EnvelopeCryptoEngine.unwrapDekWithPin(tamperedSlot, "908172".toCharArray())
            fail("Expected AEADBadTagException for tampered ciphertext")
        } catch (_: AEADBadTagException) {
            // Expected GCM integrity check failure
        }
    }

    @Test
    fun hardwareCipherEnvelope_wrapsAndUnwrapsSameDek() {
        val dek = EnvelopeCryptoEngine.generateRandomDek()
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        val hardwareMockKey = keyGen.generateKey()

        val encryptCipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, hardwareMockKey)
        }
        val bioSlot = EnvelopeCryptoEngine.wrapDekWithHardwareCipher(dek, encryptCipher)

        val iv = EnvelopeCryptoEngine.decodeBase64(bioSlot.ivBase64)
        val decryptCipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, hardwareMockKey, GCMParameterSpec(128, iv))
        }
        val unwrapped = EnvelopeCryptoEngine.unwrapDekWithHardwareCipher(bioSlot, decryptCipher)
        assertArrayEquals(dek, unwrapped)
    }

    @Test
    fun pinRotation_reWrapsSameDekWithNewSalt() {
        val dek = EnvelopeCryptoEngine.generateRandomDek()
        val oldSlot = EnvelopeCryptoEngine.wrapDekWithPin(dek, "111111".toCharArray(), iterations = 10_000)
        val newSlot = EnvelopeCryptoEngine.wrapDekWithPin(dek, "222222".toCharArray(), iterations = 10_000)

        assertNotEquals(oldSlot.saltBase64, newSlot.saltBase64)
        assertArrayEquals(dek, EnvelopeCryptoEngine.unwrapDekWithPin(newSlot, "222222".toCharArray()))
    }

    @Test
    fun zeroizeAndSqlCipherHexFormat_behaveSafely() {
        val dek = EnvelopeCryptoEngine.generateRandomDek()
        val hexKey = EnvelopeCryptoEngine.toSqlCipherHexKey(dek)
        assertTrue(hexKey.startsWith("x'") && hexKey.endsWith("'"))
        assertEquals(67, hexKey.length) // x' + 64 hex chars + '

        EnvelopeCryptoEngine.zeroize(dek)
        assertTrue(dek.all { it == 0.toByte() })

        val pinChars = "998877".toCharArray()
        EnvelopeCryptoEngine.zeroize(pinChars)
        assertTrue(pinChars.all { it == '\u0000' })
    }

    @Test
    fun progressiveLockoutSchedule_enforcesCooldownAfterFiveFailures() {
        assertEquals(0L, EnvelopeCryptoEngine.computeLockoutSeconds(4))
        assertEquals(30L, EnvelopeCryptoEngine.computeLockoutSeconds(5))
        assertEquals(30L, EnvelopeCryptoEngine.computeLockoutSeconds(6))
        assertEquals(300L, EnvelopeCryptoEngine.computeLockoutSeconds(7))
        assertEquals(300L, EnvelopeCryptoEngine.computeLockoutSeconds(8))
        assertEquals(900L, EnvelopeCryptoEngine.computeLockoutSeconds(10))
    }

    @Test
    fun backfillRangeSelector_handles30DayAndMultiMonthVaultAbsences() {
        assertEquals("1mo", PortfolioRepository.selectBackfillRange(gapDays = 5, hasExistingHistory = true, forceFullHistory = false))
        assertEquals("3mo", PortfolioRepository.selectBackfillRange(gapDays = 30, hasExistingHistory = true, forceFullHistory = false))
        assertEquals("6mo", PortfolioRepository.selectBackfillRange(gapDays = 100, hasExistingHistory = true, forceFullHistory = false))
        assertEquals("1y", PortfolioRepository.selectBackfillRange(gapDays = 250, hasExistingHistory = true, forceFullHistory = false))
        assertEquals("2y", PortfolioRepository.selectBackfillRange(gapDays = 500, hasExistingHistory = true, forceFullHistory = false))
        assertEquals("5y", PortfolioRepository.selectBackfillRange(gapDays = 900, hasExistingHistory = true, forceFullHistory = false))
    }

    @Test
    fun hardwarePepper_blocksOfflineUnwrapWithoutMatchingDeviceKey() {
        val dek = EnvelopeCryptoEngine.generateRandomDek()
        val deviceKey = KeyGenerator.getInstance("HmacSHA256").apply { init(256) }.generateKey()
        val attackerKey = KeyGenerator.getInstance("HmacSHA256").apply { init(256) }.generateKey()

        fun hmacWith(key: javax.crypto.SecretKey): (ByteArray) -> ByteArray = { data ->
            javax.crypto.Mac.getInstance("HmacSHA256").run {
                init(key)
                doFinal(data)
            }
        }

        val slot = EnvelopeCryptoEngine.wrapDekWithPin(
            dek = dek,
            pin = "482910".toCharArray(),
            iterations = 10_000,
            hardwareHmac = hmacWith(deviceKey)
        )
        assertTrue(slot.hardwarePeppered)

        // Succeeds with correct PIN + same device hardware HMAC key
        val unwrapped = EnvelopeCryptoEngine.unwrapDekWithPin(
            slot = slot,
            pin = "482910".toCharArray(),
            hardwareHmac = hmacWith(deviceKey)
        )
        assertArrayEquals(dek, unwrapped)

        // Even with the CORRECT PIN, a different/missing hardware key cannot unwrap off-device
        try {
            EnvelopeCryptoEngine.unwrapDekWithPin(
                slot = slot,
                pin = "482910".toCharArray(),
                hardwareHmac = hmacWith(attackerKey)
            )
            fail("Expected AEADBadTagException when hardware pepper does not match")
        } catch (_: AEADBadTagException) {
            // Expected offline brute-force defense
        }
    }

    @Test
    fun sqlCipherMigrator_escapesSingleQuotesDefensively() {
        val escaped = com.meridian.finance.security.SqlCipherMigrator.escapeSqlString("/data/user/0/o'connor/db.tmp")
        assertEquals("/data/user/0/o''connor/db.tmp", escaped)
    }

    @Test
    fun sqlCipherPassphraseAndKeyBytes_matchExactlyBetweenMigratorAndSupportFactory() {
        val dek = EnvelopeCryptoEngine.generateRandomDek()
        val passphrase = EnvelopeCryptoEngine.toSqlCipherPassphrase(dek)
        val keyBytes = EnvelopeCryptoEngine.toSqlCipherKeyBytes(dek)

        assertEquals(64, passphrase.length)
        assertTrue(passphrase.all { it in '0'..'9' || it in 'a'..'f' })
        assertArrayEquals(passphrase.toByteArray(java.nio.charset.StandardCharsets.US_ASCII), keyBytes)
    }
}
