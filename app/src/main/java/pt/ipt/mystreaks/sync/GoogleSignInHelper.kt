package pt.ipt.mystreaks.sync

import android.app.Activity
import android.os.Build
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object GoogleSignInHelper {

    suspend fun signInAndCheckVault(
        activity: Activity,
        syncManager: SyncManager,
        serverUrl: String,
        manualClientId: String? = null
    ): KeyBundleCheckResult {
        val cleanUrl = syncManager.normalizeServerUrl(serverUrl)
        syncManager.store.saveServerUrl(cleanUrl)

        val authIds = withContext(Dispatchers.IO) {
            syncManager.resolveAuthClientIds(cleanUrl, manualClientId)
        }
        val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android" }

        val idToken = if (authIds.webClientId.isNotBlank()) {
            try {
                requestGoogleIdToken(activity, authIds.webClientId)
            } catch (e: GetCredentialCancellationException) {
                throw e
            } catch (_: NoCredentialException) {
                null
            } catch (_: GetCredentialException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        } else {
            null
        }

        return if (idToken != null) {
            withContext(Dispatchers.IO) {
                syncManager.authenticateWithGoogle(cleanUrl, idToken, deviceName)
            }
        } else {
            val pkceClientId = authIds.desktopClientId.ifBlank { authIds.webClientId }
            val pkce = LoopbackOAuthHelper.authorizeViaBrowser(activity, pkceClientId)
            withContext(Dispatchers.IO) {
                syncManager.authenticateWithGoogleCode(
                    serverUrl = cleanUrl,
                    code = pkce.code,
                    codeVerifier = pkce.codeVerifier,
                    redirectUri = pkce.redirectUri,
                    deviceName = deviceName,
                    clientId = pkce.usedClientId
                )
            }
        }
    }

    private suspend fun requestGoogleIdToken(activity: Activity, webClientId: String): String {
        val credentialManager = CredentialManager.create(activity)
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(false)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        val result = credentialManager.getCredential(activity, request)
        val credential = result.credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            return GoogleIdTokenCredential.createFrom(credential.data).idToken
        }
        throw IllegalStateException("Credencial Google inesperada.")
    }
}
