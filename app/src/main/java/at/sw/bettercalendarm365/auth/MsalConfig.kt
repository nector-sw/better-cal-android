package at.sw.bettercalendarm365.auth

import java.net.URLEncoder
import kotlinx.serialization.json.*

fun authority(tenant: String) = "https://login.microsoftonline.com/$tenant"

fun msalConfig(clientId: String, tenant: String, packageName: String, hash: String) = buildJsonObject {
    put("client_id", clientId)
    put("redirect_uri", "msauth://$packageName/${URLEncoder.encode(hash, "UTF-8")}")
    putJsonArray("authorities") {
        addJsonObject {
            put("type", "AAD")
            put("authority_url", authority(tenant))
            put("default", true)
            // MSAL 8.7 reads the tenant from authority_url when present. Keep the audience consistent.
            putJsonObject("audience") {
                put("type", "AzureADMyOrg")
                put("tenant_id", tenant)
            }
        }
    }
    put("account_mode", "MULTIPLE")
    put("broker_redirect_uri_registered", true)
}.toString()
