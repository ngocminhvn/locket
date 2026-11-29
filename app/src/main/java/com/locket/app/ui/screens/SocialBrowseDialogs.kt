package com.locket.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.locket.app.model.Friend
import com.locket.app.ui.LocketViewModel
import com.locket.app.ui.components.SkeletonAsyncImage
import java.time.LocalDate
import java.time.temporal.WeekFields

private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { it.isNotBlank() }
private fun JsonObject.obj(key: String): JsonObject? = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
private fun JsonObject.rows(key: String): List<JsonObject> =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject }.orEmpty()
private fun JsonObject.long(key: String): Long? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.let { runCatching { it.asLong }.getOrNull() }

@Composable
private fun SocialStatus(loading: Boolean, error: String?, empty: Boolean, emptyText: String) {
    if (loading) Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    else if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    else if (empty) Text(emptyText)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun GroupsBrowseDialog(viewModel: LocketViewModel, owner: String, friends: List<Friend>, startCreate: Boolean = false, onDismiss: () -> Unit) {
    val api = viewModel.apiClient
    val scope = rememberCoroutineScope()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val yellow = com.locket.app.ui.theme.LocketYellow
    val names = remember(friends) { friends.associateBy { it.uid } }
    var groups by remember(owner) { mutableStateOf<List<JsonObject>>(emptyList()) }
    var id by remember(owner) { mutableStateOf<String?>(null) }
    var records by remember(owner, id) { mutableStateOf<List<JsonObject>>(emptyList()) }
    var screen by remember(owner) { mutableStateOf(if (startCreate) "pick" else "list") }
    var selected by remember(owner) { mutableStateOf(setOf<String>()) }
    var query by remember { mutableStateOf("") }
    var groupName by remember { mutableStateOf("") }
    var message by remember(owner, id) { mutableStateOf("") }
    var error by remember(owner) { mutableStateOf<String?>(null) }
    var revision by remember(owner) { mutableIntStateOf(0) }
    var busy by remember(owner) { mutableStateOf(false) }
    var deleteCandidate by remember(owner, id) { mutableStateOf<String?>(null) }
    var leaveConfirm by remember(owner, id) { mutableStateOf(false) }
    var cursor by remember(owner, id) { mutableStateOf<Long?>(null) }
    val group = groups.firstOrNull { it.string("id") == id }
    val members = group?.rows("users").orEmpty().mapNotNull { it.string("user_id") }
    fun name(uid: String?) = if (uid == owner) "Bạn" else names[uid]?.let { it.displayName.ifBlank { it.username } }.orEmpty().ifBlank { uid.orEmpty() }
    fun title(row: JsonObject) = row.string("name") ?: row.rows("users").mapNotNull { it.string("user_id") }.filter { it != owner }.map { name(it) }.joinToString(", ").ifBlank { "Nhóm" }
    fun text(row: JsonObject): String {
        val c = row.obj("content") ?: return ""
        return when (c.string("type")) {
            "text" -> c.string("content").orEmpty()
            "userAddedToGroup" -> "${name(c.string("user_id"))} đã tham gia nhóm"
            "userRemovedFromGroup" -> "${name(c.string("user_id"))} đã rời nhóm"
            "groupNameChanged" -> "Đã đổi tên nhóm: ${c.string("name").orEmpty()}"
            "groupImageChanged" -> "Đã thay đổi ảnh nhóm"
            else -> if (c.string("moment_id") != null) "Khoảnh khắc" else ""
        }
    }
    fun write(endpoint: String, args: JsonObject, done: (JsonObject) -> Unit = {}) {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try { api.groupCall(endpoint, args, owner).onSuccess { done(it); revision++ }.onFailure { error = it.message } }
            finally { busy = false }
        }
    }
    fun send(value: String) {
        val content = value.trim()
        if (content.isBlank() || busy) return
        if (screen == "draft") {
            if (selected.size < 2) return
            write("createGroup", JsonObject().apply {
                addProperty("name", groupName.trim().ifBlank { selected.map { name(it) }.joinToString(", ") })
                add("image_url", com.google.gson.JsonNull.INSTANCE)
                add("users", JsonArray().apply { selected.filter { it != owner }.forEach { add(it) } })
                add("initial_message", JsonObject().apply {
                    addProperty("content", content); addProperty("client_token", java.util.UUID.randomUUID().toString())
                    add("intensity", com.google.gson.JsonNull.INSTANCE)
                })
            }) { data ->
                val created = data.obj("group")
                val newId = created?.string("id")
                if (created == null || newId == null) error = "Chưa xác nhận được nhóm mới; hãy tải lại"
                else { groups = listOf(created) + groups.filterNot { it.string("id") == newId }; id = newId; message = ""; screen = "chat" }
            }
        } else {
            val active = id ?: return
            write("groupChatOp", JsonObject().apply {
                addProperty("type", "sendMessage"); addProperty("group_id", active)
                addProperty("client_token", java.util.UUID.randomUUID().toString())
                add("intensity", com.google.gson.JsonNull.INSTANCE); addProperty("message", content)
            }) { message = "" }
        }
    }
    suspend fun loadMessages(active: String, before: Long? = null) {
        val args = JsonObject().apply {
            addProperty("group_id", active); addProperty("limit", 50)
            before?.let { addProperty("before_timestamp", it) }
            add("client_cache_options", JsonObject().apply {
                add("current_messages", JsonArray().apply { if (before == null) records.take(100).forEach { m ->
                    add(JsonObject().apply { addProperty("id", m.string("id")); addProperty("created_at", m.long("created_at")) })
                } })
            })
        }
        api.groupCall("getGroupMessages", args, owner).onSuccess { data ->
            if (id != active) return@onSuccess
            if (data.get("messages")?.isJsonArray != true) { error = "Phản hồi tin nhắn không hợp lệ"; return@onSuccess }
            val removed = data.get("removed_message_ids")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }?.toSet().orEmpty()
            records = (data.rows("messages") + records).filter { it.string("id") != null && it.string("id") !in removed }
                .distinctBy { it.string("id") }.sortedByDescending { it.long("created_at") ?: 0L }
            if (before != null || cursor == null) cursor = data.long("before_timestamp")?.takeIf { before == null || it < before }
        }.onFailure { error = it.message }
    }
    LaunchedEffect(owner, id, revision) {
        val result = api.groupCall("getGroupsState", JsonObject().apply {
            add("current_group_ids", JsonArray()); addProperty("last_fetched_at", 0)
        }, owner)
        result.onSuccess { data ->
            if (data.get("groups")?.isJsonArray != true) { error = "Phản hồi nhóm không hợp lệ"; return@onSuccess }
            groups = data.rows("groups").filter { it.string("id") != null && it.rows("users").any { u -> u.string("user_id") == owner } }.sortedByDescending { it.long("last_updated_at") }
            val active = id
            if (active != null && groups.none { it.string("id") == active }) { id = null; screen = "list" }
            else if (active != null) loadMessages(active)
        }.onFailure { error = it.message }
    }
    LaunchedEffect(owner, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            var retry = 1000L
            while (true) {
                try { api.groupEvents(owner).collect { revision++; retry = 1000L } }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { }
                kotlinx.coroutines.delay(retry); retry = (retry * 2).coerceAtMost(30000L)
            }
        }
    }
    fun back() { if (!busy) when (screen) {
        "list" -> onDismiss()
        "draft" -> screen = "pick"
        "info" -> screen = "chat"
        "add" -> screen = "info"
        else -> { id = null; screen = "list" }
    } }
    androidx.compose.ui.window.Dialog(onDismissRequest = { back() },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF191919)).statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { back() }) { Text("‹", color = Color.White, fontSize = 26.sp) }
                Text(when (screen) { "pick" -> "Trò chuyện mới"; "draft" -> "Nhóm mới"; "add" -> "Thêm vào nhóm"; "chat", "info" -> group?.let(::title) ?: "Nhóm"; else -> "Trò chuyện nhóm" },
                    Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1)
                if (screen == "chat") TextButton(onClick = { groupName = group?.string("name").orEmpty(); screen = "info" }) { Text("•••", color = Color.White) }
                TextButton(onClick = { revision++ }) { Text("↻", color = Color.White) }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            when (screen) {
                "list" -> {
                    LazyColumn(Modifier.weight(1f)) {
                        if (groups.isEmpty()) item { Text("Giới thiệu nhóm!\nTạo nhóm cùng những người bạn.", color = Color.White, modifier = Modifier.padding(20.dp)) }
                        items(groups, key = { it.string("id").orEmpty() }) { row ->
                            Row(Modifier.fillMaxWidth().clickable { id = row.string("id"); screen = "chat" }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                GroupFace(row, names, Modifier.size(54.dp))
                                Column(Modifier.weight(1f).padding(12.dp)) {
                                    Text(title(row), color = Color.White, fontWeight = FontWeight.Bold)
                                    Text(row.obj("latest_message")?.let(::text).orEmpty(), color = Color.Gray, maxLines = 1)
                                }
                                Text("›", color = Color.Gray)
                            }
                        }
                    }
                    Button(onClick = { selected = emptySet(); query = ""; screen = "pick" }, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = yellow)) { Text("Nhóm mới", color = Color.Black) }
                }
                "pick", "add" -> {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Tìm bạn bè…") }, singleLine = true)
                    val choices = friends.filter { it.uid != owner && (screen != "add" || it.uid !in members) && (it.displayName.contains(query, true) || it.username.contains(query, true)) }
                    LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 16.dp)) {
                        items(choices.size) { index ->
                            val f = choices[index]; val checked = f.uid in selected
                            Column(Modifier.clickable { selected = if (checked) selected - f.uid else if (screen == "add") setOf(f.uid) else if (selected.size < 15) selected + f.uid else selected }, horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(84.dp).border(3.dp, if (checked) yellow else Color.DarkGray, CircleShape).padding(5.dp)) {
                                    FriendFace(f, Modifier.fillMaxSize())
                                    if (checked) Box(Modifier.align(Alignment.BottomEnd).size(24.dp).background(yellow, CircleShape), contentAlignment = Alignment.Center) { Text("✓", color = Color.Black) }
                                }
                                Text(name(f.uid), color = Color.White, maxLines = 1)
                            }
                        }
                    }
                    Button(enabled = !busy && selected.size >= (if (screen == "add") 1 else 2), onClick = {
                        if (screen == "pick") { groupName = selected.map { name(it) }.joinToString(", "); screen = "draft" }
                        else write("groupUserOp", JsonObject().apply { addProperty("type", "addUser"); addProperty("group_id", id); addProperty("user_id", selected.first()) }) { screen = "info" }
                    }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = yellow)) { Text(if (screen == "add") "Thêm vào nhóm" else "Nhóm mới (${selected.size})", color = Color.Black) }
                }
                "info" -> {
                    group?.let { GroupFace(it, names, Modifier.size(110.dp).align(Alignment.CenterHorizontally)) }
                    OutlinedTextField(groupName, { groupName = it }, Modifier.fillMaxWidth(), label = { Text("Tên nhóm") })
                    TextButton(enabled = !busy && groupName.isNotBlank(), onClick = { write("updateGroup", JsonObject().apply { addProperty("group_id", id); addProperty("name", groupName.trim()) }) }) { Text("Lưu tên nhóm", color = yellow) }
                    TextButton(onClick = { selected = emptySet(); query = ""; screen = "add" }) { Text("＋ Thêm vào nhóm", color = yellow) }
                    Text("Người mới có thể xem các tin nhắn trước đó", color = Color.Gray)
                    LazyColumn(Modifier.weight(1f)) { items(members) { uid ->
                        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { FriendFace(names[uid], Modifier.size(44.dp)); Text(name(uid), Modifier.padding(start = 12.dp), color = Color.White) }
                    } }
                    TextButton(enabled = !busy && id != null, onClick = { leaveConfirm = true }) { Text("Rời nhóm", color = MaterialTheme.colorScheme.error) }
                }
                else -> {
                    if (screen == "draft") OutlinedTextField(groupName, { groupName = it }, Modifier.fillMaxWidth(), label = { Text("Tên nhóm") })
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(records, key = { it.string("id").orEmpty() }) { m ->
                            val own = m.string("user_id") == owner
                            val system = m.obj("content")?.string("type") != "text"
                            if (system) Text(text(m), color = Color.Gray, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            else Row(Modifier.fillMaxWidth(), horizontalArrangement = if (own) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Bottom) {
                                if (!own) FriendFace(names[m.string("user_id")], Modifier.size(34.dp))
                                Column(Modifier.widthIn(max = 250.dp).padding(horizontal = 6.dp)) {
                                    if (!own) Text(name(m.string("user_id")), color = Color.Gray, fontSize = 12.sp)
                                    Text(text(m), color = if (own) Color.Black else Color.White, modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(if (own) Color(0xFFE6E6E6) else Color(0xFF393939)).combinedClickable(onClick = {}, onLongClick = { if (own) deleteCandidate = m.string("id") }).padding(12.dp))
                                }
                            }
                        }
                        if (cursor != null && id != null) item { TextButton(onClick = { val active = id ?: return@TextButton; val before = cursor ?: return@TextButton; scope.launch { loadMessages(active, before) } }) { Text("Tải tin cũ") } }
                    }
                    if (screen == "draft") Text("Nhóm được tạo khi gửi tin nhắn đầu tiên.", color = Color.Gray)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(message, { message = it }, Modifier.weight(1f), placeholder = { Text("Tin nhắn…") }, shape = RoundedCornerShape(26.dp), maxLines = 3)
                        if (message.isBlank() && screen == "chat") listOf("💛", "🔥", "😍").forEach { emoji ->
                            TextButton(enabled = !busy, onClick = { send(emoji) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.width(38.dp)) { Text(emoji, fontSize = 20.sp) }
                        } else TextButton(enabled = !busy && message.isNotBlank(), onClick = { send(message) }) { Text("Gửi", color = yellow) }
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = yellow)
        }
    }
    deleteCandidate?.let { messageId ->
        AlertDialog(onDismissRequest = { deleteCandidate = null }, title = { Text("Thu hồi tin nhắn?") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                val active = id ?: return@TextButton
                deleteCandidate = null
                write("groupChatOp", JsonObject().apply {
                    addProperty("type", "deleteMessage"); addProperty("group_id", active); addProperty("message_id", messageId)
                }) { records = records.filterNot { it.string("id") == messageId } }
            }) { Text("Thu hồi") } }, dismissButton = { TextButton(onClick = { deleteCandidate = null }) { Text("Hủy") } })
    }
    if (leaveConfirm) AlertDialog(onDismissRequest = { leaveConfirm = false }, title = { Text("Rời nhóm?") },
        text = { Text("Bạn sẽ không còn nhận tin nhắn từ nhóm này.") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            val active = id ?: return@TextButton
            leaveConfirm = false
            write("groupUserOp", JsonObject().apply {
                addProperty("type", "removeUser"); addProperty("group_id", active); addProperty("user_id", owner)
                addProperty("timestamp", System.currentTimeMillis()); addProperty("fully_remove_self", true)
            }) { groups = groups.filterNot { it.string("id") == active }; id = null; screen = "list" }
        }) { Text("Rời nhóm") } }, dismissButton = { TextButton(onClick = { leaveConfirm = false }) { Text("Hủy") } })
}

