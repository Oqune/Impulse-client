package com.example.impulse.security

import android.content.Context
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Manages post-quantum ML-KEM-768 and Dilithium3 key pairs.
 *
 * Keys are persisted in [SecureStorage] (AES-256-GCM encrypted via Android
 * KeyStore) and cached in memory for the process lifetime. All public
 * accessors return **defensive copies** so callers cannot mutate internal
 * key material.
 *
 * Backup v4 export uses Argon2id + AES-256-GCM
 * with a random 16-character password displayed to the user.
 */
object SecureKeyManager {

    @Volatile private var kemKeyPair: PqcCrypto.KeyPair? = null
    @Volatile private var dsaKeyPair: PqcCrypto.MlDsa65KeyPair? = null

    private val initLock = Any()
    private val secureRandom = SecureRandom()

    private const val PBKDF2_ITERATIONS = 600_000
    private const val AES_KEY_LENGTH = 256
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_LENGTH = 128
    private const val SALT_LENGTH = 16
    const val BACKUP_VERSION: Byte = 0x04
    private const val BACKUP_FILENAME = "key_backup.enc"
    private const val BACKUP_PASSWORD_LENGTH = 16

    /**
     * Ensures both ML-KEM and Dilithium3 key pairs exist, loading from
     * [SecureStorage] or generating fresh ones on first run.
     * Thread-safe: double-checked locking with [initLock].
     */
    fun ensureKeyPair(context: Context) {
        if (kemKeyPair != null && dsaKeyPair != null) return
        synchronized(initLock) {
            if (kemKeyPair != null && dsaKeyPair != null) return
            val secure = SecureStorage(context)
            val kemPriv = secure.getBytes(SecureStorage.KEY_KEM_PRIVATE)
            val kemPub = secure.getBytes(SecureStorage.KEY_KEM_PUBLIC)
            if (kemPriv != null && kemPub != null) {
                kemKeyPair = PqcCrypto.KeyPair(kemPriv, kemPub)
            } else {
                val kp = PqcCrypto.generateKeyPair()
                kemKeyPair = kp
                secure.putBytes(SecureStorage.KEY_KEM_PRIVATE, kp.privateEncoded)
                secure.putBytes(SecureStorage.KEY_KEM_PUBLIC, kp.publicEncoded)
            }
            val dsaPriv = secure.getBytes(SecureStorage.KEY_DSA_PRIVATE)
            val dsaPub = secure.getBytes(SecureStorage.KEY_DSA_PUBLIC)
            if (dsaPriv != null && dsaPub != null) {
                dsaKeyPair = PqcCrypto.MlDsa65KeyPair(dsaPriv, dsaPub)
            } else {
                val dsa = PqcCrypto.generateMlDsa65KeyPair()
                dsaKeyPair = dsa
                secure.putBytes(SecureStorage.KEY_DSA_PRIVATE, dsa.privateEncoded)
                secure.putBytes(SecureStorage.KEY_DSA_PUBLIC, dsa.publicEncoded)
            }
        }
    }

    /** Returns a **copy** of the ML-KEM public key (X509-encoded). Callers must zero after use. */
    fun getKemPublicKey(): ByteArray = (kemKeyPair?.publicEncoded
        ?: throw IllegalStateException("Key pair not generated")).clone()

    /** Returns a **copy** of the ML-KEM private key (PKCS8-encoded). Callers MUST zero after use. */
    fun getKemPrivateKey(): ByteArray = (kemKeyPair?.privateEncoded
        ?: throw IllegalStateException("Key pair not generated")).clone()

    /** Returns a **copy** of the Dilithium3 public key (X509-encoded). */
    fun getDsaPublicKey(): ByteArray = (dsaKeyPair?.publicEncoded
        ?: throw IllegalStateException("DSA key pair not generated")).clone()

    /** SHA-256 fingerprint of the KEM public key, truncated to 32 hex chars. */
    fun getFingerprint(): String {
        val pub = getKemPublicKey()
        return fingerprintForBytes(pub)
    }

    /** Null out in-memory key pairs so the next [ensureKeyPair] call regenerates from storage. */
    fun clearInMemoryKeys() {
        synchronized(initLock) {
            kemKeyPair?.privateEncoded?.fill(0)
            kemKeyPair = null
            dsaKeyPair?.privateEncoded?.fill(0)
            dsaKeyPair = null
        }
    }

