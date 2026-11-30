package at.sw.bettercalendarm365.auth

import com.microsoft.identity.client.claims.ClaimsRequest
import android.app.Activity
import android.content.Context
import at.sw.bettercalendarm365.BuildConfig
import at.sw.bettercalendarm365.data.Account
import com.microsoft.identity.client.*
import com.microsoft.identity.client.exception.MsalException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val scopes = listOf("User.Read", "Calendars.ReadWrite", "Calendars.ReadWrite.Shared")

// The repository serializes credential operations, including interactive browser requests.
class MsalAccounts(private val context: Context) : AccountAuth {
    private val clients = mutableMapOf<String, IMultipleAccountPublicClientApplication>()
    private fun config(key: String) = File(context.filesDir, "msal-$key.json")

    private suspend fun client(account: Account) = withContext(Dispatchers.IO) {
        clients.getOrPut(account.key) {
            val file = config(account.key)
            file.writeText(msalConfig(account.clientId, account.tenant, context.packageName, BuildConfig.MSAL_SIGNATURE_HASH))
            PublicClientApplication.createMultipleAccountPublicClientApplication(context, file)
        }
    }

    suspend fun interactive(activity: Activity, account: Account): Identity {
        val pca = client(account)
        return withContext(Dispatchers.Main.immediate) {
            awaitInteractive { callback ->
                val parameters = AcquireTokenParameters.Builder()
                    .startAuthorizationFromActivity(activity)
                    .withScopes(scopes)
                    .fromAuthority(authority(account.tenant))
                    .apply { account.upn?.let { withLoginHint(it) } }
                    .apply { account.pendingClaims?.let { withClaims(ClaimsRequest.getClaimsRequestFromJsonString(it)) } }
                    .withCallback(callback).build()
                pca.acquireToken(parameters)
            }
        }
    }

    override suspend fun silent(account: Account, forceRefresh: Boolean): Access = withContext(Dispatchers.IO) {
        val pca = client(account)
        val identity = account.msalId?.let { pca.getAccount(it) } ?: throw SignInNeeded()
        val parameters = AcquireTokenSilentParameters.Builder()
            .apply { account.pendingClaims?.let { withClaims(ClaimsRequest.getClaimsRequestFromJsonString(it)) } }
            .forceRefresh(forceRefresh)
            .forAccount(identity).fromAuthority(authority(account.tenant)).withScopes(scopes).build()
        val result = pca.acquireTokenSilent(parameters)
        Access(result.accessToken, result.expiresOn.time, result.scope.orEmpty().toList())
    }

    override suspend fun signOut(account: Account) {
        val id = account.msalId ?: return
        withContext(Dispatchers.IO) {
            val pca = client(account)
            pca.getAccount(id)?.let { check(pca.removeAccount(it)) }
        }
    }

    override suspend fun forget(key: String) = withContext(Dispatchers.IO) {
        clients.remove(key)
        val file = config(key)
        check(!file.exists() || file.delete())
    }
}

internal suspend fun awaitInteractive(start: (AuthenticationCallback) -> Unit): Identity =
    suspendCancellableCoroutine { completion ->
        start(object : AuthenticationCallback {
            override fun onSuccess(result: IAuthenticationResult) {
                completion.resume(Identity(result.account.id, result.account.username, result.expiresOn.time, result.scope.orEmpty().toList()))
            }
            override fun onError(exception: MsalException) = completion.resumeWithException(exception)
            override fun onCancel() = completion.resumeWithException(SignInCancelled())
        })
    }
