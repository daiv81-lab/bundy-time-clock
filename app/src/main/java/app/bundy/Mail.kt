package app.bundy

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Encrypts the mail password with a key that never leaves the phone's keystore. */
object Secret {
    private const val ALIAS = "bundy_mail"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        val existing = ks.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return g.generateKey()
    }

    fun enc(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)
    }

    fun dec(stored: String): String {
        if (stored.isEmpty()) return ""
        return try {
            val b = Base64.decode(stored, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
            String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }
}

/** Minimal SMTP client: implicit TLS (465) or STARTTLS (587), AUTH LOGIN, one attachment. */
object Smtp {

    private class Conn(var sock: Socket) {
        var input: InputStream = sock.getInputStream()
        var out: OutputStream = sock.getOutputStream()

        fun rebind(s: Socket) {
            sock = s
            input = s.getInputStream()
            out = s.getOutputStream()
        }

        private fun readLine(): String {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0) throw IOException("Server closed the connection")
                if (b == '\n'.code) break
                if (b != '\r'.code) sb.append(b.toChar())
            }
            return sb.toString()
        }

        fun expect(vararg ok: String): String {
            var line: String
            do {
                line = readLine()
            } while (line.length > 3 && line[3] == '-')
            if (ok.none { line.startsWith(it) }) throw IOException(line)
            return line
        }

        fun cmd(line: String, vararg ok: String): String {
            out.write((line + "\r\n").toByteArray(Charsets.UTF_8))
            out.flush()
            return expect(*ok)
        }
    }

    private fun tls(base: Socket?, host: String, port: Int): SSLSocket {
        val f = SSLSocketFactory.getDefault() as SSLSocketFactory
        val s = (if (base == null) f.createSocket(host, port) else f.createSocket(base, host, port, true)) as SSLSocket
        s.soTimeout = 30000
        s.startHandshake()
        if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.session)) {
            throw IOException("Certificate does not match $host")
        }
        return s
    }

    private fun b64(s: String): String = Base64.encodeToString(s.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private fun wrapped(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.CRLF).trimEnd('\r', '\n') + "\r\n"

    fun send(
        host: String, port: Int, user: String, pass: String, to: String,
        subject: String, body: String, attName: String, att: ByteArray
    ) {
        val implicit = port == 465
        val c: Conn
        if (implicit) {
            c = Conn(tls(null, host, port))
        } else {
            val s = Socket()
            s.connect(InetSocketAddress(host, port), 20000)
            s.soTimeout = 30000
            c = Conn(s)
        }
        try {
            c.expect("220")
            c.cmd("EHLO bundy.app", "250")
            if (!implicit) {
                c.cmd("STARTTLS", "220")
                c.rebind(tls(c.sock, host, port))
                c.cmd("EHLO bundy.app", "250")
            }
            c.cmd("AUTH LOGIN", "334")
            c.cmd(b64(user), "334")
            c.cmd(b64(pass), "235")
            c.cmd("MAIL FROM:<$user>", "250")
            c.cmd("RCPT TO:<$to>", "250", "251")
            c.cmd("DATA", "354")

            val boundary = "bundy" + System.currentTimeMillis()
            val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).format(Date())
            val mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            val msg = StringBuilder()
            msg.append("From: <$user>\r\n")
            msg.append("To: <$to>\r\n")
            msg.append("Subject: =?UTF-8?B?").append(b64(subject)).append("?=\r\n")
            msg.append("Date: $date\r\n")
            msg.append("MIME-Version: 1.0\r\n")
            msg.append("Content-Type: multipart/mixed; boundary=\"$boundary\"\r\n\r\n")
            msg.append("--$boundary\r\n")
            msg.append("Content-Type: text/plain; charset=UTF-8\r\n")
            msg.append("Content-Transfer-Encoding: base64\r\n\r\n")
            msg.append(wrapped(body.toByteArray(Charsets.UTF_8)))
            msg.append("--$boundary\r\n")
            msg.append("Content-Type: $mime; name=\"$attName\"\r\n")
            msg.append("Content-Transfer-Encoding: base64\r\n")
            msg.append("Content-Disposition: attachment; filename=\"$attName\"\r\n\r\n")
            msg.append(wrapped(att))
            msg.append("--$boundary--\r\n")
            msg.append(".\r\n")
            c.out.write(msg.toString().toByteArray(Charsets.US_ASCII))
            c.out.flush()
            c.expect("250")
            try {
                c.cmd("QUIT", "221")
            } catch (e: Exception) {
            }
        } finally {
            try {
                c.sock.close()
            } catch (e: Exception) {
            }
        }
    }
}
