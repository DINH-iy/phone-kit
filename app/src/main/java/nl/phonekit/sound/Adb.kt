package nl.phonekit

import android.content.Context
import android.net.ssl.SSLSockets
import android.util.Base64
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Talks to the wireless debugging of this same phone, as a PC would do. It only connects to the phone itself, never over
 * the network. The user makes the connection once, with the code that Android shows: [pair]. After that [run] works.
 *
 * All of it is slow: call it away from the main thread.
 */
object Adb {
    /** Android doesn't know Phone Kit, or not any more. */
    class Unknown : Exception("Not connected with wireless debugging")

    private const val NAME = "FuckGoogleRestrictions"
    private const val WAIT = 10_000

    private fun file(c: Context) = File(c.noBackupFilesDir, "adb.key")

    private fun mark(c: Context) = File(c.noBackupFilesDir, "adb.paired")

    fun paired(c: Context) = mark(c).exists()

    /** When it connected with [pair] for the last time. Android forgets a key that wasn't used for a week. */
    fun since(c: Context) = mark(c).lastModified()

    /** For when Android doesn't know this key any more. */
    fun forget(c: Context) {
        mark(c).delete()
    }

    /** Connects for the first time. [code] is what Android shows, [port] where it waits for it. */
    fun pair(c: Context, port: Int, code: String) {
        val id = Id.of(file(c))
        secure(id, socket(port)).use { s ->
            val shared = SSLSockets.exportKeyingMaterial(s, "adb-label\u0000", null, 64) ?: throw IOException("No key from TLS")
            val spake = Spake(code.toByteArray() + shared)
            val out = DataOutputStream(s.outputStream)
            val input = DataInputStream(s.inputStream)
            send(out, 0, spake.message)
            val secret = SecretKeySpec(derive(spake.key(receive(input, 0))), "AES")
            // Who we are: the key that Android has to remember.
            val me = ByteArray(8192)
            id.line().toByteArray().copyInto(me, 1)
            send(out, 1, crypt(Cipher.ENCRYPT_MODE, secret, me))
            // Only with the right code this can be read.
            crypt(Cipher.DECRYPT_MODE, secret, receive(input, 1))
        }
        mark(c).run { if (!createNewFile()) setLastModified(System.currentTimeMillis()) }
    }

    /** Runs a command with adb's rights and gives back what it says. */
    fun run(c: Context, port: Int, command: String): String {
        val plain = socket(port)
        plain.use {
            Message(CNXN, 0x01000001, 256 * 1024, "host::$NAME\u0000".toByteArray()).to(plain.outputStream)
            if (Message.from(plain.inputStream).what != STLS) throw IOException("Not wireless debugging")
            Message(STLS, 0x01000000, 0).to(plain.outputStream)
            secure(Id.of(file(c)), plain).use { s ->
                // A key that Android doesn't know is only refused after this. Being slow is something else.
                val hello = try {
                    Message.from(s.inputStream)
                } catch (e: SocketTimeoutException) {
                    throw e
                } catch (e: IOException) {
                    throw Unknown().initCause(e)
                }
                if (hello.what != CNXN) throw IOException("Not connected")
                Message(OPEN, 1, 0, "shell:$command\u0000".toByteArray()).to(s.outputStream)
                val said = StringBuilder()
                while (true) {
                    val m = Message.from(s.inputStream)
                    when (m.what) {
                        WRTE -> {
                            said.append(String(m.data))
                            Message(OKAY, 1, m.one).to(s.outputStream)
                        }
                        CLSE -> return said.toString()
                    }
                }
            }
        }
    }

