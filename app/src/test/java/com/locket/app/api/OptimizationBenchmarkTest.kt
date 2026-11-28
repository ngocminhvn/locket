package com.locket.app.api

import com.google.firestore.v1.ArrayValue
import com.google.firestore.v1.Document
import com.google.firestore.v1.MapValue
import com.google.firestore.v1.Value
import com.google.gson.JsonParser
import com.google.protobuf.CodedOutputStream
import com.google.protobuf.NullValue
import com.google.protobuf.Timestamp
import com.locket.app.model.ChatMessage
import com.locket.app.model.Moment
import com.locket.app.model.reconcileFields
import com.locket.app.rust.FeedWireDecoder
import com.locket.app.rust.RustLocketCore
import com.locket.app.ui.MomentIndex
import com.locket.app.ui.mergeMomentDelta
import java.io.File
import java.lang.management.ManagementFactory
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

// Synthetic fixture only. Measurement runs on the GitHub Linux worker, outside Android.
internal object RealtimeNativeProbe {
    external fun decodeNative(input: ByteArray, chat: Boolean): ByteArray

    fun encode(docs: List<Document>): ByteArray {
        require(docs.size <= 100)
        val size = docs.sumOf { CodedOutputStream.computeMessageSize(1, it).toLong() }
        require(size <= 16 * 1024 * 1024)
        return ByteArray(size.toInt()).also { bytes ->
            val out = CodedOutputStream.newInstance(bytes)
            docs.forEach { out.writeMessage(1, it) }
            out.checkNoSpaceLeft()
        }
    }

    fun feed(docs: List<Document>, now: Long): List<Moment> =
        FeedWireDecoder.decode(decodeNative(encode(docs), false), now).moments

    fun chat(docs: List<Document>): RealtimeChatPage {
        val messages = FeedWireDecoder.decodeChat(decodeNative(encode(docs), true), "fixture", "self").messages
        val removed = if (docs.size == messages.size) emptySet() else {
            val retained = messages.mapTo(HashSet()) { it.id }
            docs.mapNotNullTo(HashSet()) { doc ->
                doc.name.substringAfterLast('/').takeIf {
                    it !in retained && ProtoFields(doc.fieldsMap).hasValue("deleted_moment")
                }
            }
        }
        return RealtimeChatPage(messages, removed)
    }
}

class OptimizationBenchmarkTest {
    @Volatile private var sink: Any? = null
    private val now = 1_800_000_000L

    @Test fun protobufJniParityAndLatency() {
        nativeReady()
        val malformed = Document.newBuilder().setName("fixture/broken").putFields("date", timestamp(1, -1)).build()
        assertThrows(IllegalArgumentException::class.java) { RealtimeNativeProbe.feed(listOf(malformed), now) }
        assertThrows(IllegalArgumentException::class.java) { RealtimeNativeProbe.decodeNative(byteArrayOf(10, -1), false) }
        val feed = List(24) { doc(it, chat = false) }
        val kotlin = parseRealtimeMoments(feed, now)
        val rust = RealtimeNativeProbe.feed(feed, now)
        assertEquals(kotlin.size, rust.size)
        kotlin.zip(rust).forEach { (a, b) ->
            assertEquals(a.copy(overlaysJson = ""), b.copy(overlaysJson = ""))
            assertEquals(JsonParser.parseString(a.overlaysJson), JsonParser.parseString(b.overlaysJson))
            assertEquals(a.overlay, b.overlay)
        }
        val chat = List(100) { doc(it, chat = true) }
        assertEquals(parseRealtimeChat(chat, "fixture", "self"), RealtimeNativeProbe.chat(chat))
        for (batch in listOf(1, 24)) {
            val docs = feed.take(batch)
            record("Listen feed ($batch)", "protobuf direct Kotlin", "serialize + JNI + prost + LKT1",
                { parseRealtimeMoments(docs, now) }, { RealtimeNativeProbe.feed(docs, now) })
        }
        for (batch in listOf(1, 100)) {
            val docs = chat.take(batch)
            record("Listen chat ($batch)", "protobuf direct Kotlin", "serialize + JNI + prost + LKT1",
                { parseRealtimeChat(docs, "fixture", "self") }, { RealtimeNativeProbe.chat(docs) })
        }
    }

