package com.koda.dev.core.terminal

import com.koda.dev.core.model.GitSshKeyInfo
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64

data class GeneratedSshKeyPair(
    val info: GitSshKeyInfo,
    val privateKeyPem: String
)

/**
 * Pure-JVM generator for OpenSSH-compatible SSH keypairs (`Ed25519` primary with `RSA-4096`
 * fallback for older Android runtimes lacking Ed25519 JCA providers).
 */
object SshKeyGenerator {

    fun generateKeyPair(comment: String = "koda-dev@android"): GeneratedSshKeyPair {
        val cleanComment = comment.replace('\n', ' ').replace('\r', ' ').trim().ifBlank { "koda-dev@android" }
        return tryGenerateEd25519(cleanComment) ?: generateRsa4096(cleanComment)
    }

    internal fun tryGenerateEd25519(comment: String): GeneratedSshKeyPair? {
        return try {
            val kpg = KeyPairGenerator.getInstance("Ed25519")
            val kp = kpg.generateKeyPair()
            val pubDer = kp.public.encoded ?: return null
            val privDer = kp.private.encoded ?: return null
            if (pubDer.size < 32 || privDer.size < 32) return null

            val pub32 = pubDer.copyOfRange(pubDer.size - 32, pubDer.size)
            val seed32 = extractEd25519Seed(privDer) ?: return null

            val pubBlob = buildByteStream {
                writeSshString("ssh-ed25519")
                writeSshBytes(pub32)
            }
            val pubBase64 = Base64.getEncoder().encodeToString(pubBlob)
            val publicKeyLine = "ssh-ed25519 $pubBase64 $comment".trim()
            val fingerprint = computeSha256Fingerprint(pubBlob)
            val pem = buildOpenSshPrivateKeyPem(pubBlob = pubBlob, comment = comment) {
                writeSshString("ssh-ed25519")
                writeSshBytes(pub32)
                writeSshBytes(seed32 + pub32)
            }
            GeneratedSshKeyPair(
                info = GitSshKeyInfo(
                    algorithm = "Ed25519",
                    publicKey = publicKeyLine,
                    comment = comment,
                    fingerprint = fingerprint,
                    createdAtMs = System.currentTimeMillis()
                ),
                privateKeyPem = pem
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractEd25519Seed(pkcs8Der: ByteArray): ByteArray? {
        // RFC 8410 Ed25519 PrivateKeyInfo encodes a nested OCTET STRING (0x04 0x20 <32-byte seed>)
        if (pkcs8Der.size >= 48 && pkcs8Der[14] == 0x04.toByte() && pkcs8Der[15] == 0x20.toByte()) {
            return pkcs8Der.copyOfRange(16, 48)
        }
        return pkcs8Der.copyOfRange(pkcs8Der.size - 32, pkcs8Der.size)
    }

    internal fun generateRsa4096(comment: String): GeneratedSshKeyPair {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(4096, SecureRandom())
        val kp = kpg.generateKeyPair()
        val rsaPub = kp.public as RSAPublicKey

        val pubBlob = buildByteStream {
            writeSshString("ssh-rsa")
            writeMpint(rsaPub.publicExponent)
            writeMpint(rsaPub.modulus)
        }
        val pubBase64 = Base64.getEncoder().encodeToString(pubBlob)
        val publicKeyLine = "ssh-rsa $pubBase64 $comment".trim()
        val fingerprint = computeSha256Fingerprint(pubBlob)

        val pem = when (val priv = kp.private) {
            is RSAPrivateCrtKey -> buildOpenSshPrivateKeyPem(pubBlob = pubBlob, comment = comment) {
                writeSshString("ssh-rsa")
                writeMpint(priv.modulus)
                writeMpint(priv.publicExponent)
                writeMpint(priv.privateExponent)
                writeMpint(priv.crtCoefficient)
                writeMpint(priv.primeP)
                writeMpint(priv.primeQ)
            }
            else -> wrapPem(
                header = "-----BEGIN PRIVATE KEY-----",
                footer = "-----END PRIVATE KEY-----",
                bytes = kp.private.encoded,
                lineWidth = 64
            )
        }
        return GeneratedSshKeyPair(
            info = GitSshKeyInfo(
                algorithm = "RSA-4096",
                publicKey = publicKeyLine,
                comment = comment,
                fingerprint = fingerprint,
                createdAtMs = System.currentTimeMillis()
            ),
            privateKeyPem = pem
        )
    }

    private inline fun buildOpenSshPrivateKeyPem(
        pubBlob: ByteArray,
        comment: String,
        writePrivateFields: ByteArrayOutputStream.() -> Unit
    ): String {
        val checkInt = SecureRandom().nextInt()
        val privSectionRaw = buildByteStream {
            writeIntBe(checkInt)
            writeIntBe(checkInt)
            writePrivateFields()
            writeSshString(comment)
        }
        val padLen = (8 - (privSectionRaw.size % 8)) % 8
        val paddedPriv = ByteArrayOutputStream(privSectionRaw.size + padLen).apply {
            write(privSectionRaw)
            for (i in 1..padLen) {
                write(i)
            }
        }.toByteArray()

        val fullKeyBytes = buildByteStream {
            write("openssh-key-v1\u0000".toByteArray(Charsets.US_ASCII))
            writeSshString("none")
            writeSshString("none")
            writeSshBytes(ByteArray(0))
            writeIntBe(1)
            writeSshBytes(pubBlob)
            writeSshBytes(paddedPriv)
        }
        return wrapPem(
            header = "-----BEGIN OPENSSH PRIVATE KEY-----",
            footer = "-----END OPENSSH PRIVATE KEY-----",
            bytes = fullKeyBytes,
            lineWidth = 70
        )
    }

    private fun computeSha256Fingerprint(pubBlob: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(pubBlob)
        val b64 = Base64.getEncoder().withoutPadding().encodeToString(digest)
        return "SHA256:$b64"
    }

    private fun wrapPem(header: String, footer: String, bytes: ByteArray, lineWidth: Int): String {
        val b64 = Base64.getEncoder().encodeToString(bytes)
        val sb = StringBuilder()
        sb.append(header).append('\n')
        var idx = 0
        while (idx < b64.length) {
            val end = minOf(idx + lineWidth, b64.length)
            sb.append(b64, idx, end).append('\n')
            idx = end
        }
        sb.append(footer).append('\n')
        return sb.toString()
    }

    private inline fun buildByteStream(block: ByteArrayOutputStream.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        out.block()
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeIntBe(value: Int) {
        write((value ushr 24) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 8) and 0xFF)
        write(value and 0xFF)
    }

    private fun ByteArrayOutputStream.writeSshString(text: String) {
        writeSshBytes(text.toByteArray(Charsets.UTF_8))
    }

    private fun ByteArrayOutputStream.writeSshBytes(bytes: ByteArray) {
        writeIntBe(bytes.size)
        write(bytes)
    }

    private fun ByteArrayOutputStream.writeMpint(value: BigInteger) {
        if (value == BigInteger.ZERO) {
            writeIntBe(0)
            return
        }
        val raw = value.toByteArray()
        writeIntBe(raw.size)
        write(raw)
    }
}