    /** SHA-256 fingerprint of arbitrary bytes, truncated to 32 hex chars. */
    fun fingerprintForBytes(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return com.example.impulse.util.bytesToHex(digest.digest(data)).take(32)
    }

    /** ML-KEM-768 encapsulation for [recipientPubKey]. Returns (encapsulatedKey, sharedSecret). */
    fun encapsulateKem(recipientPubKey: ByteArray): Pair<ByteArray, ByteArray> =
        PqcCrypto.encapsulateKem(recipientPubKey)

    /** ML-KEM-768 decapsulation. Returns the 32-byte shared secret. */
    fun decapsulateKem(encapsulatedKey: ByteArray): ByteArray {
        val priv = getKemPrivateKey()
        return try {
            PqcCrypto.decapsulateKem(encapsulatedKey, priv)
        } finally {
            // Zero the in-memory private-key clone after use (mirror signDsa)
            // so it does not linger in the heap between calls.
            priv.fill(0)
        }
    }

    /** Signs [data] with the Dilithium3 private key. */
    fun signDsa(data: ByteArray): ByteArray {
        val priv = dsaKeyPair?.privateEncoded?.clone()
            ?: throw IllegalStateException("DSA key pair not generated")
        return try {
            PqcCrypto.signMlDsa65(priv, data)
        } finally {
            priv.fill(0)
        }
    }

    /** Verifies a Dilithium3 [signature] over [data] using [publicKey]. */
    fun verifyDsa(publicKey: ByteArray, data: ByteArray, signature: ByteArray): Boolean =
        PqcCrypto.verifyMlDsa65(publicKey, data, signature)

    /**
     * Exports the ML-KEM and Dilithium3 private keys as an encrypted backup file.
     * The user-selected location is used via [ACTION_OPEN_DOCUMENT_TREE].
     * Returns the backup password (16 chars) that must be shown to the user.
     */
    fun exportKeyBackup(context: Context, treeUri: android.net.Uri): String {
        val password = generatePassword(BACKUP_PASSWORD_LENGTH)
        val salt = ByteArray(SALT_LENGTH).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(GCM_IV_LENGTH).also { secureRandom.nextBytes(it) }

        val secure = SecureStorage(context)
        var kemPriv: ByteArray? = null
        var kemPub: ByteArray? = null
        var dsaPriv: ByteArray? = null
        var dsaPub: ByteArray? = null
        var aesKey: ByteArray? = null
        var payload: ByteArray? = null
        var encrypted: ByteArray? = null
        var out: ByteArray? = null
        try {
            kemPriv = secure.getBytes(SecureStorage.KEY_KEM_PRIVATE)
                ?: throw IllegalStateException("No ML-KEM private key to export")
            kemPub = secure.getBytes(SecureStorage.KEY_KEM_PUBLIC)
                ?: throw IllegalStateException("No ML-KEM public key to export")
            dsaPriv = secure.getBytes(SecureStorage.KEY_DSA_PRIVATE)
                ?: throw IllegalStateException("No Dilithium3 private key to export")
            dsaPub = secure.getBytes(SecureStorage.KEY_DSA_PUBLIC)
                ?: throw IllegalStateException("No Dilithium3 public key to export")

            aesKey = argon2DeriveKey(password, salt)

            payload = buildBackupPayload(kemPriv, dsaPriv)
            encrypted = aesGcmEncrypt(aesKey, iv, payload)

            val bytes = ByteArrayOutputStream()
            bytes.write(BACKUP_VERSION.toInt())
            bytes.write(salt)
            bytes.write(iv)
            bytes.write(intToLittleEndian(encrypted.size))
            bytes.write(encrypted)
            bytes.write(intToLittleEndian(kemPub.size))
            bytes.write(kemPub)
            bytes.write(intToLittleEndian(dsaPub.size))
            bytes.write(dsaPub)
            out = bytes.toByteArray()

            val resolver = context.contentResolver
            val mimeType = "application/octet-stream"
            val fileUri = android.provider.DocumentsContract.createDocument(
                resolver, treeUri, mimeType, BACKUP_FILENAME
            ) ?: throw IOException("Failed to create backup file")
            resolver.openOutputStream(fileUri)?.use { it.write(out) }
                ?: throw IOException("Failed to write backup file")
            return password
        } finally {
            kemPriv?.fill(0)
            kemPub?.fill(0)
            dsaPriv?.fill(0)
            dsaPub?.fill(0)
            aesKey?.fill(0)
            payload?.fill(0)
            encrypted?.fill(0)
            out?.fill(0)
        }
    }

