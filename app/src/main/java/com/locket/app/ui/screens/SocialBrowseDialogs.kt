package com.locket.app.ui.screens

import androidx.compose.foundation.clickable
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

@Composable
internal fun GroupsBrowseDialog(viewModel: LocketViewModel, owner: String, friends: List<Friend>, onDismiss: () -> Unit) {
    var group by remember(owner) { mutableStateOf<JsonObject?>(null) }
    var records by remember(owner, group) { mutableStateOf<List<JsonObject>>(emptyList()) }
    var error by remember(owner, group) { mutableStateOf<String?>(null) }
    var loading by remember(owner, group) { mutableStateOf(true) }
    var refresh by remember(owner, group) { mutableIntStateOf(0) }
    var cursor by remember(owner, group) { mutableStateOf<Long?>(null) }
    var before by remember(owner, group) { mutableStateOf<Long?>(null) }
    val names = remember(friends) { friends.associateBy { it.uid } }
    fun name(uid: String?) = if (uid == owner) "Bạn" else names[uid]?.let { it.displayName.ifBlank { it.username } }.orEmpty().ifBlank { uid.orEmpty() }
    fun groupTitle(row: JsonObject): String = row.string("name") ?: row.rows("users")
        .mapNotNull { it.string("user_id") }.filter { it != owner }.map { name(it) }
        .joinToString(", ").ifBlank { "Nhóm" }
    LaunchedEffect(owner, group, refresh, before) {
        loading = true
        error = null
        val id = group?.string("id")
        val args = JsonObject().apply {
            if (id != null) {
                addProperty("group_id", id)
                before?.let { addProperty("before_timestamp", it) }
                addProperty("limit", 40)
                add("client_cache_options", JsonObject().apply { add("current_messages", JsonArray()) })
            }
        }
        viewModel.apiClient.fetchSocialData(if (id == null) "getGroupsState" else "getGroupMessages", args, owner)
            .onSuccess { data ->
                if (id == null) records = data.rows("groups").filter { it.string("id") != null && it.rows("users").any { u -> u.string("user_id") == owner } }
                else {
                    val page = data.rows("messages").filter { it.string("id") != null && it.long("created_at") != null }
                    records = (if (before == null) page else records + page)
                        .distinctBy { it.string("id") }.sortedByDescending { it.long("created_at") }
                    cursor = data.long("before_timestamp")?.takeIf { before == null || it < before!! }
                }
            }.onFailure { error = it.message ?: "Không tải được dữ liệu" }
        loading = false
    }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(group?.let(::groupTitle) ?: "Trò chuyện nhóm") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                SocialStatus(loading, error, records.isEmpty(), if (group == null) "Chưa có nhóm" else "Chưa có tin nhắn")
                if (records.isNotEmpty()) LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(records, key = { it.string("id") ?: it.hashCode().toString() }) { row ->
                        if (group == null) {
                            Column(Modifier.fillMaxWidth().clickable { group = row }.padding(8.dp)) {
                                Text(groupTitle(row), style = MaterialTheme.typography.titleMedium)
                                Text("${row.rows("users").size} thành viên")
                            }
                        } else {
                            val content = row.obj("content")
                            val message = when (content?.string("type")) {
                                "text" -> content.string("content")
                                "userAddedToGroup" -> "${name(content.string("user_id"))} đã tham gia nhóm"
                                "userRemovedFromGroup" -> "${name(content.string("user_id"))} đã rời hoặc bị xóa khỏi nhóm"
                                "groupNameChanged" -> content.string("name")?.let { "Đổi tên nhóm: $it" } ?: "Đã xóa tên nhóm"
                                "groupImageChanged" -> "Đã thay đổi ảnh nhóm"
                                else -> null
                            }
                            val moment = content?.obj("moment")
                            Column {
                                Text(name(row.string("user_id")), style = MaterialTheme.typography.labelMedium)
                                message?.let { Text(it) }
                                moment?.string("thumbnail_url")?.takeIf { it.startsWith("https://") }?.let {
                                    SkeletonAsyncImage(it, null, Modifier.size(120.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop)
                                }
                            }
                        }
                    }
                    if (group != null && cursor != null && !loading) item { TextButton(onClick = { before = cursor }) { Text("Tải tin cũ") } }
                }
            }
        },
        confirmButton = { TextButton(onClick = { before = null; refresh++ }, enabled = !loading) { Text("Tải lại") } },
        dismissButton = { TextButton(onClick = { if (group != null) group = null else onDismiss() }) { Text(if (group != null) "Quay lại" else "Đóng") } })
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
