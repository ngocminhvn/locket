package com.locket.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.locket.app.ui.LocketViewModel
import com.locket.app.ui.readSmallMomentOriginal
import com.locket.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun formatRecoveryDate(date: Int): String = "%02d/%02d/%04d".format(date % 100, date / 100 % 100, date / 10000)

private data class RecoveryPhoto(val bitmap: Bitmap, val original: ByteArray?)

@Composable
internal fun StreakRecoverySetting(viewModel: LocketViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val user by viewModel.currentUser.collectAsState()
    val moments by viewModel.moments.collectAsState()
    val loading by viewModel.ownHistoryLoading.collectAsState()
    val hasMore by viewModel.ownHistoryHasMore.collectAsState()
    val covered by viewModel.ownHistoryCoveredThrough.collectAsState()
    val historyError by viewModel.ownHistoryError.collectAsState()
    val restored by viewModel.restoredStreakDate.collectAsState()
    val candidate = remember(user.uid, moments, loading, hasMore, covered, restored) {
        viewModel.recoveryCandidate(user.uid, moments)
    }
    val boundary = java.time.LocalDate.now().minusDays(2).atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond()
    val historyReady = !hasMore || (covered?.let { it <= boundary } == true)
    LaunchedEffect(user.uid, loading, hasMore, covered, historyError) {
        if (user.uid.isNotBlank() && !loading && hasMore && !historyReady && historyError == null) viewModel.loadOwnHistory(verifyRecent = true)
    }
    var selectedDate by remember(user.uid) { mutableStateOf<Int?>(null) }
    var photo by remember(user.uid) { mutableStateOf<RecoveryPhoto?>(null) }
    var busy by remember(user.uid) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) {
            selectedDate = null
            photo = null
        } else if (selectedDate != null && !busy) {
            val requestedOwner = user.uid
            val requestedDate = selectedDate
            busy = true
            scope.launch {
                try {
                    val decoded = withContext(Dispatchers.IO) {
                        val original = context.contentResolver.openInputStream(uri)?.use { readSmallMomentOriginal(it) }
                        val bitmap = if (original != null) {
                            BitmapFactory.decodeByteArray(original, 0, original.size)
                        } else {
                            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                            check(options.outWidth > 0 && options.outHeight > 0) { "Ảnh không hợp lệ" }
                            var sample = 1
                            while (maxOf(options.outWidth, options.outHeight) / sample > 4096) sample *= 2
                            context.contentResolver.openInputStream(uri)?.use {
                                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                            }
                        }
                        RecoveryPhoto(checkNotNull(bitmap) { "Không đọc được ảnh" }, original)
                    }
                    if (viewModel.currentUser.value.uid == requestedOwner && selectedDate == requestedDate) photo = decoded
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    selectedDate = null
                    photo = null
                    if (viewModel.currentUser.value.uid == requestedOwner) {
                        com.locket.app.ui.components.reportFailure(e.message ?: "Không đọc được ảnh")
                    }
                }
                finally { busy = false }
            }
        }
    }
    ProfileSettingsRow(
        icon = { Icon(Icons.Default.LocalFireDepartment, null, tint = LocketYellow) },
        title = "Khôi phục chuỗi",
        subtitle = when {
            busy -> "Đang đọc ảnh..."
            candidate != null -> formatRecoveryDate(candidate)
            loading || (!historyReady && historyError == null) -> "Đang kiểm tra..."
            historyError != null -> "Không tải được lịch sử"
            else -> "Không có chuỗi cần khôi phục"
        },
        trailing = { Icon(Icons.Default.ChevronRight, null, tint = LocketTextDim) },
        enabled = !busy && selectedDate == null && (candidate != null || historyError != null),
        onClick = {
            if (candidate != null) {
                selectedDate = candidate
                photo = null
                try {
                    picker.launch("image/*")
                } catch (e: Exception) {
                    selectedDate = null
                    com.locket.app.ui.components.reportFailure(e.message ?: "Không mở được thư viện ảnh")
                }
            }
            else if (historyError != null) viewModel.loadOwnHistory(verifyRecent = true)
        }
    )
    selectedDate?.let { date ->
        val chosen = photo
        if (chosen != null) {
            StreakRecoveryReview(
                viewModel = viewModel,
                photo = chosen,
                date = date,
                eligible = candidate == date,
                owner = user.uid,
                avatarUrl = user.profilePictureUrl,
                avatarName = user.displayName.ifBlank { user.username },
                onClose = { selectedDate = null; photo = null }
            )
        }
    }
}

