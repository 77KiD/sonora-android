package org.sonora.personal

import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max

/**
 * A connection to the computer on which the code is never sent, and which nobody else on the network can read or
 * change.
 *
 * Both sides know the code. They prove it to one another with SRP-6a (RFC 5054, its 2048-bit group, SHA-256): the
 * phone sends `A`, the computer answers `B`, and each works out the same secret only when its code is the other's.
 * Someone who listens learns nothing of the code, and someone who takes the computer's place gets to try one code
 * a connection. From the secret come two AES-256-GCM keys, one a direction; every line after the greeting is sealed
 * with its direction's key and a counter and sent as base64. The computer's side is `link/sealed.rs` there.
 */
class LinkChannel private constructor(
    private val socket: Socket,
    private val lines: BufferedReader,
    private val out: OutputStream,
    secret: ByteArray,
) : Closeable {
    private val seals: SecretKeySpec = key(secret, "sonora-link 2 phone")
    private val opens: SecretKeySpec = key(secret, "sonora-link 2 computer")
    private var sealed = 0L
    private var opened = 0L

    /** Sends one line, sealed. */
    @Throws(IOException::class)
    fun send(line: String) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, seals, turn(sealed))
            val bytes = cipher.doFinal(line.toByteArray(StandardCharsets.UTF_8))
            sealed++
            out.write((Base64.getEncoder().encodeToString(bytes) + "\n").toByteArray(StandardCharsets.UTF_8))
            out.flush()
        } catch (e: GeneralSecurityException) {
            throw IOException(e)
        }
    }

    /**
     * The next line the computer sealed, or null when it hung up. Throws [DesktopLink.Refused] with
     * `refused` when the two do not hold the same code: the computer says so in the clear, since it could not
     * read what it was sent, and whoever answers in its place without the code can seal nothing that opens.
     */
    @Throws(IOException::class)
    fun receive(): String? {
        // Trimmed as Java's String.trim does: everything up to the space, and nothing else.
        val line = (lines.readLine() ?: return null).trim { it <= ' ' }
        if (line == "refused" || line == "locked" || line == "version") throw DesktopLink.Refused(line)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, opens, turn(opened))
            val bytes = cipher.doFinal(Base64.getDecoder().decode(line))
            opened++
            return String(bytes, StandardCharsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            throw DesktopLink.Refused("refused")
        } catch (e: IllegalArgumentException) {
            throw DesktopLink.Refused("refused")
        }
    }

    @Throws(IOException::class)
    override fun close() {
        socket.close()
    }

    companion object {
        /**
         * What the phone says first, followed by its `A`. A Sonora that still wants the code itself reads this as a
         * wrong code and answers `refused`.
         */
        private const val HELLO = "sonora-link 2 "

        /** The 2048-bit group of RFC 5054, appendix A. Its generator is 2. */
        private val GROUP = BigInteger(
            "AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050" +
                "A37329CBB4A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50" +
                "E8083969EDB767B0CF6095179A163AB3661A05FBD5FAAAE82918A9962F0B93B8" +
                "55F97993EC975EEAA80D740ADBF4FF747359D041D5C33EA71D281E446B14773B" +
                "CA97B43A23FB801676BD207A436C6481F1D2B9078717461A5B9D32E688F87748" +
                "544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB3786160279004E57AE6" +
                "AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DBFBB6" +
                "94B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73",
            16,
        )
        private val TWO = BigInteger.valueOf(2)

        /** How many bytes a number of the group is written in. */
        private const val WIDTH = 256
        private val RANDOM = SecureRandom()

        /**
         * Greets the computer on a socket not yet connected. Throws [DesktopLink.Refused] with `locked` when it
         * takes no codes for now, `version` when it is a Sonora from before this greeting, and `unreachable` when it
         * does not answer as a Sonora would. A wrong code shows at the first line read.
         */
        @JvmStatic
        @Throws(IOException::class)
        fun open(socket: Socket, host: String?, code: String?, patience: Int): LinkChannel =
            open(socket, host, DesktopLink.PORT, code, patience)

        /** As above, on a port of the caller's choosing: the tests stand a computer of their own on one that is free. */
        @JvmStatic
        @Throws(IOException::class)
        fun open(socket: Socket, host: String?, port: Int, code: String?, patience: Int): LinkChannel {
            try {
                socket.connect(InetSocketAddress(host, port), 3000)
                socket.soTimeout = patience
                socket.tcpNoDelay = true
                val random = ByteArray(32)
                RANDOM.nextBytes(random)
                val own = BigInteger(1, random)
                val ours = TWO.modPow(own, GROUP)
                val out = socket.getOutputStream()
                out.write(
                    (HELLO + Base64.getEncoder().encodeToString(padded(ours)) + "\n").toByteArray(StandardCharsets.UTF_8),
                )
                out.flush()
                val lines = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                val answer = (lines.readLine() ?: throw DesktopLink.Refused("unreachable")).trim { it <= ' ' }
                if (answer == "locked") throw DesktopLink.Refused("locked")
                // A Sonora that still wants the code itself took the greeting for a wrong one.
                if (answer == "refused" || answer == "version") throw DesktopLink.Refused("version")
                val sent = try {
                    Base64.getDecoder().decode(answer)
                } catch (e: IllegalArgumentException) {
                    throw DesktopLink.Refused("unreachable")
                }
                if (sent.size != WIDTH) throw DesktopLink.Refused("unreachable")
                val theirs = BigInteger(1, sent)
                val scrambler = BigInteger(1, hashed(padded(ours), padded(theirs)))
                // Either would let whoever answered know the secret whatever the code is.
                if (theirs.mod(GROUP).signum() == 0 || scrambler.signum() == 0) throw DesktopLink.Refused("unreachable")
                val multiplier = BigInteger(1, hashed(padded(GROUP), padded(TWO)))
                val secret = BigInteger(
                    1,
                    hashed(
                        "sonora-link".toByteArray(StandardCharsets.UTF_8),
                        hashed("sonora:$code".toByteArray(StandardCharsets.UTF_8)),
                    ),
                )
                val shared = theirs.subtract(multiplier.multiply(TWO.modPow(secret, GROUP))).mod(GROUP)
                    .modPow(own.add(scrambler.multiply(secret)), GROUP)
                return LinkChannel(socket, lines, out, hashed(padded(shared)))
            } catch (e: GeneralSecurityException) {
                throw IOException(e)
            }
        }

        /** A number of the group as its `WIDTH` bytes, most significant first. */
        private fun padded(number: BigInteger): ByteArray {
            val bytes = number.toByteArray()
            val padded = ByteArray(WIDTH)
            val from = max(0, bytes.size - WIDTH)
            val length = bytes.size - from
            System.arraycopy(bytes, from, padded, WIDTH - length, length)
            return padded
        }

        @Throws(GeneralSecurityException::class)
        private fun hashed(vararg parts: ByteArray): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            for (part in parts) digest.update(part)
            return digest.digest()
        }

        /** One direction's key, from the secret both sides reached. */
        @Throws(GeneralSecurityException::class)
        private fun key(secret: ByteArray, named: String): SecretKeySpec {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret, "HmacSHA256"))
            return SecretKeySpec(mac.doFinal(named.toByteArray(StandardCharsets.UTF_8)), "AES")
        }

        private fun turn(count: Long): GCMParameterSpec {
            val nonce = ByteArray(12)
            for (i in 0 until 8) nonce[11 - i] = (count ushr (8 * i)).toByte()
            return GCMParameterSpec(128, nonce)
        }
    }
}
