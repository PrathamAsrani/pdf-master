package app.pdfmaster.core.pdf

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class PdfWrongPasswordException : Exception("That password does not open this PDF.")
internal class PdfUnsupportedEncryptionException(reason: String) : Exception(reason)

/**
 * The PDF Standard security handler: checks a password and decrypts strings
 * and streams with the key it yields. Covers every revision a password can
 * open — RC4 40/128-bit (R2, R3), AES-128 (R4) and AES-256 (R5, R6).
 *
 * Certificate security (/Adobe.PubSec) needs a private key, not a password,
 * and is reported as unsupported rather than attempted.
 *
 * Only `java.security` and `javax.crypto` are used, and RC4 is written out
 * here rather than looked up: its provider name differs between the JVM the
 * tests run on and the device.
 */
internal class PdfStandardSecurity private constructor(
    private val fileKey: ByteArray,
    private val stringMethod: Method,
    private val streamMethod: Method,
    val encryptMetadata: Boolean,
) {

    enum class Method { NONE, RC4, AES_128, AES_256 }

    fun decryptString(number: Int, generation: Int, bytes: ByteArray) = decrypt(stringMethod, number, generation, bytes)
    fun decryptStream(number: Int, generation: Int, bytes: ByteArray) = decrypt(streamMethod, number, generation, bytes)

    private fun decrypt(method: Method, number: Int, generation: Int, bytes: ByteArray): ByteArray = when (method) {
        Method.NONE -> bytes
        Method.RC4 -> rc4(objectKey(number, generation, aes = false), bytes)
        Method.AES_128 -> aesCbc(objectKey(number, generation, aes = true), bytes)
        Method.AES_256 -> aesCbc(fileKey, bytes)
    }

    /** Algorithm 1: the file key salted with the object's number and generation. */
    private fun objectKey(number: Int, generation: Int, aes: Boolean): ByteArray {
        val md5 = MessageDigest.getInstance("MD5")
        md5.update(fileKey)
        md5.update(byteArrayOf(number.toByte(), (number shr 8).toByte(), (number shr 16).toByte()))
        md5.update(byteArrayOf(generation.toByte(), (generation shr 8).toByte()))
        if (aes) md5.update(AES_SALT)
        return md5.digest().copyOf(minOf(fileKey.size + 5, 16))
    }

    companion object {

        /**
         * The handler for [encrypt], or null when [password] is neither the
         * user nor the owner password. [firstId] is the first half of the
         * trailer's /ID, which older revisions mix into the key.
         */
        fun open(encrypt: PdfDictionary, firstId: ByteArray, password: String): PdfStandardSecurity? {
            val filter = (encrypt["Filter"] as? PdfNameObject)?.name
            if (filter != "Standard") throw PdfUnsupportedEncryptionException("Security handler $filter")

            val version = encrypt.int("V") ?: 0
            val revision = encrypt.int("R") ?: throw PdfUnsupportedEncryptionException("No revision")
            val owner = encrypt.bytes("O") ?: throw PdfUnsupportedEncryptionException("No /O")
            val user = encrypt.bytes("U") ?: throw PdfUnsupportedEncryptionException("No /U")
            val encryptMetadata = (encrypt["EncryptMetadata"] as? PdfBoolean)?.value ?: true

            val stringMethod = methodFor(encrypt, version, "StrF")
            val streamMethod = methodFor(encrypt, version, "StmF")

            val key = if (revision >= 5) {
                modernKey(password, revision, owner, user, encrypt.bytes("OE"), encrypt.bytes("UE"))
            } else {
                val length = if (revision == 2) 5 else ((encrypt.int("Length") ?: if (version >= 4) 128 else 40) / 8).coerceIn(5, 16)
                val permissions = encrypt.int("P") ?: throw PdfUnsupportedEncryptionException("No /P")
                LegacyKey(revision, length, owner, user, permissions, firstId, encryptMetadata).open(password)
            } ?: return null

            return PdfStandardSecurity(key, stringMethod, streamMethod, encryptMetadata)
        }

        /** V1–2 are RC4 throughout; V4–5 name a crypt filter for strings and streams separately. */
        private fun methodFor(encrypt: PdfDictionary, version: Int, which: String): Method = when (version) {
            1, 2 -> Method.RC4
            4, 5 -> {
                val filterName = (encrypt[which] as? PdfNameObject)?.name ?: "Identity"
                if (filterName == "Identity") {
                    Method.NONE
                } else {
                    val filters = encrypt["CF"] as? PdfDictionary
                    val filter = filters?.get(filterName) as? PdfDictionary
                    when ((filter?.get("CFM") as? PdfNameObject)?.name) {
                        "V2" -> Method.RC4
                        "AESV2" -> Method.AES_128
                        "AESV3" -> Method.AES_256
                        "None", null -> Method.NONE
                        else -> throw PdfUnsupportedEncryptionException("Crypt filter method")
                    }
                }
            }
            else -> throw PdfUnsupportedEncryptionException("Encryption version $version")
        }

        /** R5 and R6 (AES-256): the owner password is tried first, then the user password. */
        private fun modernKey(
            password: String,
            revision: Int,
            owner: ByteArray,
            user: ByteArray,
            ownerKey: ByteArray?,
            userKey: ByteArray?,
        ): ByteArray? {
            if (owner.size < 48 || user.size < 48) return null
            val secret = password.toByteArray(Charsets.UTF_8).let { it.copyOf(minOf(it.size, 127)) }
            val user48 = user.copyOf(48)

            fun unwrap(wrapped: ByteArray?, intermediate: ByteArray): ByteArray? {
                if (wrapped == null || wrapped.size < 32) return null
                val cipher = Cipher.getInstance("AES/CBC/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(intermediate, "AES"), IvParameterSpec(ByteArray(16)))
                return cipher.doFinal(wrapped, 0, 32)
            }

            if (hash2B(secret, owner.copyOfRange(32, 40), user48, revision).contentEquals(owner.copyOf(32))) {
                return unwrap(ownerKey, hash2B(secret, owner.copyOfRange(40, 48), user48, revision))
            }
            if (hash2B(secret, user.copyOfRange(32, 40), ByteArray(0), revision).contentEquals(user.copyOf(32))) {
                return unwrap(userKey, hash2B(secret, user.copyOfRange(40, 48), ByteArray(0), revision))
            }
            return null
        }

        /** Algorithm 2.B. R5 stops after the first SHA-256; R6 hardens it with rounds of AES and SHA-2. */
        internal fun hash2B(password: ByteArray, salt: ByteArray, extra: ByteArray, revision: Int): ByteArray {
            var k = MessageDigest.getInstance("SHA-256").digest(password + salt + extra)
            if (revision == 5) return k

            val aes = Cipher.getInstance("AES/CBC/NoPadding")
            var round = 0
            var last: Int
            do {
                val block = password + k + extra
                val repeated = ByteArray(block.size * 64)
                for (i in 0 until 64) System.arraycopy(block, 0, repeated, i * block.size, block.size)
                aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(k.copyOf(16), "AES"), IvParameterSpec(k.copyOfRange(16, 32)))
                val encrypted = aes.doFinal(repeated)
                // The first 16 bytes as a big-endian number, mod 3. Since 256 ≡ 1 (mod 3)
                // that is the byte sum mod 3.
                val remainder = (0 until 16).sumOf { encrypted[it].toInt() and 0xFF } % 3
                val digest = when (remainder) { 0 -> "SHA-256"; 1 -> "SHA-384"; else -> "SHA-512" }
                k = MessageDigest.getInstance(digest).digest(encrypted)
                last = encrypted.last().toInt() and 0xFF
                round++
            } while (round < 64 || last > round - 32)
            return k.copyOf(32)
        }

        private fun PdfDictionary.int(key: String) = (this[key] as? PdfNumber)?.value?.toLong()?.toInt()
        private fun PdfDictionary.bytes(key: String) = (this[key] as? PdfStringObject)?.bytes

        private val AES_SALT = byteArrayOf(0x73, 0x41, 0x6C, 0x54) // "sAlT"
    }

    /** R2–R4: MD5 and RC4 over a password padded to 32 bytes. */
    private class LegacyKey(
        private val revision: Int,
        private val length: Int,
        private val owner: ByteArray,
        private val user: ByteArray,
        private val permissions: Int,
        private val firstId: ByteArray,
        private val encryptMetadata: Boolean,
    ) {
        /** The user password opens the file directly; the owner password unlocks the user password. */
        fun open(password: String): ByteArray? {
            val secret = password.toByteArray(Charsets.ISO_8859_1)
            return asUser(secret) ?: asUser(userPasswordFromOwner(secret))
        }

        /** Algorithms 2 and 6. */
        private fun asUser(password: ByteArray): ByteArray? {
            val md5 = MessageDigest.getInstance("MD5")
            md5.update(pad(password))
            md5.update(owner.copyOf(32))
            md5.update(byteArrayOf(permissions.toByte(), (permissions shr 8).toByte(), (permissions shr 16).toByte(), (permissions shr 24).toByte()))
            md5.update(firstId)
            if (revision >= 4 && !encryptMetadata) md5.update(byteArrayOf(-1, -1, -1, -1))
            var hash = md5.digest()
            if (revision >= 3) repeat(50) { hash = md5.digest(hash.copyOf(length)) }
            val key = hash.copyOf(length)

            val matches = if (revision == 2) {
                rc4(key, PADDING).contentEquals(user.copyOf(32))
            } else {
                md5.update(PADDING)
                md5.update(firstId)
                var check = rc4(key, md5.digest())
                for (i in 1..19) check = rc4(xorKey(key, i), check)
                check.contentEquals(user.copyOf(16))
            }
            return if (matches) key else null
        }

        /** Algorithm 7: /O is the user password, encrypted with a key made from the owner password. */
        private fun userPasswordFromOwner(password: ByteArray): ByteArray {
            val md5 = MessageDigest.getInstance("MD5")
            var hash = md5.digest(pad(password))
            if (revision >= 3) repeat(50) { hash = md5.digest(hash) }
            val key = hash.copyOf(length)
            var value = owner.copyOf(32)
            if (revision == 2) {
                value = rc4(key, value)
            } else {
                for (i in 19 downTo 0) value = rc4(xorKey(key, i), value)
            }
            return value
        }

        private fun pad(password: ByteArray): ByteArray {
            val used = minOf(password.size, 32)
            return password.copyOf(used) + PADDING.copyOf(32 - used)
        }

        private fun xorKey(key: ByteArray, value: Int) = ByteArray(key.size) { (key[it].toInt() xor value).toByte() }

        companion object {
            private val PADDING = intArrayOf(
                0x28, 0xBF, 0x4E, 0x5E, 0x4E, 0x75, 0x8A, 0x41, 0x64, 0x00, 0x4E, 0x56, 0xFF, 0xFA, 0x01, 0x08,
                0x2E, 0x2E, 0x00, 0xB6, 0xD0, 0x68, 0x3E, 0x80, 0x2F, 0x0C, 0xA9, 0xFE, 0x64, 0x53, 0x69, 0x7A,
            ).let { values -> ByteArray(values.size) { values[it].toByte() } }
        }
    }
}