    @Test fun restAndRealtimeAgreeOnSupportedFields() {
        nativeReady()
        val feedFields = mapOf("canonical_uid" to string("fixture-m"), "user" to string("self"),
            "thumbnail_url" to string("https://example.test/fixture-thumb"),
            "date" to timestamp(now, 123456789), "video_url" to nullValue(), "caption" to string(""))
        val document = Document.newBuilder().setName("fixture/m").putAllFields(feedFields).build()
        val restTimestamp = Instant.ofEpochSecond(now, 123456789).toString()
        val history = """[{"document":{"name":"fixture/m","fields":{"canonical_uid":{"stringValue":"fixture-m"},
            "user":{"stringValue":"self"},"thumbnail_url":{"stringValue":"https://example.test/fixture-thumb"},
            "date":{"timestampValue":"$restTimestamp"},"video_url":{"nullValue":null},"caption":{"stringValue":""}}}}]"""
        val parsed = RustLocketCore.parseHistory(history.toByteArray(), "self", false, nowSeconds = now)
        assertEquals(parseRealtimeMoments(listOf(document), now), parsed.moments)

        val chatFields = mapOf("sender" to string("self"), "created_at" to timestamp(now, 123456789),
            "body" to string("fixture"), "client_token" to string("fixture-token"), "reply_moment" to string("fixture-m"),
            "thumbnail_url" to string("https://example.test/fixture-thumb"), "deleted_moment" to nullValue())
        val chat = Document.newBuilder().setName("fixture/id-c").putAllFields(chatFields).build()
        val raw = """{"documents":[{"name":"fixture/id-c","fields":{"sender":{"stringValue":"self"},
            "created_at":{"timestampValue":"$restTimestamp"},"body":{"stringValue":"fixture"},
            "client_token":{"stringValue":"fixture-token"},"reply_moment":{"stringValue":"fixture-m"},
            "thumbnail_url":{"stringValue":"https://example.test/fixture-thumb"},"deleted_moment":{"nullValue":null}}}]}"""
        assertEquals(parseRealtimeChat(listOf(chat), "fixture", "self").messages,
            RustLocketCore.parseChat(raw.toByteArray(), "fixture", "self").messages)
    }

    @Test fun measureMergeOverlapAndIndex() {
        nativeReady()
        for (size in listOf(100, 1_000, 10_000)) {
            val current = List(size) { row(it) }
            for (count in listOf(1, 24)) {
                val updates = current.slice(size / 2 until size / 2 + count).map { it.copy(caption = "edited") }
                val before = baselineMerge(current, updates)
                val after = mergeMomentDelta(current, updates, emptySet(), emptySet(), emptySet())
                assertEquals(before.first, after.moments)
                assertEquals(before.second, after.upserts.size)
                record("Feed merge ($size rows, $count edits)", "874525e merge + write diff", "Kotlin delta",
                    { baselineMerge(current, updates) }, { mergeMomentDelta(current, updates, emptySet(), emptySet(), emptySet()) })
            }
            val changed = current[size / 2].copy(caption = "edited")
            val updated = current.toMutableList().apply { this[size / 2] = changed }
            val base = MomentIndex(ZoneOffset.UTC).update(current, emptySet())
            val date = Instant.ofEpochSecond(changed.timestampSeconds).atZone(ZoneOffset.UTC).toLocalDate()
            val keyUrl = changed.thumbnailUrl.replace("token=a", "token=b")
            val index = base.update(listOf(changed), emptySet())
            assertEquals(oldIndexLookup(updated, changed.id, keyUrl, date),
                index.onDay(changed.userUid, date) to index.resolve(changed.id, keyUrl).moment)
            record("Index update and lookup ($size rows)", "rebuild calendar + chat maps", "shared incremental",
                { oldIndexLookup(updated, changed.id, keyUrl, date) },
                { val next = base.update(listOf(changed), emptySet())
                    next.onDay(changed.userUid, date) to next.resolve(changed.id, keyUrl).moment })
        }
        for (count in listOf(24, 100)) {
            val page = List(count) { ChatMessage("id-$it", "fixture", "self", true, "fixture", it.toLong()) }
            for (id in listOf(page.last().id, "missing")) {
                val kotlin = { page.none { it.id == id } }
                val rust = { RustLocketCore.needsFullChatRefresh(true, id, page) }
                assertEquals(kotlin(), rust())
                record("Chat overlap ($count, ${if (id == "missing") "miss" else "hit"})", "Rust JNI", "Kotlin scan", rust, kotlin, repeats = 100)
            }
        }
    }

