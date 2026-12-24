package org.sonora.personal

import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStreamReader
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The phone's side of the link, [LinkChannel], against a computer written here from the protocol's description
 * and not from the phone's code: it holds only the code's verifier, as the desktop does, and keeps every byte that
 * passed between the two.
 */
class LinkChannelTest {
    /** What a computer does with a phone once the two have greeted: `said` is null when the greeting was not answered as a Sonora answers. */
    private fun interface Talk {
        fun with(computer: Computer, said: Sealed?)
    }

    /** One direction's lines, sealed or opened. */
    private class Sealed(secret: ByteArray) {
        private val seals = key(secret, "sonora-link 2 computer")
        private val opens = key(secret, "sonora-link 2 phone")
        private var sealed = 0L
        private var opened = 0L

        fun seal(line: String): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, seals, turn(sealed++))
            return Base64.getEncoder().encodeToString(cipher.doFinal(utf(line)))
        }

        /** The line the phone sealed, or null when it does not open. */
        fun open(line: String?): String? =
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, opens, turn(opened))
                val read = String(cipher.doFinal(Base64.getDecoder().decode(line!!.trim { it <= ' ' })), Charsets.UTF_8)
                opened++
                read
            } catch (e: Exception) {
                null
            }

        private companion object {
            fun key(secret: ByteArray, named: String): SecretKeySpec {
                val mac = Mac.getInstance("HmacSHA256")
                mac.init(SecretKeySpec(secret, "HmacSHA256"))
                return SecretKeySpec(mac.doFinal(utf(named)), "AES")
            }

            fun turn(count: Long): GCMParameterSpec {
                val nonce = ByteArray(12)
                for (i in 0 until 8) nonce[11 - i] = (count ushr (8 * i)).toByte()
                return GCMParameterSpec(128, nonce)
            }
        }
    }

    /**
     * A computer for one phone. It answers the greeting from the verifier, then does what the test asks of it.
     * With `instead`, the greeting is answered with that line and nothing else.
     */
    private class Computer(verifier: ByteArray, instead: String?, talk: Talk) : Closeable {
        constructor(code: String, talk: Talk) : this(verifier(code), null, talk)

        private val listener = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        private val worker = Executors.newSingleThreadExecutor()

        /** Every byte the phone sent and every byte it was sent. */
        private val wire = ByteArrayOutputStream()
        private lateinit var lines: BufferedReader
        private lateinit var out: OutputStream

        val done: Future<*> = worker.submit(Callable<Any?> {
            listener.accept().use { phone ->
                phone.soTimeout = 10000
                lines = BufferedReader(InputStreamReader(phone.getInputStream(), Charsets.UTF_8))
                out = phone.getOutputStream()
                val hello = read()!!
                if (instead != null) {
                    write(instead)
                    talk.with(this, null)
                    return@Callable null
                }
                assertTrue("the greeting names the protocol", hello.startsWith("sonora-link 2 "))
                val sent = Base64.getDecoder().decode(hello.substring("sonora-link 2 ".length))
                assertEquals(WIDTH, sent.size)
                val theirs = BigInteger(1, sent)
                val kept = BigInteger(1, verifier)
                val random = ByteArray(32)
                SecureRandom().nextBytes(random)
                val own = BigInteger(1, random)
                val multiplier = BigInteger(1, hashed(padded(GROUP), padded(TWO)))
                val ours = multiplier.multiply(kept).add(TWO.modPow(own, GROUP)).mod(GROUP)
                val scrambler = BigInteger(1, hashed(padded(theirs), padded(ours)))
                val secret = theirs.multiply(kept.modPow(scrambler, GROUP)).mod(GROUP).modPow(own, GROUP)
                write(Base64.getEncoder().encodeToString(padded(ours)))
                talk.with(this, Sealed(hashed(padded(secret))))
                null
            }
        })

        fun port(): Int = listener.localPort

        fun read(): String? {
            val line = lines.readLine()
            if (line != null) synchronized(wire) { wire.write(utf(line + "\n")) }
            return line
        }

        fun write(line: String) {
            val bytes = utf(line + "\n")
            synchronized(wire) { wire.write(bytes) }
            out.write(bytes)
            out.flush()
        }

        fun wire(): String = synchronized(wire) { String(wire.toByteArray(), Charsets.UTF_8) }

        /** Waits for the computer's part to end, and fails with what failed in it. */
        fun finish() {
            done.get(20, TimeUnit.SECONDS)
        }

        override fun close() {
            worker.shutdownNow()
            listener.close()
        }
    }

    private var computer: Computer? = null

    @After fun shut() {
        computer?.close()
    }

    private fun serve(code: String, talk: Talk): Computer = Computer(code, talk).also { computer = it }

    private fun phone(code: String): LinkChannel =
        LinkChannel.open(Socket(), "127.0.0.1", computer!!.port(), code, 10000)

    /** Why the phone was refused when it did `what`. */
    private fun refused(what: () -> Unit): String? {
        try {
            what()
        } catch (no: DesktopLink.Refused) {
            return no.why
        }
        fail("the phone was not refused")
        return null
    }

    @Test fun theVerifierIsTheOneTheDesktopKeeps() {
        // The same number sealed.rs holds its own verifier to, and one worked out apart from both.
        assertEquals("7ca96ad4933f4e65e144d07dcc8272818755ada0fccc486545a5323e8ae1b39b", hex(hashed(verifier(CODE))))
    }

    @Test fun theSameCodeLetsThemReadOneAnother() {
        val asked = "{\"v\":2,\"body\":{\"playback\":\"current-track\"}}"
        val answer = "{\"v\":2,\"body\":{\"value\":{\"title\":\"歌 ♪ été\"}}}"
        val computer = serve(CODE) { it, said ->
            assertEquals(asked, said!!.open(it.read()))
            it.write(said.seal(answer))
        }
        phone(CODE).use { channel ->
            channel.send(asked)
            assertEquals(answer, channel.receive())
            assertNull("the computer hung up", channel.receive())
        }
        computer.finish()
    }

    @Test fun aLongAnswerIsReadWhole() {
        val pad = StringBuilder()
        for (i in 0 until 300000) pad.append('a' + i % 26)
        val answer = "{\"pad\":\"$pad\"}"
        val computer = serve(CODE) { it, said ->
            it.read()
            it.write(said!!.seal(answer))
        }
        phone(CODE).use { channel ->
            channel.send("big")
            assertEquals(answer, channel.receive())
        }
        computer.finish()
    }

    @Test fun linesComeInTheirOrder() {
        val words = arrayOf("ping", "push", "favorites", "playing", "")
        val computer = serve(CODE) { it, said ->
            assertEquals("wait favorites playing", said!!.open(it.read()))
            for (word in words) it.write(said.seal(word))
        }
        phone(CODE).use { channel ->
            channel.send("wait favorites playing")
            for (word in words) assertEquals(word, channel.receive())
        }
        computer.finish()
    }

    @Test fun anotherCodeIsRefused() {
        val computer = serve(CODE) { it, said ->
            // What the phone sealed does not open, and the computer says so in clear, as it can seal nothing the phone reads.
            assertNull(said!!.open(it.read()))
            it.write("refused")
        }
        phone("ABCD2346").use { channel ->
            channel.send("{\"v\":2,\"body\":{\"playback\":\"toggle\"}}")
            assertEquals("refused", refused { channel.receive() })
        }
        computer.finish()
    }

    @Test fun whoeverAnswersWithoutTheCodeIsNotBelieved() {
        // A computer that holds another code's verifier, and seals an answer all the same.
        val computer = serve("ZZZZ9999") { it, said ->
            it.read()
            it.write(said!!.seal("{\"v\":2,\"body\":{\"value\":{}}}"))
        }
        phone(CODE).use { channel ->
            channel.send("anything")
            assertEquals("refused", refused { channel.receive() })
        }
        computer.finish()
    }

    @Test fun aLineThatWasChangedRepeatedOrLeftOutDoesNotOpen() {
        for (how in arrayOf("changed", "repeated", "left out")) {
            val computer = serve(CODE) { it, said ->
                it.read()
                val first = said!!.seal("one")
                val second = said.seal("two")
                when (how) {
                    "changed" -> {
                        val bytes = Base64.getDecoder().decode(first)
                        bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 1).toByte()
                        it.write(Base64.getEncoder().encodeToString(bytes))
                    }
                    "repeated" -> {
                        it.write(first)
                        it.write(first)
                    }
                    else -> it.write(second)
                }
            }
            phone(CODE).use { channel ->
                channel.send("go")
                if (how == "repeated") assertEquals("one", channel.receive())
                assertEquals(how, "refused", refused { channel.receive() })
            }
            computer.finish()
            computer.close()
        }
    }

    @Test fun nothingOfTheCodeOrOfWhatIsSaidIsInClear() {
        val asked = "{\"v\":2,\"body\":{\"playback\":\"current-track\"}}"
        val answer = "{\"v\":2,\"body\":{\"value\":{\"favorites\":[\"spotify:track:4uLU6hMCjMI75M1A2tKUQC\"]}}}"
        val computer = serve(CODE) { it, said ->
            it.read()
            it.write(said!!.seal(answer))
            it.write(said.seal("push"))
        }
        phone(CODE).use { channel ->
            channel.send(asked)
            assertEquals(answer, channel.receive())
            assertEquals("push", channel.receive())
        }
        computer.finish()
        val wire = computer.wire()
        assertTrue("the greeting is there", wire.startsWith("sonora-link 2 "))
        for (secret in arrayOf(CODE, "playback", "current-track", "favorites", "spotify", "4uLU6hMCjMI75M1A2tKUQC", "push", "{", "\"v\"")) {
            assertFalse("$secret is in clear", wire.contains(secret))
        }
        // Nor the code's verifier, which would let whoever listens try codes at leisure.
        assertFalse(wire.contains(Base64.getEncoder().encodeToString(verifier(CODE))))
        // After the greeting every line is base64 and nothing else.
        val lines = wire.split("\n").dropLastWhile { it.isEmpty() }
        assertEquals(5, lines.size)
        for (i in 1 until lines.size) assertTrue(lines[i], lines[i].matches(Regex("[A-Za-z0-9+/]+=*")))
    }

    @Test fun twoConnectionsShareNoKey() {
        val sealed = arrayOfNulls<String>(2)
        for (i in 0 until 2) {
            val computer = serve(CODE) { it, said ->
                sealed[i] = it.read()
                it.write(said!!.seal("ok"))
            }
            phone(CODE).use { channel ->
                channel.send("the same words")
                assertEquals("ok", channel.receive())
            }
            computer.finish()
            computer.close()
        }
        assertFalse(sealed[0] == sealed[1])
    }

    @Test fun aComputerThatDoesNotAnswerAsThisSonoraDoesIsToldApart() {
        val kept = verifier(CODE)
        val zero = Base64.getEncoder().encodeToString(ByteArray(WIDTH))
        val whole = Base64.getEncoder().encodeToString(padded(GROUP))
        val cases = arrayOf(
            arrayOf("locked", "locked"),
            // A Sonora from before the sealed link takes the greeting for a wrong code, or says its version.
            arrayOf("refused", "version"), arrayOf("version", "version"),
            // Either number would let whoever answered know the secret whatever the code is.
            arrayOf(zero, "unreachable"), arrayOf(whole, "unreachable"),
            arrayOf("not a number", "unreachable"), arrayOf(Base64.getEncoder().encodeToString(ByteArray(12)), "unreachable")
        )
        for (one in cases) {
            val computer = Computer(kept, one[0]) { _, _ -> }.also { computer = it }
            assertEquals(one[0], one[1], refused { phone(CODE).close() })
            computer.finish()
            computer.close()
        }
    }

    @Test fun aNumberIsWrittenInItsWidth() {
        // A number whose first byte is zero keeps its place, and one with the sign's extra byte loses only that.
        val small = padded(BigInteger.ONE)
        assertEquals(WIDTH, small.size)
        assertEquals(1, small[WIDTH - 1].toInt())
        val high = ByteArray(WIDTH) { 0xff.toByte() }
        assertArrayEquals(high, padded(BigInteger(1, high)))
    }

    private companion object {
        const val CODE = "ABCD2345"
        val GROUP = BigInteger(
            "AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050" +
                "A37329CBB4A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50" +
                "E8083969EDB767B0CF6095179A163AB3661A05FBD5FAAAE82918A9962F0B93B8" +
                "55F97993EC975EEAA80D740ADBF4FF747359D041D5C33EA71D281E446B14773B" +
                "CA97B43A23FB801676BD207A436C6481F1D2B9078717461A5B9D32E688F87748" +
                "544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB3786160279004E57AE6" +
                "AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DBFBB6" +
                "94B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73",
            16
        )
        val TWO: BigInteger = BigInteger.valueOf(2)
        const val WIDTH = 256

        fun utf(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)

        fun padded(number: BigInteger): ByteArray {
            val bytes = number.toByteArray()
            val padded = ByteArray(WIDTH)
            val from = maxOf(0, bytes.size - WIDTH)
            val length = bytes.size - from
            System.arraycopy(bytes, from, padded, WIDTH - length, length)
            return padded
        }

        fun hashed(vararg parts: ByteArray): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            for (part in parts) digest.update(part)
            return digest.digest()
        }

        /** What the computer keeps of a code. */
        fun verifier(code: String): ByteArray {
            val secret = BigInteger(1, hashed(utf("sonora-link"), hashed(utf("sonora:$code"))))
            return padded(TWO.modPow(secret, GROUP))
        }

        fun hex(bytes: ByteArray): String {
            val text = StringBuilder()
            for (b in bytes) text.append(String.format("%02x", b))
            return text.toString()
        }
    }
}