@Composable
private fun StreakRecoveryReview(
    viewModel: LocketViewModel,
    photo: RecoveryPhoto,
    date: Int,
    eligible: Boolean,
    owner: String,
    avatarUrl: String,
    avatarName: String,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var posting by remember(photo, owner) { mutableStateOf(false) }
    var attempt by remember(photo, owner) { mutableIntStateOf(0) }
    var failure by remember(photo, owner) { mutableStateOf<String?>(null) }
    val prepared = remember(photo, owner, attempt) {
        viewModel.prepareMomentThumbnail(photo.bitmap, photo.original)
    }
    val transferred = remember(prepared) { booleanArrayOf(false) }
    DisposableEffect(prepared) {
        onDispose { if (!transferred[0]) prepared.cancel() }
    }
    var preview by remember(prepared) { mutableStateOf<Bitmap?>(null) }
    var previewFailed by remember(prepared) { mutableStateOf(false) }
    LaunchedEffect(prepared) {
        try {
            val bytes = prepared.await()
            preview = if (bytes === photo.original) photo.bitmap else withContext(Dispatchers.Default) {
                checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) { "Không giải mã được ảnh gửi" }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { previewFailed = true }
    }
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.LocalDate.now(zone)
    val streak by remember(viewModel, owner, today, zone) {
        viewModel.observeOwnStreak(owner, today, zone)
    }.collectAsState(0)

    Dialog(
        onDismissRequest = { if (!posting) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val review = rememberMomentReviewSlots(
            bitmap = photo.bitmap,
            previewBitmap = preview,
            previewFailed = previewFailed,
            onRetryPreview = { attempt++ },
            originalJpeg = photo.original?.takeIf { it.size >= 2 && it[0] == 0xff.toByte() && it[1] == 0xd8.toByte() },
            preparedThumbnail = prepared,
            videoFile = null,
            friends = emptyList(),
            groups = emptyList(),
            recipientsReady = eligible,
            selfUid = owner,
            selfAvatarUrl = avatarUrl,
            selfAvatarName = avatarName,
            replyToFriend = null,
            streak = streak,
            isPosting = posting,
            streakRecovery = true,
            onCancel = { if (!posting) onClose() },
            onSend = { caption, recipients, overlays, selfOnly, expectedOwner, groupId ->
                if (!posting && eligible && preview != null && !selfOnly && groupId == null && recipients.isEmpty()) {
                    posting = true
                    failure = null
                    scope.launch {
                        try {
                            check(viewModel.enqueueMoment(photo.bitmap, caption, recipients, null, prepared,
                                overlaysJson = overlays, restoreDate = date, expectedOwner = expectedOwner,
                                originalPhoto = photo.original)) { "Hàng đợi đầy hoặc chưa đăng nhập" }
                            transferred[0] = true
                            onClose()
                            Toast.makeText(context, "Đã thêm yêu cầu khôi phục vào hàng đợi", Toast.LENGTH_SHORT).show()
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { failure = e.message ?: "Không gửi được yêu cầu" }
                        finally { posting = false }
                    }
                }
            }
        )
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).navigationBarsPadding().imePadding()) {
            val frameSize = minOf(maxWidth, (maxHeight - if (review.editingCaption) 24.dp else 310.dp).coerceAtLeast(120.dp))
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (!review.editingCaption) {
                    Box(Modifier.fillMaxWidth().height(66.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding())) {
                        review.header()
                    }
                    Text("Ngày cần khôi phục: ${formatRecoveryDate(date)}", color = LocketYellow,
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(frameSize).clip(RoundedCornerShape(48.dp))) { review.frame() }
                if (!review.editingCaption) {
                    review.indicators()
                    Spacer(Modifier.weight(1f))
                    review.controls()
                    Spacer(Modifier.weight(1f))
                    Text("Gửi và khôi phục", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("Ảnh sẽ được gửi cho tất cả bạn bè", color = LocketYellow, fontSize = 14.sp,
                        modifier = Modifier.padding(top = 8.dp))
                    Text("Áp dụng cho ngày hôm qua bị bỏ lỡ.\nKết quả khôi phục do máy chủ xác nhận.",
                        color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                    if (!eligible) Text("Ngày khôi phục không còn phù hợp", color = MaterialTheme.colorScheme.error)
                    failure?.let { com.locket.app.ui.components.FailureDetails(it, color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.height(16.dp))
                } else Spacer(Modifier.weight(1f))
            }
        }
    }
}
