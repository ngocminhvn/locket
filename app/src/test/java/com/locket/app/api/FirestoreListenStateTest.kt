package com.locket.app.api

import com.google.firestore.v1.Document
import com.google.firestore.v1.DocumentChange
import com.google.firestore.v1.DocumentDelete
import com.google.firestore.v1.DocumentRemove
import com.google.firestore.v1.ExistenceFilter
import com.google.firestore.v1.ListenResponse
import com.google.firestore.v1.TargetChange
import com.google.firestore.v1.Value
import org.junit.Assert.*
import org.junit.Test

class FirestoreListenStateTest {
    private val document = Document.newBuilder().setName("fixture/path-id")
        .putFields("canonical_uid", Value.newBuilder().setStringValue("canonical").build()).build()

    @Test fun resetAndReconnectPublishOnlyTheNewSnapshot() {
        val state = FirestoreListenState(bounded = true)
        assertNull(state.accept(change(document)))
        assertEquals(listOf(document), state.accept(target(TargetChange.TargetChangeType.CURRENT))?.documents)
        val stale = document.toBuilder().setName("fixture/stale").build()
        assertEquals(listOf(stale), state.accept(change(stale))?.documents)
        assertNull(state.accept(target(TargetChange.TargetChangeType.RESET)))
        assertNull(state.accept(change(document)))
        val refreshed = state.accept(target(TargetChange.TargetChangeType.CURRENT))
        assertEquals(listOf(document), refreshed?.documents)
        assertTrue(refreshed?.ready == true)
        val mismatch = ListenResponse.newBuilder().setFilter(ExistenceFilter.newBuilder().setTargetId(1).setCount(2)).build()
        assertThrows(IllegalStateException::class.java) { state.accept(mismatch) }
        val freshRpc = FirestoreListenState(bounded = true)
        assertTrue(freshRpc.accept(target(TargetChange.TargetChangeType.CURRENT))?.documents.orEmpty().isEmpty())
    }

    @Test fun evictionIsNotADeletionAndKnownDeleteUsesCanonicalId() {
        val state = FirestoreListenState(bounded = true)
        state.accept(change(document))
        state.accept(target(TargetChange.TargetChangeType.CURRENT))
        val deleted = ListenResponse.newBuilder().setDocumentDelete(DocumentDelete.newBuilder().setDocument(document.name)).build()
        assertEquals(setOf("canonical"), state.accept(deleted)?.deletedIds)
        state.accept(change(document))
        val evicted = ListenResponse.newBuilder().setDocumentRemove(DocumentRemove.newBuilder().setDocument(document.name)).build()
        assertNull(state.accept(evicted))
        assertNull(state.accept(target(TargetChange.TargetChangeType.CURRENT)))
        val unbounded = FirestoreListenState(bounded = false)
        unbounded.accept(change(document))
        unbounded.accept(target(TargetChange.TargetChangeType.CURRENT))
        val removal = requireNotNull(unbounded.accept(evicted))
        assertEquals(setOf("canonical"), removal.removedIds)
        assertTrue(removal.deletedIds.isEmpty())
    }

    @Test fun repeatedCurrentDoesNotReplaceLiveSnapshotWithEmptyList() {
        val state = FirestoreListenState(bounded = false)
        state.accept(change(document))
        assertEquals(listOf(document), state.accept(target(TargetChange.TargetChangeType.CURRENT))?.documents)
        assertNull(state.accept(target(TargetChange.TargetChangeType.CURRENT)))
    }

    @Test fun initialRemovalDoesNotPublishPartialSnapshot() {
        val state = FirestoreListenState(bounded = false)
        state.accept(change(document))
        val removal = ListenResponse.newBuilder().setDocumentRemove(DocumentRemove.newBuilder().setDocument(document.name)).build()
        assertNull(state.accept(removal))
        val ready = requireNotNull(state.accept(target(TargetChange.TargetChangeType.CURRENT)))
        assertTrue(ready.ready)
        assertTrue(ready.documents.isEmpty())
    }

    @Test fun targetRemovalRetainsStatusWithoutLoggingServerDescription() {
        val state = FirestoreListenState(bounded = false)
        val response = ListenResponse.newBuilder().setTargetChange(
            TargetChange.newBuilder().setTargetChangeType(TargetChange.TargetChangeType.REMOVE)
                .addTargetIds(1).setCause(com.google.rpc.Status.newBuilder().setCode(7).setMessage("private test content"))
        ).build()
        val error = assertThrows(ListenFailure::class.java) { state.accept(response) }
        assertEquals("target_removed", error.reason)
        assertEquals(7, error.status)
        val diagnostic = listenDiagnostic(error)
        assertTrue(diagnostic.contains("PERMISSION_DENIED"))
        assertFalse(diagnostic.contains("private test content"))
    }

    @Test fun persistentFailuresUseSlowRetryInsteadOfNetworkRetryStorms() {
        assertTrue(slowListenRetry(ListenFailure("target_removed", 9)))
        assertTrue(slowListenRetry(ListenFailure("target_removed", 7)))
        assertTrue(slowListenRetry(io.grpc.Status.RESOURCE_EXHAUSTED.asRuntimeException()))
        assertTrue(slowListenRetry(ListenFailure("transport_disabled_after_linkage_error")))
        assertFalse(slowListenRetry(io.grpc.Status.UNAVAILABLE.asRuntimeException()))
        assertFalse(slowListenRetry(io.grpc.Status.DEADLINE_EXCEEDED.asRuntimeException()))
        assertFalse(slowListenRetry(ListenFailure("existence_filter_mismatch")))
    }

    private fun change(doc: Document): ListenResponse = ListenResponse.newBuilder()
        .setDocumentChange(DocumentChange.newBuilder().setDocument(doc).addTargetIds(1)).build()

    private fun target(type: TargetChange.TargetChangeType): ListenResponse = ListenResponse.newBuilder()
        .setTargetChange(TargetChange.newBuilder().setTargetChangeType(type).addTargetIds(1)).build()
}
