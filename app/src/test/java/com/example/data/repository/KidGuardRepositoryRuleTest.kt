package com.example.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.base.FirestoreEmulatorTestBase
import com.example.data.local.KidGuardDatabase
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.UUID

class KidGuardRepositoryRuleTest : FirestoreEmulatorTestBase() {

  private lateinit var localDb: KidGuardDatabase

  @Before
  fun setUpLocalDb() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    localDb = Room.inMemoryDatabaseBuilder(context, KidGuardDatabase::class.java)
      .allowMainThreadQueries()
      .build()
  }

  @After
  fun closeLocalDb() {
    localDb.close()
  }

  @Test
  fun createChildAndSyncOfflineLogs_authenticatedOwner_succeeds() = runBlocking {
    val uid = signInTestUser(ALICE_EMAIL)
    val dao = localDb.offlineQueueDao()
    val repository = KidGuardRepository(firestore, auth, dao)

    val accountRes = withTimeout(TIMEOUT_MS) { repository.ensureFamilyAccount("Alice", ALICE_EMAIL) }
    assertTrue(accountRes.isSuccess)

    val childId = "child_${UUID.randomUUID().toString().take(8)}"
    val childRes = withTimeout(TIMEOUT_MS) { repository.createChildProfile(childId = childId, name = "Aarav") }
    assertTrue(childRes.isSuccess)

    // Capture notification & call log while offline (isNetworkAvailable = false)
    val ntfRes = repository.saveNotificationOfflineFirst(
      childId = childId,
      packageName = "com.whatsapp",
      appName = "WhatsApp",
      title = "Study group",
      content = "Math homework uploaded",
      flaggedContent = false,
      isNetworkAvailable = false,
    )
    assertTrue(ntfRes.isSuccess)

    val callRes = repository.saveCallLogOfflineFirst(
      childId = childId,
      phoneNumber = "+919876543210",
      contactName = "Mom",
      callType = "INCOMING",
      durationSeconds = 95,
      isNetworkAvailable = false,
    )
    assertTrue(callRes.isSuccess)

    assertEquals(1, dao.getPendingNotifications().size)
    assertEquals(1, dao.getPendingCallLogs().size)

    // Internet returns -> flush offline queue to Firestore
    val flushed = withTimeout(TIMEOUT_MS) { repository.flushOfflineQueue() }
    assertTrue(flushed.isSuccess)
    assertEquals(2, flushed.getOrThrow())
    assertEquals(0, dao.getPendingNotifications().size)
    assertEquals(0, dao.getPendingCallLogs().size)

    val syncedNotifs = withTimeout(TIMEOUT_MS) {
      repository.observeNotifications(uid, childId).first { it.isNotEmpty() }
    }
    assertEquals(1, syncedNotifs.size)
    assertTrue(syncedNotifs.first().syncedFromOffline)

    val syncedCalls = withTimeout(TIMEOUT_MS) {
      repository.observeCallLogs(uid, childId).first { it.isNotEmpty() }
    }
    assertEquals(1, syncedCalls.size)
    assertTrue(syncedCalls.first().syncedFromOffline)
  }

  @Test
  fun observeChildren_crossUserAccess_failsWithPermissionDenied() = runBlocking {
    val aliceUid = signInTestUser(ALICE_EMAIL)
    val aliceRepo = KidGuardRepository(firestore, auth, localDb.offlineQueueDao())
    val childId = "child_${UUID.randomUUID().toString().take(8)}"
    withTimeout(TIMEOUT_MS) { aliceRepo.createChildProfile(childId = childId, name = "Riya").getOrThrow() }

    // Switch to Bob and try to read Alice's children
    signInTestUser(BOB_EMAIL)
    val bobRepo = KidGuardRepository(firestore, auth, localDb.offlineQueueDao())
    try {
      withTimeout(FLOW_TIMEOUT_MS) { bobRepo.observeChildren(aliceUid).first() }
      fail("Expected PERMISSION_DENIED for cross-user read")
    } catch (e: Exception) {
      val firestoreEx = e.unwrapFirestoreException()
      assertNotNull("Expected Firestore exception, got $e", firestoreEx)
      assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, firestoreEx?.code)
    }
  }

  @Test
  fun observeChildren_unauthenticated_failsWithPermissionDenied() = runBlocking {
    auth.signOut()
    val repository = KidGuardRepository(firestore, auth, localDb.offlineQueueDao())
    try {
      withTimeout(FLOW_TIMEOUT_MS) { repository.observeChildren("some_uid").first() }
      fail("Expected PERMISSION_DENIED when unauthenticated")
    } catch (e: Exception) {
      val firestoreEx = e.unwrapFirestoreException()
      assertNotNull("Expected Firestore exception, got $e", firestoreEx)
      assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, firestoreEx?.code)
    }
  }

  private companion object {
    const val ALICE_EMAIL = "alice_parent@test.com"
    const val BOB_EMAIL = "bob_parent@test.com"
    const val TIMEOUT_MS = 8000L
    const val FLOW_TIMEOUT_MS = 4000L
  }
}
