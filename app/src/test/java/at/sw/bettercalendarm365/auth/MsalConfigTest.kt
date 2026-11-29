package at.sw.bettercalendarm365.auth

import com.microsoft.identity.client.PublicClientApplicationConfigurationFactory
import com.microsoft.identity.client.configuration.AccountMode
import com.microsoft.identity.common.java.authorities.AzureActiveDirectoryAuthority
import com.microsoft.identity.common.java.authorities.AccountsInOneOrganization
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MsalConfigTest {
    @Test fun msalLoadsMultipleAccountTenantConfigurationAndEncodedRedirect() {
        val context = RuntimeEnvironment.getApplication()
        val client = UUID.randomUUID().toString()
        val file = File(context.cacheDir, "test-msal.json")
        for ((hash, encoded) in listOf("E8Fv+VHam4VWAaYUs91b8MxyQfM=" to "E8Fv%2BVHam4VWAaYUs91b8MxyQfM%3D",
            "+/==" to "%2B%2F%3D%3D")) {
            file.writeText(msalConfig(client, "lab.example", context.packageName, hash))
            val config = PublicClientApplicationConfigurationFactory.initializeConfiguration(context, file)
            assertEquals("msauth://${context.packageName}/$encoded", config.redirectUri)
            assertEquals(client, config.clientId)
            assertEquals(AccountMode.MULTIPLE, config.accountMode)
            assertEquals(true, config.useBroker)
            val authority = config.defaultAuthority as AzureActiveDirectoryAuthority
            assertTrue(authority.audience is AccountsInOneOrganization)
            assertEquals("lab.example", authority.audience.tenantId)
            assertEquals("https://login.microsoftonline.com/lab.example", authority.authorityUri.toString())
        }
    }
}
