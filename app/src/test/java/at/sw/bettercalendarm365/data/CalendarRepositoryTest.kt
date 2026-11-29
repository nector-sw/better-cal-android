package at.sw.bettercalendarm365.data

import androidx.room.Room
import at.sw.bettercalendarm365.auth.*
import at.sw.bettercalendarm365.core.AccountInput
import at.sw.bettercalendarm365.graph.*
import com.microsoft.identity.client.AuthenticationCallback
import com.microsoft.identity.client.exception.MsalUiRequiredException
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CalendarRepositoryTest {
    private lateinit var db: CalendarDatabase
    private lateinit var auth: AccountAuth
    private lateinit var repo: CalendarRepository
    private val removed = mutableListOf<String>()
    private val forgotten = mutableListOf<String>()
    private val tokens = mutableListOf<Boolean>()
    private val requests = mutableListOf<String>()
    private val rejected = mutableSetOf<String>()
    private var failSignOut = false
    private var failForget = false
    private var needsUi = false
    private var failGraph = false
    private var remote = listOf(GraphCalendar("one", "Default", isDefaultCalendar = true), GraphCalendar("two", "Team"))

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CalendarDatabase::class.java)
            .allowMainThreadQueries().build()
        auth = object : AccountAuth {
            override suspend fun silent(account: Account, forceRefresh: Boolean): Access {
                tokens.add(forceRefresh)
                if (needsUi || (forceRefresh && "ui" in rejected)) throw MsalUiRequiredException("no_tokens_found", "fixture")
                return Access(if (forceRefresh) "fresh" else "cached", 12345L)
            }
            override suspend fun signOut(account: Account) {
                removed.add(account.msalId!!)
                check(!failSignOut)
            }
            override suspend fun forget(key: String) {
                forgotten.add(key)
                check(!failForget)
            }
        }
        repo = CalendarRepository(db, auth, object : CalendarService {
            override suspend fun me(token: String): GraphUser {
                requests.add("me/$token")
                return GraphUser("profile", "test@lab.example", "Test")
            }
            override suspend fun calendars(token: String): List<GraphCalendar> {
                requests.add("calendars/$token")
                if (token in rejected) throw GraphFailure(401)
                if (failGraph) throw IOException("private response detail")
                return remote
            }
        })
    }

    @After fun close() = db.close()

    private suspend fun add(label: String): String {
        repo.add(AccountInput(label, UUID.randomUUID().toString(), "lab.example"))
        return repo.accounts.first().single { it.label == label }.key
    }

    private suspend fun signIn(key: String) = repo.signIn(key) { Identity("identity", "test@lab.example", 1000L) }

    @Test fun syncMergesSelectionAndIsolatesIdenticalRemoteIdsByAccount() = runBlocking {
        val one = add("One")
        val two = add("Two")
        signIn(one)
        signIn(two)
        assertEquals(AccountState.SIGNED_IN, db.dao().account(one)?.state)
        assertEquals("test@lab.example", db.dao().account(one)?.upn)
        repo.select(one, "one", false)
        remote = listOf(GraphCalendar("one", "Renamed", isDefaultCalendar = true))
        repo.refresh(one)
        val row = repo.calendars(one).first().single()
        assertEquals("Renamed", row.name)
        assertFalse(row.selected)
        assertEquals(2, repo.calendars(two).first().size)
        assertTrue(repo.calendars(two).first().first().selected)
        repo.remove(one)
        assertTrue(removed.isEmpty())
        assertEquals(listOf(one), forgotten)
        assertNull(db.dao().account(one))
        assertTrue(repo.calendars(one).first().isEmpty())
        assertEquals(two, repo.accounts.first().single().key)
    }

    @Test fun failedSyncKeepsSnapshotAndSignOutKeepsLoginHint() = runBlocking {
        val key = add("Test")
        assertEquals(AccountState.SIGN_IN_NEEDED, db.dao().account(key)?.state)
        signIn(key)
        val before = repo.calendars(key).first()
        failGraph = true
        repo.refresh(key)
        assertEquals(before, repo.calendars(key).first())
        assertEquals(AccountState.ERROR, db.dao().account(key)?.state)
        assertEquals("io_error", db.dao().account(key)?.lastError)
        needsUi = true
        repo.refresh(key)
        assertEquals(AccountState.SIGN_IN_NEEDED, db.dao().account(key)?.state)
        assertNull(db.dao().account(key)?.expiresAt)
        repo.signOut(key)
        val account = requireNotNull(db.dao().account(key))
        assertEquals("test@lab.example", account.upn)
        assertNull(account.msalId)
        assertNull(account.lastError)
        assertEquals(listOf("identity"), removed)
        assertTrue(repo.calendars(key).first().isEmpty())
    }

    @Test fun groupOnlyCalendarRetainsSelectionAndFailedGroupReadKeepsSnapshot() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            repo = CalendarRepository(db, auth, GraphClient(server.url("/")))
            val key = add("One")
            fun enqueueListing(groupCalendars: MockResponse) {
                for (json in listOf("""{"id":"user","userPrincipalName":"user@lab.example"}""",
                    """{"value":[]}""", """{"value":[{"id":"team"}]}""")) {
                    server.enqueue(MockResponse.Builder().body(json).build())
                }
                server.enqueue(groupCalendars)
            }
            enqueueListing(MockResponse.Builder().body("""{"value":[{"id":"group-only","name":"Team"}]}""").build())
            signIn(key)
            assertFalse(repo.calendars(key).first().single().selected)
            repo.select(key, "group-only", true)
            enqueueListing(MockResponse.Builder().body("""{"value":[{"id":"group-only","name":"Renamed"}]}""").build())
            repo.refresh(key)
            val calendar = repo.calendars(key).first().single()
            assertTrue(calendar.selected)
            assertEquals("Renamed", calendar.name)

            enqueueListing(MockResponse.Builder().code(403).build())
            repo.refresh(key)
            assertEquals("graph_http_403", db.dao().account(key)?.lastError)
            assertEquals(listOf(calendar), repo.calendars(key).first())
        }
    }

    @Test fun otherBindingChecksHomeIdAcrossClientIdsAndReleasesOnlyTheLastBinding() = runBlocking {
        val one = add("One")
        val two = add("Two")
        signIn(one)
        assertFalse(db.dao().hasOtherBinding(one, "identity"))
        signIn(two)
        assertNotEquals(db.dao().account(one)?.clientId, db.dao().account(two)?.clientId)
        assertTrue(db.dao().hasOtherBinding(one, "identity"))
        assertFalse(db.dao().hasOtherBinding(one, "different"))
        repo.signOut(one)
        assertTrue(removed.isEmpty())
        assertNull(db.dao().account(one)?.msalId)
        assertTrue(repo.calendars(one).first().isEmpty())
        assertFalse(db.dao().hasOtherBinding(two, "identity"))
        repo.signOut(two)
        assertEquals(listOf("identity"), removed)
    }

    @Test fun removeForgetsAndDeletesEvenWhenMsalSignOutFails() = runBlocking {
        val key = add("One")
        signIn(key)
        failSignOut = true
        repo.signOut(key)
        assertEquals(AccountState.ERROR, db.dao().account(key)?.state)
        assertEquals("identity", db.dao().account(key)?.msalId)
        assertTrue(repo.calendars(key).first().isNotEmpty())
        repo.remove(key)
        assertEquals(listOf("identity", "identity"), removed)
        assertEquals(listOf(key), forgotten)
        assertNull(db.dao().account(key))
        assertTrue(repo.calendars(key).first().isEmpty())
    }

    @Test fun removeDeletesTheRowIfConfigCleanupFails() = runBlocking {
        val key = add("One")
        signIn(key)
        failForget = true
        repo.remove(key)
        assertEquals(listOf(key), forgotten)
        assertNull(db.dao().account(key))
        assertTrue(repo.calendars(key).first().isEmpty())
    }

    @Test fun exportedV1SchemaMatchesTheDatabaseRoomCreates() {
        val file = File("schemas/${CalendarDatabase::class.java.name}/1.json")
        val schema = Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject
        val sqlite = db.openHelper.readableDatabase
        assertEquals(sqlite.version, schema.getValue("version").jsonPrimitive.int)
        sqlite.query("SELECT identity_hash FROM room_master_table WHERE id = 42").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(cursor.getString(0), schema.getValue("identityHash").jsonPrimitive.content)
        }
    }

    @Test fun switchingIdentityReleasesOldIdentityAndClearsProfileAndCalendars() = runBlocking {
        val key = add("One")
        signIn(key)
        assertEquals("Test", db.dao().account(key)?.displayName)
        failGraph = true
        repo.signIn(key) { Identity("other", "other@lab.example", 1000L) }
        val account = requireNotNull(db.dao().account(key))
        assertEquals(listOf("identity"), removed)
        assertEquals("other", account.msalId)
        assertEquals("other@lab.example", account.upn)
        assertNull(account.displayName)
        assertTrue(repo.calendars(key).first().isEmpty())
    }

    @Test fun signInCancelledPreservesPreviousErrorAndState() = runBlocking {
        val key = add("One")
        failGraph = true
        signIn(key)
        val before = requireNotNull(db.dao().account(key))
        assertEquals("io_error", before.lastError)
        repo.signIn(key) { throw SignInCancelled() }
        assertEquals(before, db.dao().account(key))
    }

    @Test fun cancellingInteractiveWaitReleasesRepositoryMutexBeforeMsalResponds() = runBlocking {
        val key = add("One")
        val started = CompletableDeferred<AuthenticationCallback>()
        val job = launch { repo.signIn(key) { awaitInteractive { started.complete(it) } } }
        val callback = started.await()
        job.cancel()
        try {
            withTimeout(5000) { signIn(key) }
            assertTrue(job.isCompleted)
        } finally {
            callback.onCancel()
        }
        assertEquals(AccountState.SIGNED_IN, db.dao().account(key)?.state)
    }

    @Test fun unauthorizedCalendarReadRestartsFromProfileWithFreshToken() = runBlocking {
        val key = add("One")
        rejected.add("cached")
        signIn(key)
        assertEquals(listOf(false, true), tokens)
        assertEquals(listOf("me/cached", "calendars/cached", "me/fresh", "calendars/fresh"), requests)
        assertEquals(AccountState.SIGNED_IN, db.dao().account(key)?.state)
        assertEquals(2, repo.calendars(key).first().size)
    }

    @Test fun rejectedFreshTokenOrUiRequiredPreservesSnapshotAndRequiresSignIn() = runBlocking {
        val key = add("One")
        signIn(key)
        val snapshot = repo.calendars(key).first()
        for ((failure, code) in listOf("fresh" to "graph_http_401", "ui" to "no_tokens_found")) {
            rejected.clear()
            rejected.addAll(listOf("cached", failure))
            tokens.clear()
            repo.refresh(key)
            val account = requireNotNull(db.dao().account(key))
            assertEquals(listOf(false, true), tokens)
            assertEquals(AccountState.SIGN_IN_NEEDED, account.state)
            assertNull(account.expiresAt)
            assertEquals(code, account.lastError)
            assertEquals(snapshot, repo.calendars(key).first())
        }
    }
}
