package com.hsk.transitboard

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ManualUpdateTest {
    @Test fun aCheckNeverInstallsUntilTheUserConfirms() = runTest {
        var attempts = 0
        var checks = 0
        val session = ManualUpdate {
            checks++
            AvailableRelease("v9.1.0") {
                attempts++
                if (attempts == 1) InstallResult.PermissionRequested else InstallResult.Submitted
            }
        }
        assertEquals(UpdateStatus.Idle, session.status)
        assertEquals(0, checks)
        session.act()
        assertEquals("v9.1.0", (session.status as UpdateStatus.Available).release.tag)
        assertEquals(0, attempts)
        session.act()
        assertNotNull((session.status as UpdateStatus.Available).message)
        session.act()
        assertEquals(UpdateStatus.Submitted, session.status)
        assertEquals(1, checks)
        assertEquals(2, attempts)
    }

    @Test fun concurrentTapsDoNotDuplicateACheckOrInstall() = runTest {
        val checking = CompletableDeferred<Unit>()
        val checked = CompletableDeferred<Unit>()
        val installing = CompletableDeferred<Unit>()
        val installed = CompletableDeferred<Unit>()
        var checks = 0
        var installs = 0
        val session = ManualUpdate {
            checks++
            checking.complete(Unit)
            checked.await()
            AvailableRelease("v2.0.0") {
                installs++
                installing.complete(Unit)
                installed.await()
                InstallResult.Submitted
            }
        }
        val first = launch { session.act() }
        checking.await()
        assertEquals(UpdateStatus.Checking, session.status)
        session.act()
        checked.complete(Unit)
        first.join()
        val second = launch { session.act() }
        installing.await()
        assertEquals(UpdateStatus.Downloading, session.status)
        session.act()
        installed.complete(Unit)
        second.join()
        assertEquals(1, checks)
        assertEquals(1, installs)
        assertEquals(UpdateStatus.Submitted, session.status)
    }

    @Test fun failedChecksCanBeRetriedAndNeverClaimTheAppIsCurrent() = runTest {
        var checks = 0
        val session = ManualUpdate {
            if (checks++ == 0) throw IOException("private request detail")
            null
        }
        session.act()
        assertEquals(UpdateStatus.CheckFailed, session.status)
        session.act()
        assertEquals(UpdateStatus.Current, session.status)
        assertEquals(2, checks)
    }

    @Test fun anInstallFailurePreservesTheOfferWithoutExposingTheException() = runTest {
        var tries = 0
        val session = ManualUpdate {
            AvailableRelease("v1.2.3") {
                if (tries++ == 0) error("private request detail")
                InstallResult.Submitted
            }
        }
        session.act()
        session.act()
        val status = session.status as UpdateStatus.Available
        assertFalse(requireNotNull(status.message).contains("private request detail"))
        assertEquals("v1.2.3", status.release.tag)
        session.act()
        assertEquals(UpdateStatus.Submitted, session.status)
    }

    @Test fun cancellingTheSheetDoesNotBecomeAnError() = runTest {
        val session = ManualUpdate { throw CancellationException() }
        assertThrows<CancellationException> { session.act() }
        assertEquals(UpdateStatus.Idle, session.status)
    }
}