    private fun socket(port: Int) = Socket().apply {
        soTimeout = WAIT
        connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 3_000)
        tcpNoDelay = true
    }

    /**
     * Android looks if it knows our key. The other way around there is nothing to check: this only connects to the phone
     * itself, and when connecting for the first time the code proves that it is Android.
     */
    private fun secure(id: Id, plain: Socket): SSLSocket {
        val keys = object : X509ExtendedKeyManager() {
            override fun chooseClientAlias(types: Array<String>?, issuers: Array<Principal>?, s: Socket?) = NAME
            override fun getCertificateChain(alias: String?) = arrayOf(id.certificate)
            override fun getPrivateKey(alias: String?): PrivateKey = id.key
            override fun getClientAliases(type: String?, issuers: Array<Principal>?) = arrayOf(NAME)
            override fun getServerAliases(type: String?, issuers: Array<Principal>?): Array<String>? = null
            override fun chooseServerAlias(type: String?, issuers: Array<Principal>?, s: Socket?): String? = null
        }
        @Suppress("CustomX509TrustManager", "TrustAllX509TrustManager")
        val anyone = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = Unit
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        val tls = SSLContext.getInstance("TLSv1.3").apply { init(arrayOf(keys), arrayOf(anyone), null) }
        return (tls.socketFactory.createSocket(plain, "localhost", plain.port, true) as SSLSocket).apply { startHandshake() }
    }

    // ---- Messages of adb ----

    private const val CNXN = 0x4e584e43
    private const val STLS = 0x534c5453
    private const val OPEN = 0x4e45504f
    private const val OKAY = 0x59414b4f
    private const val CLSE = 0x45534c43
    private const val WRTE = 0x45545257

    private class Message(val what: Int, val one: Int, val two: Int, val data: ByteArray = ByteArray(0)) {
        fun to(out: OutputStream) {
            val b = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
            b.putInt(what).putInt(one).putInt(two).putInt(data.size).putInt(data.sumOf { it.toInt() and 0xff }).putInt(what.inv()).put(data)
            out.write(b.array())
            out.flush()
        }

        companion object {
            fun from(input: InputStream): Message {
                val head = ByteArray(24).also { DataInputStream(input).readFully(it) }
                val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                val (what, one, two, size) = List(4) { b.getInt() }
                check(size in 0..(1 shl 20)) { "Not adb" }
                return Message(what, one, two, ByteArray(size).also { DataInputStream(input).readFully(it) })
            }
        }
    }

    // ---- Connecting for the first time ----

    private fun send(out: DataOutputStream, kind: Int, data: ByteArray) {
        out.writeByte(1)
        out.writeByte(kind)
        out.writeInt(data.size)
        out.write(data)
        out.flush()
    }

    private fun receive(input: DataInputStream, kind: Int): ByteArray {
        val version = input.readByte().toInt()
        val got = input.readByte().toInt()
        val size = input.readInt()
        check(version == 1 && got == kind && size in 1..16_384) { "Not what Android says when it connects" }
        return ByteArray(size).also(input::readFully)
    }

    /** HKDF with SHA-256, for 16 bytes. */
    private fun derive(secret: ByteArray): ByteArray {
        fun mac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }
        return mac(mac(ByteArray(32), secret), "adb pairing_auth aes-128-gcm key".toByteArray() + 1).copyOf(16)
    }

    /** Each side sends one message, so the number in it is always 0. */
    private fun crypt(way: Int, key: SecretKeySpec, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run { init(way, key, GCMParameterSpec(128, ByteArray(12))); doFinal(data) }

    /** The key of Phone Kit. It is made once and never leaves the app. */
    private class Id(val key: RSAPrivateCrtKey) {
        private val open = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(key.modulus, key.publicExponent)) as RSAPublicKey

        /** The secure connection wants the key in a certificate, signed by itself. */
        val certificate: X509Certificate by lazy {
            fun part(tag: Int, vararg inside: ByteArray): ByteArray {
                val all = inside.fold(ByteArray(0)) { a, b -> a + b }
                val size = if (all.size < 128) byteArrayOf(all.size.toByte())
                else BigInteger.valueOf(all.size.toLong()).toByteArray().dropWhile { it == 0.toByte() }.toByteArray().let { byteArrayOf((0x80 or it.size).toByte()) + it }
                return byteArrayOf(tag.toByte()) + size + all
            }
            val how = part(0x30, part(6, byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 1, 1, 0x0b)), part(5))
            val name = part(0x30, part(0x31, part(0x30, part(6, byteArrayOf(0x55, 4, 3)), part(0x0c, NAME.toByteArray()))))
            val time = part(0x30, part(0x17, "200101000000Z".toByteArray()), part(0x18, "20991231235959Z".toByteArray()))
            val body = part(0x30, part(0xa0, part(2, byteArrayOf(2))), part(2, byteArrayOf(1)), how, name, time, name, open.encoded)
            val signed = Signature.getInstance("SHA256withRSA").run { initSign(key); update(body); sign() }
            CertificateFactory.getInstance("X.509").generateCertificate(part(0x30, body, how, part(3, byteArrayOf(0), signed)).inputStream()) as X509Certificate
        }

        /** The public key as adb writes it, with the name that Android shows in the list of paired devices. */
        fun line(): String {
            val word = BigInteger.ONE.shiftLeft(32)
            fun ByteBuffer.number(n: BigInteger) = apply { put(n.toByteArray().dropWhile { it == 0.toByte() }.reversed().toByteArray().copyOf(256)) }
            val b = ByteBuffer.allocate(4 + 4 + 256 + 256 + 4).order(ByteOrder.LITTLE_ENDIAN)
            b.putInt(64).putInt(word.subtract(open.modulus.modInverse(word)).toInt())
            b.number(open.modulus).number(BigInteger.ONE.shiftLeft(4096).mod(open.modulus)).putInt(open.publicExponent.toInt())
            return Base64.encodeToString(b.array(), Base64.NO_WRAP) + " $NAME\u0000"
        }

        companion object {
            fun of(file: File): Id {
                if (!file.exists()) {
                    val new = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private.encoded
                    val half = File(file.path + ".new")
                    half.writeBytes(new)
                    half.renameTo(file)
                }
                return Id(KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(file.readBytes())) as RSAPrivateCrtKey)
            }
        }
    }
}