    private fun doc(i: Int, chat: Boolean): Document {
        val doc = Document.newBuilder().setName("fixture/id-$i")
        if (chat) {
            val reaction = map("sender" to string("peer"), "emoji" to string("🔥"), "created_at" to timestamp(now, 123456789))
            doc.putAllFields(mapOf("sender" to string("self"), "created_at" to timestamp(now - i, 123456789),
                "client_token" to string("token-$i"), "reply_moment" to string("reply-$i"),
                "body" to string(if (i % 10 == 0) "" else "tin nhắn $i"),
                "thumbnail_url" to string("https://example.test/fixture-thumb"),
                "reactions" to array(reaction),
                "deleted_moment" to if (i % 10 == 0) string("deleted") else nullValue()))
        } else {
            val caption = map("overlay_type" to string("caption"), "alt_text" to string("Chú thích $i"),
                "data" to map("type" to string(if (i % 2 == 0) "review" else "weather"),
                    "payload" to map("rating" to Value.newBuilder().setDoubleValue(4.5).build(),
                        "cloud_cover" to Value.newBuilder().setDoubleValue(0.3).build(),
                        "future" to array(nullValue(), string("🍜")))))
            doc.putAllFields(mapOf("canonical_uid" to string("canonical-$i"), "user" to string("owner"),
                "thumbnail_url" to string("https://example.test/fixture-thumb"),
                "date" to timestamp(now - i, 123456789), "overlays" to if (i % 5 == 0) nullValue() else array(caption),
                "video_url" to nullValue()))
            if (i % 3 == 0) doc.putFields("caption", string(""))
        }
        return doc.build()
    }

    private fun string(value: String) = Value.newBuilder().setStringValue(value).build()
    private fun timestamp(seconds: Long, nanos: Int) =
        Value.newBuilder().setTimestampValue(Timestamp.newBuilder().setSeconds(seconds).setNanos(nanos)).build()
    private fun nullValue() = Value.newBuilder().setNullValue(NullValue.NULL_VALUE).build()
    private fun map(vararg values: Pair<String, Value>) =
        Value.newBuilder().setMapValue(MapValue.newBuilder().putAllFields(values.toMap())).build()
    private fun array(vararg values: Value) =
        Value.newBuilder().setArrayValue(ArrayValue.newBuilder().addAllValues(values.asList())).build()

    private fun row(i: Int) = Moment("id-$i", "owner-${i % 10}", "", thumbnailUrl =
        "https://firebasestorage.googleapis.com/v0/b/locket-img/o/users%2Fowner-${i % 10}%2Fmoments%2Fthumbnails%2F$i.jpg?token=a",
        timestampSeconds = now - i * 3600L)