    fun importKeyBackup(context: Context, file: android.net.Uri, password: String): Boolean {
        val resolver = context.contentResolver
        val bytes = resolver.openInputStream(file)?.use { it.readBytes() }
            ?: throw IOException("Failed to read backup file")

        require(bytes.size > 33) { "Backup file too small" }
        val version = bytes[0]
        require(
            version == BACKUP_VERSION ||
                version == 0x03.toByte() ||
                version == 0x01.toByte() ||
                version == 0x02.toByte()
        ) {
            "Unsupported backup version: $version"
        }

        val salt = bytes.copyOfRange(1, 1 + SALT_LENGTH)
        val iv = bytes.copyOfRange(1 + SALT_LENGTH, 1 + SALT_LENGTH + GCM_IV_LENGTH)
        val encKeyLenOffset = 1 + SALT_LENGTH + GCM_IV_LENGTH
        require(encKeyLenOffset + 4 <= bytes.size) { "Backup file truncated" }
        val encKeyLen = intFromLittleEndian(bytes, encKeyLenOffset)
        require(encKeyLen >= 0 && encKeyLenOffset + 4 + encKeyLen <= bytes.size) { "Backup file truncated" }
        val encKeyDataEnd = encKeyLenOffset + 4 + encKeyLen
        val encrypted = bytes.copyOfRange(encKeyLenOffset + 4, encKeyDataEnd)

        val aesKey = if (version >= 0x04.toByte()) {
            argon2DeriveKey(password, salt)
        } else {
            pbkdf2(password.toCharArray(), salt, PBKDF2_ITERATIONS, AES_KEY_LENGTH)
        }
        val decrypted = try {
            aesGcmDecrypt(aesKey, iv, encrypted)
        } finally {
            aesKey.fill(0)
            encrypted.fill(0)
        }

        var kemPriv: ByteArray? = null
        var kemPub: ByteArray? = null
        var dsaPriv: ByteArray? = null
        var dsaPub: ByteArray? = null

        try {
            if (version >= 0x03.toByte()) {
                // v3 payload = kemPrivLen(4) || kemPriv || dsaPrivLen(4) || dsaPriv
                val (k, d) = parseBackupPayload(decrypted)
                kemPriv = k
                dsaPriv = d

                var pubOff = encKeyDataEnd
                require(pubOff + 4 <= bytes.size) { "Backup file truncated" }
                val kemPubLen = intFromLittleEndian(bytes, pubOff)
                pubOff += 4
                require(kemPubLen >= 0 && pubOff + kemPubLen <= bytes.size) { "Backup file truncated" }
                kemPub = bytes.copyOfRange(pubOff, pubOff + kemPubLen)
                pubOff += kemPubLen
                require(pubOff + 4 <= bytes.size) { "Backup file truncated" }
                val dsaPubLen = intFromLittleEndian(bytes, pubOff)
                pubOff += 4
                require(dsaPubLen >= 0 && pubOff + dsaPubLen <= bytes.size) { "Backup file truncated" }
                dsaPub = bytes.copyOfRange(pubOff, pubOff + dsaPubLen)
                pubOff += dsaPubLen
                require(pubOff == bytes.size) { "Backup file has trailing bytes" }
            } else {
                // v1/v2 carried only the ML-KEM key pair.
                kemPriv = decrypted.copyOf()
                if (version >= 0x02.toByte() && encKeyDataEnd + 4 <= bytes.size) {
                    val pubLen = intFromLittleEndian(bytes, encKeyDataEnd)
                    require(pubLen >= 0 && encKeyDataEnd + 4 + pubLen <= bytes.size) { "Backup file truncated" }
                    kemPub = bytes.copyOfRange(encKeyDataEnd + 4, encKeyDataEnd + 4 + pubLen)
                } else {
                    val fresh = PqcCrypto.generateKeyPair()
                    fresh.privateEncoded.fill(0)
                    kemPub = fresh.publicEncoded
                }
                val dsa = PqcCrypto.generateMlDsa65KeyPair()
                dsaPriv = dsa.privateEncoded
                dsaPub = dsa.publicEncoded
            }

            PqcCrypto.validateKemPublicKey(kemPub)
            PqcCrypto.validateDsaPublicKey(dsaPub)

            val secure = SecureStorage(context)
            secure.putBytes(SecureStorage.KEY_KEM_PRIVATE, kemPriv)
            secure.putBytes(SecureStorage.KEY_KEM_PUBLIC, kemPub)
            kemKeyPair = PqcCrypto.KeyPair(kemPriv.clone(), kemPub.clone())

            secure.putBytes(SecureStorage.KEY_DSA_PRIVATE, dsaPriv)
            secure.putBytes(SecureStorage.KEY_DSA_PUBLIC, dsaPub)
            dsaKeyPair = PqcCrypto.MlDsa65KeyPair(dsaPriv.clone(), dsaPub.clone())

            return true
        } finally {
            kemPriv?.fill(0)
            kemPub?.fill(0)
            dsaPriv?.fill(0)
            dsaPub?.fill(0)
            decrypted.fill(0)
        }
    }

