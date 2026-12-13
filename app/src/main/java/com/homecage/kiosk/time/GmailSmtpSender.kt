package com.homecage.kiosk.time

import android.util.Base64
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.SocketTimeoutException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Minimal Gmail SMTP client using implicit TLS on port 465.
 * Called only from a background thread.
 */
object GmailSmtpSender {
    fun send(address: String, appPassword: String, subject: String, htmlBody: String) {
        val socket = (SSLSocketFactory.getDefault() as SSLSocketFactory)
            .createSocket("smtp.gmail.com", 465) as SSLSocket
        socket.soTimeout = 20_000
        socket.use { ssl ->
            ssl.startHandshake()
            val reader = BufferedReader(InputStreamReader(ssl.inputStream, Charsets.US_ASCII))
            val writer = BufferedWriter(OutputStreamWriter(ssl.outputStream, Charsets.US_ASCII))

            expect(readResponse(reader), 220)
            command(writer, reader, "EHLO homey.local", 250)
            command(writer, reader, "AUTH LOGIN", 334)
            command(writer, reader, Base64.encodeToString(address.toByteArray(), Base64.NO_WRAP), 334)
            command(
                writer,
                reader,
                Base64.encodeToString(appPassword.toByteArray(), Base64.NO_WRAP),
                235
            )
            command(writer, reader, "MAIL FROM:<$address>", 250)
            command(writer, reader, "RCPT TO:<$address>", 250)
            command(writer, reader, "DATA", 354)

            val encodedSubject = Base64.encodeToString(
                subject.toByteArray(Charsets.UTF_8),
                Base64.NO_WRAP
            )
            val encodedBody = Base64.encodeToString(
                htmlBody.toByteArray(Charsets.UTF_8),
                Base64.NO_WRAP
            ).chunked(76).joinToString("\r\n")

            val message = buildString {
                append("From: Homey <$address>\r\n")
                append("To: <$address>\r\n")
                append("Subject: =?UTF-8?B?$encodedSubject?=\r\n")
                append("MIME-Version: 1.0\r\n")
                append("Content-Type: text/html; charset=UTF-8\r\n")
                append("Content-Transfer-Encoding: base64\r\n")
                append("\r\n")
                append(encodedBody)
                append("\r\n.\r\n")
            }
            writer.write(message)
            writer.flush()
            expect(readResponse(reader), 250)
            command(writer, reader, "QUIT", 221)
        }
    }

    private fun command(
        writer: BufferedWriter,
        reader: BufferedReader,
        value: String,
        expectedCode: Int
    ) {
        writer.write(value)
        writer.write("\r\n")
        writer.flush()
        expect(readResponse(reader), expectedCode)
    }

    private fun readResponse(reader: BufferedReader): String {
        val response = StringBuilder()
        while (true) {
            val line = reader.readLine() ?: throw SocketTimeoutException("Connexion Gmail interrompue.")
            response.append(line).append('\n')
            if (line.length < 4 || line[3] != '-') break
        }
        return response.toString()
    }

    private fun expect(response: String, expectedCode: Int) {
        val actual = response.take(3).toIntOrNull()
        if (actual != expectedCode) {
            throw IllegalStateException("Gmail SMTP a répondu : ${response.trim()}")
        }
    }
}