/** RC4 is symmetric: the same call encrypts and decrypts. */
internal fun rc4(key: ByteArray, data: ByteArray): ByteArray {
    val state = IntArray(256) { it }
    var j = 0
    for (i in 0 until 256) {
        j = (j + state[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF
        state[i] = state[j].also { state[j] = state[i] }
    }
    val out = ByteArray(data.size)
    var i = 0
    j = 0
    for (n in data.indices) {
        i = (i + 1) and 0xFF
        j = (j + state[i]) and 0xFF
        state[i] = state[j].also { state[j] = state[i] }
        out[n] = (data[n].toInt() xor state[(state[i] + state[j]) and 0xFF]).toByte()
    }
    return out
}

/**
 * AES-CBC with the IV in the first 16 bytes, as PDF stores it. A body that is
 * not a whole number of blocks, or whose padding is damaged, is decrypted as
 * far as it goes rather than thrown away.
 */
private fun aesCbc(key: ByteArray, data: ByteArray): ByteArray {
    if (data.size < 32) return ByteArray(0)
    val iv = IvParameterSpec(data, 0, 16)
    val spec = SecretKeySpec(key, "AES")
    val bodyLength = (data.size - 16) / 16 * 16
    return runCatching {
        Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.DECRYPT_MODE, spec, iv) }
            .doFinal(data, 16, bodyLength)
    }.getOrElse {
        Cipher.getInstance("AES/CBC/NoPadding").apply { init(Cipher.DECRYPT_MODE, spec, iv) }
            .doFinal(data, 16, bodyLength)
    }
}