    private fun generatePassword(length: Int): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!@#$%^&*"
        return (1..length).map { chars[secureRandom.nextInt(chars.length)] }.joinToString("")
    }

    internal fun argon2DeriveKey(
        password: String,
        salt: ByteArray,
        memKB: Int = 47104,
        iterations: Int = 3,
        parallelism: Int = 1
    ): ByteArray {
        val params = org.bouncycastle.crypto.params.Argon2Parameters.Builder(
            org.bouncycastle.crypto.params.Argon2Parameters.ARGON2_id
        )
            .withSalt(salt)
            .withParallelism(parallelism.coerceAtLeast(1))
            .withMemoryAsKB(memKB.coerceAtLeast(47104))
            .withIterations(iterations.coerceAtLeast(3))
            .withVersion(0x13)
            .build()
        val generator = org.bouncycastle.crypto.generators.Argon2BytesGenerator()
        generator.init(params)
        val output = ByteArray(32)
        val encoded = password.toByteArray(Charsets.UTF_8)
        try {
            generator.generateBytes(encoded, output, 0, output.size)
            return output
        } finally {
            encoded.fill(0)
        }
    }

    internal fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int, keyLengthBits: Int): ByteArray {
        try {
            val spec = PBEKeySpec(password, salt, iterations, keyLengthBits)
            try {
                return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        } finally {
            password.fill('\u0000')
        }
    }

    private fun aesGcmEncrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        val secretKey = SecretKeySpec(key, "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH, iv))
        return cipher.doFinal(data)
    }

    private fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        val secretKey = SecretKeySpec(key, "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH, iv))
        return cipher.doFinal(data)
    }

    internal fun intToLittleEndian(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        (value shr 8 and 0xFF).toByte(),
        (value shr 16 and 0xFF).toByte(),
        (value shr 24 and 0xFF).toByte()
    )

    internal fun intFromLittleEndian(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    /**
     * Serialises both private keys for backup v3:
     * kemPrivLen(4) || kemPriv || dsaPrivLen(4) || dsaPriv.
     */
    internal fun buildBackupPayload(kemPriv: ByteArray, dsaPriv: ByteArray): ByteArray {
        return java.nio.ByteBuffer.allocate(8 + kemPriv.size + dsaPriv.size)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putInt(kemPriv.size).put(kemPriv)
            .putInt(dsaPriv.size).put(dsaPriv)
            .array()
    }

    /**
     * Parses a backup v3 payload. Returns (kemPriv, dsaPriv).
     * Throws on malformed input (bounds-checked).
     */
    internal fun parseBackupPayload(payload: ByteArray): Pair<ByteArray, ByteArray> {
        require(payload.size >= 8) { "Backup payload truncated" }
        val kemSize = intFromLittleEndian(payload, 0)
        require(kemSize in 0..(payload.size - 8)) { "Invalid KEM key length" }
        val dsaOffset = 8 + kemSize
        val dsaSize = intFromLittleEndian(payload, dsaOffset - 4)
        require(dsaSize == payload.size - dsaOffset) { "Invalid signature key length" }
        // Validate the entire layout before allocating either private key.
        return payload.copyOfRange(4, dsaOffset - 4) to payload.copyOfRange(dsaOffset, payload.size)
    }
}
