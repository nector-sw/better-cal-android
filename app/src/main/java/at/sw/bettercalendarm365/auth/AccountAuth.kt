package at.sw.bettercalendarm365.auth

import at.sw.bettercalendarm365.data.Account

class Identity(val id: String, val username: String?, val expiresAt: Long)
class Access(val token: String, val expiresAt: Long)
class SignInNeeded : Exception()
class SignInCancelled : Exception()

interface AccountAuth {
    suspend fun silent(account: Account, forceRefresh: Boolean = false): Access
    suspend fun signOut(account: Account)
    suspend fun forget(key: String)
}