@Composable
private fun FriendFace(friend: Friend?, modifier: Modifier) {
    Box(modifier.clip(CircleShape).background(Color.DarkGray), contentAlignment = Alignment.Center) {
        if (!friend?.avatarUrl.isNullOrBlank()) SkeletonAsyncImage(friend!!.avatarUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(friend?.displayName?.take(1).orEmpty().ifBlank { "?" }, color = Color.White)
    }
}

@Composable
private fun GroupFace(group: JsonObject, names: Map<String, Friend>, modifier: Modifier) {
    Box(modifier.clip(CircleShape).background(Color.DarkGray).padding(4.dp), contentAlignment = Alignment.Center) {
        val url = group.string("image_url")
        if (url?.startsWith("https://") == true) SkeletonAsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(Modifier.fillMaxSize()) {
            group.rows("users").mapNotNull { it.string("user_id") }.take(4).chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.Center) {
                    row.forEach { FriendFace(names[it], Modifier.weight(1f).fillMaxHeight().aspectRatio(1f)) }
                }
            }
        }
    }
}

@Composable
internal fun RollcallBrowseDialog(viewModel: LocketViewModel, owner: String, friends: List<Friend>, onDismiss: () -> Unit) {
    var date by remember(owner) { mutableStateOf(LocalDate.now()) }
    var refresh by remember { mutableIntStateOf(0) }
    var posts by remember(owner, date) { mutableStateOf<List<JsonObject>>(emptyList()) }
    var error by remember(owner, date) { mutableStateOf<String?>(null) }
    var loading by remember(owner, date) { mutableStateOf(true) }
    val week = date.get(WeekFields.ISO.weekOfWeekBasedYear())
    val year = date.get(WeekFields.ISO.weekBasedYear())
    val names = remember(friends) { friends.associateBy { it.uid } }
    LaunchedEffect(owner, date, refresh) {
        loading = true
        error = null
        val args = JsonObject().apply { addProperty("week_of_year", week); addProperty("year", year) }
        viewModel.apiClient.fetchSocialData("getRollcallPosts", args, owner).onSuccess { data -> posts = data.rows("posts") }
            .onFailure { error = it.message ?: "Không tải được Rollcall" }
        loading = false
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Rollcall · Tuần $week/$year") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = !loading && year >= 2024 && (year > 2024 || week > 1), onClick = { date = date.minusWeeks(1) }) { Text("Tuần trước") }
                    TextButton(enabled = !loading && date.plusWeeks(1) <= LocalDate.now(), onClick = { date = date.plusWeeks(1) }) { Text("Tuần sau") }
                }
                SocialStatus(loading, error, posts.isEmpty(), "Chưa có bài Rollcall trong tuần này")
                if (posts.isNotEmpty()) LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(posts) { post ->
                        val uid = post.string("user")
                        val name = if (uid == owner) "Bạn" else names[uid]?.let { it.displayName.ifBlank { it.username } }.orEmpty().ifBlank { uid.orEmpty() }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (name.isNotBlank()) Text(name, style = MaterialTheme.typography.titleSmall)
                            for (item in post.rows("items")) {
                                val url = item.string("main_url") ?: item.string("mainUrl") ?: item.string("thumbnail_url") ?: item.string("thumbnailUrl")
                                if (url?.startsWith("https://") == true) SkeletonAsyncImage(url, null,
                                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp)), contentScale = ContentScale.Crop)
                            }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(enabled = !loading, onClick = { refresh++ }) { Text("Tải lại") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } })
}
