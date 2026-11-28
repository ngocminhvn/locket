package com.locket.app.api

import com.google.firestore.v1.FirestoreGrpc
import com.google.firestore.v1.ListenRequest
import com.google.firestore.v1.ListenResponse
import com.google.firestore.v1.StructuredQuery
import com.google.firestore.v1.Target
import com.google.firestore.v1.TargetChange
import com.google.firestore.v1.Document
import com.google.firestore.v1.Value
import io.grpc.Context
import io.grpc.Metadata
import io.grpc.okhttp.OkHttpChannelBuilder
import io.grpc.stub.MetadataUtils
import io.grpc.stub.StreamObserver
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.buffer

/** Firestore bidirectional Listen RPC, authenticated by the existing ID token.
 * Query removals (window eviction) are not document deletes. */
internal class FirestoreListen {
    data class Delta(
        val documents: List<Document> = emptyList(),
        val deletedIds: Set<String> = emptySet(),
        val ready: Boolean = false,
        val removedIds: Set<String> = emptySet()
    )

    fun listen(database: String, parent: String, collection: String, orderField: String, limit: Int?, token: String) = callbackFlow {
        val channel = OkHttpChannelBuilder.forAddress("firestore.googleapis.com", 443).useTransportSecurity().build()
        val rpcContext = Context.current().withCancellation()
        val headers = Metadata().apply {
            put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer $token")
            put(Metadata.Key.of("google-cloud-resource-prefix", Metadata.ASCII_STRING_MARSHALLER), database)
        }
        val snapshot = FirestoreListenState(bounded = limit != null)
        val observer = object : StreamObserver<ListenResponse> {
            override fun onNext(value: ListenResponse) {
                try {
                    val delta = snapshot.accept(value)
                    if (delta != null && trySend(delta).isFailure) {
                        close(IllegalStateException("Firestore listener buffer closed"))
                    }
                } catch (e: Exception) { close(e) }
                catch (e: LinkageError) { close(e) }
                catch (e: AssertionError) { close(IllegalStateException("Firestore response processing failed", e)) }
            }
            override fun onError(t: Throwable) { close(t) }
            override fun onCompleted() { close() }
        }
        try {
            val query = StructuredQuery.newBuilder()
                .addFrom(StructuredQuery.CollectionSelector.newBuilder().setCollectionId(collection))
                .addOrderBy(StructuredQuery.Order.newBuilder().setField(StructuredQuery.FieldReference.newBuilder().setFieldPath(orderField))
                    .setDirection(StructuredQuery.Direction.DESCENDING))
                .apply {
                    if (orderField != "__name__") addOrderBy(StructuredQuery.Order.newBuilder()
                        .setField(StructuredQuery.FieldReference.newBuilder().setFieldPath("__name__"))
                        .setDirection(StructuredQuery.Direction.DESCENDING))
                    if (limit != null) setLimit(com.google.protobuf.Int32Value.of(limit))
                }.build()
            val request = ListenRequest.newBuilder().setDatabase(database)
                .setAddTarget(Target.newBuilder().setTargetId(LISTEN_TARGET_ID)
                    .setQuery(Target.QueryTarget.newBuilder().setParent(parent).setStructuredQuery(query))).build()
            // Initialize descriptor accessors on the caller before entering gRPC's
            // asynchronous executor. The request is real, not fabricated data.
            request.allFields
            Target.getDefaultInstance().allFields
            StructuredQuery.getDefaultInstance().allFields
            ListenResponse.getDefaultInstance().allFields
            Document.getDefaultInstance().allFields
            Value.getDefaultInstance().allFields
            TargetChange.getDefaultInstance().allFields
            FirestoreGrpc.getListenMethod()
            rpcContext.run {
                val stream = FirestoreGrpc.newStub(channel)
                    .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                    .withDeadlineAfter(50, java.util.concurrent.TimeUnit.MINUTES).listen(observer)
                stream.onNext(request)
            }
            awaitClose()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { close(e) }
        catch (e: LinkageError) { close(e) }
        catch (e: AssertionError) { close(IllegalStateException("Firestore transport initialization failed", e)) }
        finally { rpcContext.cancel(null); channel.shutdownNow() }
    }.buffer(256)

}

private const val LISTEN_TARGET_ID = 1

/** State belongs to one RPC and is discarded on disconnect. */
internal class FirestoreListenState(private val bounded: Boolean) {
    private val initial = linkedMapOf<String, Document>()
    private val active = mutableMapOf<String, String>()
    private var current = false

    fun accept(value: ListenResponse): FirestoreListen.Delta? = when (value.responseTypeCase) {
        ListenResponse.ResponseTypeCase.DOCUMENT_CHANGE -> {
            val change = value.documentChange
            val doc = change.document
            when (LISTEN_TARGET_ID) {
                in change.targetIdsList -> {
                    val id = doc.fieldsMap["canonical_uid"]?.stringValue?.takeIf { it.isNotBlank() }
                        ?: doc.name.substringAfterLast('/')
                    active[doc.name] = id
                    if (!current) initial[doc.name] = doc
                    if (current) FirestoreListen.Delta(documents = listOf(doc)) else null
                }
                in change.removedTargetIdsList -> remove(doc.name, deleted = false)
                else -> null
            }
        }
        ListenResponse.ResponseTypeCase.DOCUMENT_DELETE ->
            remove(value.documentDelete.document, deleted = true)
        ListenResponse.ResponseTypeCase.DOCUMENT_REMOVE ->
            remove(value.documentRemove.document, deleted = false)
        ListenResponse.ResponseTypeCase.TARGET_CHANGE -> targetChange(value.targetChange)
        ListenResponse.ResponseTypeCase.FILTER -> {
            val filter = value.filter
            check(filter.targetId != LISTEN_TARGET_ID || filter.count == active.size) {
                "Firestore requested target reconciliation"
            }
            null
        }
        else -> null
    }

    private fun remove(name: String, deleted: Boolean): FirestoreListen.Delta? {
        initial.remove(name)
        val id = active.remove(name) ?: name.substringAfterLast('/')
        return when {
            deleted -> FirestoreListen.Delta(deletedIds = setOf(id))
            !bounded -> FirestoreListen.Delta(removedIds = setOf(id))
            else -> null
        }
    }

    private fun targetChange(change: TargetChange): FirestoreListen.Delta? {
        if (change.targetIdsCount != 0 && LISTEN_TARGET_ID !in change.targetIdsList) return null
        return when (change.targetChangeType) {
            TargetChange.TargetChangeType.CURRENT -> {
                current = true
                FirestoreListen.Delta(documents = initial.values.toList(), ready = true).also { initial.clear() }
            }
            TargetChange.TargetChangeType.RESET -> {
                current = false
                initial.clear()
                active.clear()
                null
            }
            TargetChange.TargetChangeType.REMOVE -> error("Firestore removed the target")
            else -> null
        }
    }
}
