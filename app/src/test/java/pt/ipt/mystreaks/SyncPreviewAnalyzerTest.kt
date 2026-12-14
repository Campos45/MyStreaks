package pt.ipt.mystreaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.ipt.mystreaks.sync.LocalAuthRequest
import pt.ipt.mystreaks.sync.PushRequest
import pt.ipt.mystreaks.sync.RemotePreviewCandidate
import pt.ipt.mystreaks.sync.SyncPreviewAnalyzer
import pt.ipt.mystreaks.sync.SyncPreviewItem
import pt.ipt.mystreaks.sync.SyncSummaryResponse

class SyncPreviewAnalyzerTest {

    @Test
    fun analyzeFlagsOlderRemoteAndBulkDeletes() {
        val summary = SyncSummaryResponse(
            latestRevision = 15L,
            lastSyncAt = 1_700_000_000_000L,
            lastSyncDevice = "MyStreaks Desktop",
            totalRecords = 6L,
            activeRecords = 2L,
            deletedRecords = 4L
        )
        val dirty = listOf(
            SyncPreviewItem(
                entityType = "task",
                syncId = "t-local",
                label = "Revisar plano",
                action = "push_local",
                updatedAt = 800_000L,
                localUpdatedAt = 800_000L,
                deletedAt = null,
                isOlderThanLocal = false,
                summary = "A enviar: Tarefa pendente • P2"
            )
        )
        val candidates = listOf(
            RemotePreviewCandidate(
                entityType = "streak",
                syncId = "s-1",
                entityJson = """{"name":"Correr","type":"D","completed_dates_json":"[1000,2000]"}""",
                revision = 12L,
                updatedAt = 100_000L,
                deletedAt = null,
                localUpdatedAt = 500_000L,
                localDeletedAt = null,
                localIsDirty = false
            ),
            RemotePreviewCandidate(
                entityType = "task",
                syncId = "t-1",
                entityJson = """{"name":"T1"}""",
                revision = 13L,
                updatedAt = 600_000L,
                deletedAt = 600_000L,
                localUpdatedAt = 500_000L,
                localDeletedAt = null,
                localIsDirty = false
            ),
            RemotePreviewCandidate(
                entityType = "task",
                syncId = "t-2",
                entityJson = """{"name":"T2"}""",
                revision = 14L,
                updatedAt = 600_000L,
                deletedAt = 600_000L,
                localUpdatedAt = 500_000L,
                localDeletedAt = null,
                localIsDirty = false
            ),
            RemotePreviewCandidate(
                entityType = "task",
                syncId = "t-3",
                entityJson = """{"name":"T3"}""",
                revision = 15L,
                updatedAt = 600_000L,
                deletedAt = 600_000L,
                localUpdatedAt = 500_000L,
                localDeletedAt = null,
                localIsDirty = false
            )
        )

        val preview = SyncPreviewAnalyzer.analyze(summary, 5L, 4, dirty, candidates)
        assertEquals("MyStreaks Desktop", preview.lastSyncDevice)
        assertEquals(1, preview.pushCount)
        assertEquals(1, preview.remoteOlderCount)
        assertEquals(3, preview.pullDeleteCount)
        assertTrue(preview.requiresExplicitRiskConfirmation())
        assertTrue(preview.hasPendingChanges())
        assertEquals(2, preview.riskWarnings.size)
        val olderItem = preview.items.first { it.syncId == "s-1" }
        assertTrue(olderItem.isOlderThanLocal)
        assertTrue(olderItem.summary.contains("2 registos"))
    }

    @Test
    fun analyzeSafeNewItemsDoesNotRequireRiskConfirmation() {
        val summary = SyncSummaryResponse(latestRevision = 4L, activeRecords = 1L)
        val candidates = listOf(
            RemotePreviewCandidate(
                entityType = "list",
                syncId = "l-1",
                entityJson = """{"name":"Compras","content":"Arroz e Massa"}""",
                revision = 4L,
                updatedAt = 500_000L,
                deletedAt = null,
                localUpdatedAt = null,
                localDeletedAt = null,
                localIsDirty = false
            )
        )
        val preview = SyncPreviewAnalyzer.analyze(summary, 2L, 0, emptyList(), candidates)
        assertEquals(1, preview.pullNewCount)
        assertEquals(0, preview.remoteOlderCount)
        assertFalse(preview.requiresExplicitRiskConfirmation())
        assertTrue(preview.riskWarnings.isEmpty())
        assertTrue(preview.hasPendingChanges())
    }

    @Test
    fun dirtyConflictWithOlderRemoteTimestampDoesNotTriggerSafetyBrake() {
        val summary = SyncSummaryResponse(latestRevision = 4L, activeRecords = 1L)
        val candidates = listOf(
            RemotePreviewCandidate(
                entityType = "streak",
                syncId = "s-conflict",
                entityJson = """{"name":"Ler","type":"D","completed_dates_json":"[1000]"}""",
                revision = 4L,
                updatedAt = 100_000L,
                deletedAt = null,
                localUpdatedAt = 500_000L,
                localDeletedAt = null,
                localIsDirty = true
            )
        )
        val preview = SyncPreviewAnalyzer.analyze(summary, 2L, 1, emptyList(), candidates)
        assertEquals(1, preview.conflictCount)
        assertEquals(0, preview.remoteOlderCount)
        assertFalse(preview.requiresExplicitRiskConfirmation())
        assertEquals(1, preview.riskWarnings.size)
    }

    @Test
    fun requestDtosPreserveSafetyDefaults() {
        val localReq = LocalAuthRequest("martim", "secret123", "Pixel")
        assertEquals("martim", localReq.username)
        val pushReq = PushRequest(emptyList())
        assertFalse(pushReq.forceOverwriteOlder)
        assertEquals(null, pushReq.deviceName)
    }
}