    // Same merge and persistence diff as 874525e. Name resolution and DB writes are outside both timings.
    private fun baselineMerge(current: List<Moment>, incoming: List<Moment>): Pair<List<Moment>, Int> {
        val previous = if (incoming.size > 1) current.associateByTo(HashMap()) { it.id } else null
        val patches = incoming.map { next ->
            val old = if (previous == null) current.firstOrNull { it.id == next.id } else previous[next.id]
            next.reconcileFields(old).also { previous?.put(it.id, it) }
        }
        val single = patches.singleOrNull()
        val list = if (single != null) {
            val i = current.indexOfFirst { it.id == single.id }
            current.toMutableList().also { it[i] = single }
        } else RustLocketCore.mergeMoments(current, patches, emptySet(), emptySet())
        val old = current.associateByTo(HashMap()) { it.id }
        return list to list.count { old.remove(it.id) != it }
    }

    private fun oldIndexLookup(feed: List<Moment>, id: String, url: String, date: java.time.LocalDate): Pair<Moment?, Moment?> {
        val owner = feed.first { it.id == id }.userUid
        val days = LinkedHashMap<java.time.LocalDate, Moment>()
        val calendar = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC"))
        for (row in feed) if (row.userUid == owner) {
            calendar.timeInMillis = row.timestampSeconds * 1000
            val day = java.time.LocalDate.of(calendar.get(java.util.Calendar.YEAR),
                calendar.get(java.util.Calendar.MONTH) + 1, calendar.get(java.util.Calendar.DAY_OF_MONTH))
            days.putIfAbsent(day, row)
        }
        val ids = feed.associateBy { it.id }
        return days[date] to ids[id]?.takeIf { it.userUid == com.locket.app.ui.screens.chatThumbnailKey(url)?.owner }
    }

    private fun nativeReady() {
        assumeTrue(System.getenv("LOCKET_BENCHMARK_LIBRARY") != null)
        assertTrue("Host JNI library is required for the paired comparison", RustLocketCore.isAvailable)
    }

    private fun record(label: String, aLabel: String, bLabel: String, a: () -> Any?, b: () -> Any?, repeats: Int = 1) {
        val rounds = 240
        repeat(180) { repeat(repeats) { sink = a(); sink = b() } }
        val before = DoubleArray(rounds)
        val after = DoubleArray(rounds)
        val bean = ManagementFactory.getThreadMXBean()
        val beforeCpu = DoubleArray(rounds)
        val afterCpu = DoubleArray(rounds)
        val mxType = Class.forName("com.sun.management.ThreadMXBean")
        val getAllocated = mxType.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        val thread = Thread.currentThread().id
        fun allocated() = (getAllocated.invoke(bean, thread) as Long)
        var bytesA = 0L
        var bytesB = 0L
        fun measure(block: () -> Any?, samples: DoubleArray, cpuSamples: DoubleArray, i: Int): Long {
            val bytes0 = allocated()
            val cpu0 = bean.currentThreadCpuTime
            val t0 = System.nanoTime()
            repeat(repeats) { sink = block() }
            samples[i] = (System.nanoTime() - t0) / (repeats * 1000.0)
            cpuSamples[i] = (bean.currentThreadCpuTime - cpu0) / (repeats * 1000.0)
            return (allocated() - bytes0) / repeats
        }
        for (i in 0 until rounds) {
            if (i % 2 == 0) {
                bytesA += measure(a, before, beforeCpu, i)
                bytesB += measure(b, after, afterCpu, i)
            } else {
                bytesB += measure(b, after, afterCpu, i)
                bytesA += measure(a, before, beforeCpu, i)
            }
        }
        fun line(implementation: String, samples: DoubleArray, cpu: DoubleArray, bytes: Long): String {
            samples.sort()
            cpu.sort()
            return java.lang.String.format(java.util.Locale.ROOT, "| %s | %s | %.3f | %.3f | %.3f | %d |\n",
                label, implementation, samples[rounds / 2], samples[(rounds * 95 / 100) - 1], cpu[rounds / 2], bytes / rounds)
        }
        File(checkNotNull(System.getenv("LOCKET_BENCHMARK_OUTPUT"))).appendText(
            line(aLabel, before, beforeCpu, bytesA) + line(bLabel, after, afterCpu, bytesB))
    }
}
