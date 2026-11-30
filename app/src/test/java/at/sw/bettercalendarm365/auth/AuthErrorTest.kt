package at.sw.bettercalendarm365.auth

import com.microsoft.identity.client.exception.MsalServiceException
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class AuthErrorTest {
    @Test fun brokerFailureShowsOnlyFirstSentenceAndCorrelation() {
        val id = UUID.randomUUID().toString()
        val e = MsalServiceException("invalid_client", "Broker failure. AADSTS7000218: Missing client assertion. More detail.\nTrace ID: hidden\nCorrelation ID: $id\naccess_token=hidden", null)
        assertEquals("invalid_client · AADSTS7000218 Missing client assertion. · Correlation ID $id", authError(e))
        e.correlationId = UUID.randomUUID().toString()
        assertTrue(authError(e).endsWith(e.correlationId!!))
    }

    @Test fun excludesRawBrokerPayloadAndInlineToken() {
        assertEquals("invalid_client", authError(MsalServiceException("invalid_client", "access_token=hidden", null)))
        val e = MsalServiceException("invalid_client", "AADSTS90000: Authentication failed access_token=hidden", null)
        assertEquals("invalid_client · AADSTS90000 Authentication failed", authError(e))
    }
}
