package me.watchguard.app.notify

import android.util.Log
import javax.activation.DataHandler
import javax.activation.FileDataSource
import me.watchguard.app.prefs.WatchGuardPrefs
import java.io.File
import java.util.Properties
import javax.mail.Authenticator
import javax.mail.Message
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart

/**
 * Blocking SMTP send. Call from a background thread/coroutine.
 * Throws on any failure so callers can decide whether to retry.
 */
class EmailNotifier(private val prefs: WatchGuardPrefs) {

    fun send(subject: String, body: String, attachment: File? = null) {
        val host = prefs.smtpHost.trim()
        val port = prefs.smtpPort
        val user = prefs.smtpUsername
        val pass = prefs.smtpPassword
        val from = prefs.smtpFrom.trim().ifEmpty { user }
        val to = prefs.smtpTo.trim()
        val security = prefs.smtpSecurity

        require(host.isNotEmpty()) { "SMTP host not set" }
        require(to.isNotEmpty()) { "SMTP recipient not set" }

        val props = Properties().apply {
            put("mail.smtp.host", host)
            put("mail.smtp.port", port.toString())
            put("mail.smtp.connectiontimeout", "15000")
            put("mail.smtp.timeout", "15000")
            put("mail.smtp.writetimeout", "15000")
            if (user.isNotEmpty()) put("mail.smtp.auth", "true")
            when (security) {
                "starttls" -> put("mail.smtp.starttls.enable", "true")
                "ssl" -> {
                    put("mail.smtp.ssl.enable", "true")
                    put("mail.smtp.socketFactory.port", port.toString())
                    put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory")
                }
            }
        }

        val session = if (user.isNotEmpty()) {
            Session.getInstance(props, object : Authenticator() {
                override fun getPasswordAuthentication() = PasswordAuthentication(user, pass)
            })
        } else {
            Session.getInstance(props)
        }

        val msg = MimeMessage(session).apply {
            setFrom(InternetAddress(from))
            setRecipients(Message.RecipientType.TO, InternetAddress.parse(to))
            setSubject(subject)
            val multipart = MimeMultipart()
            val textPart = MimeBodyPart().apply { setText(body, "UTF-8") }
            multipart.addBodyPart(textPart)
            if (attachment != null && attachment.exists()) {
                val attachPart = MimeBodyPart().apply {
                    dataHandler = DataHandler(FileDataSource(attachment))
                    fileName = attachment.name
                }
                multipart.addBodyPart(attachPart)
            }
            setContent(multipart)
        }

        Transport.send(msg)
        Log.i(TAG, "SMTP sent to $to (attachment=${attachment?.name})")
    }

    companion object {
        private const val TAG = "WatchGuard:Email"
    }
}