/**
 * SPAKE2: both sides know the same short code and end up with the same long key, without anyone who listens learning the
 * code. Exactly as Android's own adb does it (BoringSSL's spake25519), on the side of the one that connects.
 */
private class Spake(password: ByteArray) {
    private val hash = sha(password)

    /** A multiple of 8, so points that don't belong to the big group fall away. */
    private val mine = little(ByteArray(64).also(SecureRandom()::nextBytes)).mod(L).shiftLeft(3)
    private val code = little(hash).mod(L).let { first ->
        (0..2).fold(first) { n, bit -> if (n.testBit(bit)) n + L.shiftLeft(bit) else n }
    }
    val message = (BASE * mine + M * code).bytes()

    fun key(theirs: ByteArray): ByteArray {
        val point = checkNotNull(Point.of(theirs)) { "Not a point" } + (N * code).minus()
        return listOf("adb pair client\u0000".toByteArray(), "adb pair server\u0000".toByteArray(), message, theirs, (point * mine).bytes(), hash)
            .fold(ByteArray(0)) { all, part -> all + ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(part.size.toLong()).array() + part }
            .let(::sha)
    }

    /** A point on the curve edwards25519: x = [x] / [z], y = [y] / [z], and [t] = x * y / z. */
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger) {
        operator fun plus(o: Point): Point {
            val a = (y - x) * (o.y - o.x) % P
            val b = (y + x) * (o.y + o.x) % P
            val c = t * o.t % P * D2 % P
            val d = z * o.z * TWO % P
            val e = b - a
            val f = d - c
            val g = d + c
            val h = b + a
            return Point((e * f).mod(P), (g * h).mod(P), (f * g).mod(P), (e * h).mod(P))
        }

        operator fun times(n: BigInteger): Point {
            var sum = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
            for (i in n.bitLength() - 1 downTo 0) {
                sum += sum
                if (n.testBit(i)) sum += this
            }
            return sum
        }

        fun minus() = Point((P - x).mod(P), y, z, (P - t).mod(P))

        fun bytes(): ByteArray {
            val one = z.modInverse(P)
            val out = (y * one).mod(P).toByteArray().dropWhile { it == 0.toByte() }.reversed().toByteArray().copyOf(32)
            if ((x * one).mod(P).testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
            return out
        }

        companion object {
            /** Null when it isn't on the curve. */
            fun of(b: ByteArray): Point? {
                if (b.size != 32) return null
                val odd = b[31] < 0
                val y = little(b).clearBit(255)
                val u = (y * y - BigInteger.ONE).mod(P)
                val v = (D * y * y + BigInteger.ONE).mod(P)
                val square = (u * v.modInverse(P)).mod(P)
                var x = square.modPow((P + THREE).shiftRight(3), P)
                if ((x * x - square).mod(P).signum() != 0) x = (x * TWO.modPow((P - BigInteger.ONE).shiftRight(2), P)).mod(P)
                if ((x * x - square).mod(P).signum() != 0) return null
                if (x.testBit(0) != odd) x = P - x
                return Point(x, y, BigInteger.ONE, (x * y).mod(P))
            }
        }
    }

    private companion object {
        val TWO: BigInteger = BigInteger.TWO
        val THREE: BigInteger = BigInteger.valueOf(3)
        val P: BigInteger = TWO.pow(255) - BigInteger.valueOf(19)
        /** How many points there are in the big group. */
        val L: BigInteger = TWO.pow(252) + BigInteger("27742317777372353535851937790883648493")
        val D: BigInteger = (BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
        val D2: BigInteger = (D * TWO).mod(P)

        val BASE = point("5866666666666666666666666666666666666666666666666666666666666666")
        val M = point("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e")
        val N = point("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778")

        fun point(hex: String) = Point.of(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())!!
        fun little(b: ByteArray) = BigInteger(1, b.reversedArray())
        fun sha(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-512").digest(b)
    }
}
