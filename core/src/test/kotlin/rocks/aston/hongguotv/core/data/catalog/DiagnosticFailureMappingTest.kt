package rocks.aston.hongguotv.core.data.catalog

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.data.account.NativeAccountRepository
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

class DiagnosticFailureMappingTest {
    @Test fun networkMetadataSurvivesEveryExistingDomainBoundary() = runBlocking {
        val context = RequestContext("", 3)
        val credentials = object : CredentialProvider {
            override suspend fun snapshot(context: RequestContext): CredentialSnapshot = error("not requested")
            override suspend fun commitResponse(snapshot: CredentialSnapshot, cookies: Map<String, String?>, token: String?) = Unit
        }
        val wire = NetworkException(NetworkFailure.CONNECTION, "SAFE_NETWORK", networkReason = NetworkReason.DNS, responseBytes = 0)
        val account = NativeAccountRepository.safeFailure(wire)
        val library = rocks.aston.hongguotv.core.data.library.failure(wire)
        val catalog = try {
            CatalogRequests(HongguoApi(), credentials) { context }.guarded<Unit>(context) { throw wire }
            error("failure consumed")
        } catch (error: AppException) { error.failure }
        for (failure in listOf(account, library, catalog)) {
            assertEquals(FailureKind.NETWORK, failure.kind)
            assertEquals(NetworkReason.DNS, failure.networkReason)
            assertEquals(0L, failure.responseBytes)
            assertNull(failure.httpStatus)
            assertEquals("SAFE_NETWORK", failure.code)
        }
    }
}
