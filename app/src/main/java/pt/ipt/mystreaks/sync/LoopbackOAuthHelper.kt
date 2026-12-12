package pt.ipt.mystreaks.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object LoopbackOAuthHelper {

    private const val PREFERRED_PORT = 53682

    data class PkceResult(
        val code: String,
        val codeVerifier: String,
        val redirectUri: String,
        val usedClientId: String
    )

    suspend fun authorizeViaBrowser(context: Context, clientId: String): PkceResult =
        withContext(Dispatchers.IO) {
            val cleanClientId = clientId.trim()
            val loopback = InetAddress.getByName("127.0.0.1")
            val server = runCatching {
                ServerSocket(PREFERRED_PORT, 4, loopback)
            }.getOrElse {
                ServerSocket(0, 4, loopback)
            }
            server.soTimeout = 120_000
            val port = server.localPort
            val redirectUri = "http://127.0.0.1:$port/callback"

            val verifier = randomUrlSafe(32)
            val challenge = sha256Base64Url(verifier)
            val expectedState = randomUrlSafe(24)

            val authUri = Uri.parse("https://accounts.google.com/o/oauth2/v2/auth")
                .buildUpon()
                .appendQueryParameter("client_id", cleanClientId)
                .appendQueryParameter("redirect_uri", redirectUri)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("scope", "openid email profile")
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", expectedState)
                .appendQueryParameter("prompt", "select_account")
                .build()

            withContext(Dispatchers.Main) {
                OAuthRedirectActivity.returnActivityClass = (context as? android.app.Activity)?.javaClass
                try {
                    val customTabsIntent = CustomTabsIntent.Builder()
                        .setShowTitle(true)
                        .build()
                    customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    customTabsIntent.launchUrl(context, authUri)
                } catch (_: Exception) {
                    val intent = Intent(Intent.ACTION_VIEW, authUri).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }
            }

            server.use { srv ->
                var attempts = 0
                while (attempts < 8) {
                    attempts++
                    srv.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                        val firstLine = reader.readLine().orEmpty()
                        while (true) {
                            val hdr = reader.readLine()
                            if (hdr.isNullOrEmpty()) break
                        }
                        val path = firstLine.split(" ").getOrNull(1).orEmpty()

                        if (!path.startsWith("/callback")) {
                            val notFound =
                                "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            socket.getOutputStream().write(notFound.toByteArray(StandardCharsets.UTF_8))
                            socket.getOutputStream().flush()
                            return@use
                        }

                        val parsed = Uri.parse("http://127.0.0.1$path")
                        val err = parsed.getQueryParameter("error")
                        val code = parsed.getQueryParameter("code")
                        val state = parsed.getQueryParameter("state")

                        val ok = err == null && !code.isNullOrBlank() && state == expectedState
                        val html = if (ok) {
                            """
                            <html>
                            <head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
                            <body style="font-family:sans-serif;text-align:center;padding:40px;background:#0f172a;color:#f8fafc">
                              <h2>Login concluído</h2>
                              <p>A voltar à app MyStreaks...</p>
                              <p style="margin-top:24px"><a href="mystreaks://oauth-complete" style="display:inline-block;padding:12px 20px;background:#4f46e5;color:#fff;text-decoration:none;border-radius:10px;font-weight:600">Voltar ao MyStreaks</a></p>
                              <script>setTimeout(function(){ window.location.replace("mystreaks://oauth-complete"); }, 150);</script>
                            </body>
                            </html>
                            """.trimIndent()
                        } else {
                            """
                            <html>
                            <head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
                            <body style="font-family:sans-serif;text-align:center;padding:40px;background:#0f172a;color:#fca5a5">
                              <h2>Erro no login</h2>
                              <p>Volta à app MyStreaks e tenta novamente.</p>
                              <p style="margin-top:24px"><a href="mystreaks://oauth-complete" style="color:#93c5fd">Voltar ao MyStreaks</a></p>
                            </body>
                            </html>
                            """.trimIndent()
                        }
                        val htmlBytes = html.toByteArray(StandardCharsets.UTF_8)
                        val resp =
                            "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${htmlBytes.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
                        socket.getOutputStream().write(htmlBytes)
                        socket.getOutputStream().flush()

                        if (!err.isNullOrBlank()) {
                            throw IllegalStateException("Google OAuth erro: $err")
                        }
                        if (state != expectedState) {
                            throw IllegalStateException("OAuth state inválido.")
                        }
                        val validCode = code?.takeIf { it.isNotBlank() }
                            ?: throw IllegalStateException("Código OAuth em falta.")
                        return@withContext PkceResult(
                            code = validCode,
                            codeVerifier = verifier,
                            redirectUri = redirectUri,
                            usedClientId = cleanClientId
                        )
                    }
                }
                throw IllegalStateException("Callback OAuth não recebido.")
            }
        }

    private fun randomUrlSafe(numBytes: Int): String {
        val bytes = ByteArray(numBytes)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }
}
