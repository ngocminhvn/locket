package com.locket.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.locket.app.ui.LocketViewModel
import com.locket.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun formatRecoveryDate(date: Int): String = "%02d/%02d/%04d".format(date % 100, date / 100 % 100, date / 10000)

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
    var photo by remember(user.uid) { mutableStateOf<Bitmap?>(null) }
    var busy by remember(user.uid) { mutableStateOf(false) }
    var error by remember(user.uid) { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && selectedDate != null && !busy) {
            busy = true
            scope.launch {
                try {
                    photo = withContext(Dispatchers.IO) {
                        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                        check(options.outWidth > 0 && options.outHeight > 0) { "Ảnh không hợp lệ" }
                        var sample = 1
                        while (maxOf(options.outWidth, options.outHeight) / sample > 2048) sample *= 2
                        context.contentResolver.openInputStream(uri)?.use {
                            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                        } ?: error("Không đọc được ảnh")
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "Không đọc được ảnh" }
                finally { busy = false }
            }
        }
    }
    ProfileSettingsRow(
        icon = { Icon(Icons.Default.LocalFireDepartment, null, tint = LocketYellow) },
        title = "Khôi phục chuỗi",
        subtitle = when {
            candidate != null -> formatRecoveryDate(candidate)
            loading || (!historyReady && historyError == null) -> "Đang kiểm tra..."
            historyError != null -> "Không tải được lịch sử"
            else -> "Không có chuỗi cần khôi phục"
        },
        trailing = { Icon(Icons.Default.ChevronRight, null, tint = LocketTextDim) },
        enabled = !busy && (candidate != null || historyError != null),
        onClick = {
            if (candidate != null) { selectedDate = candidate; photo = null; error = null }
            else if (historyError != null) viewModel.loadOwnHistory(verifyRecent = true)
        }
    )
    selectedDate?.let { date ->
        AlertDialog(onDismissRequest = { if (!busy) { selectedDate = null; photo = null } },
            containerColor = LocketModalBg,
            title = { Text("Khôi phục chuỗi") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Ngày bị mất: ${formatRecoveryDate(date)}")
                    Text("Chọn ảnh từ thư viện để đăng cho tất cả bạn bè và yêu cầu khôi phục ngày này.")
                    photo?.let { bitmap ->
                        Image(bitmap.asImageBitmap(), "Ảnh sẽ gửi", Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Fit)
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { com.locket.app.ui.components.FailureDetails(it, color = MaterialTheme.colorScheme.error) }
                    if (photo != null) TextButton(enabled = !busy, onClick = { picker.launch("image/*") }) { Text("Chọn ảnh khác") }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && candidate == date, onClick = {
                    val bitmap = photo
                    if (bitmap == null) picker.launch("image/*")
                    else {
                        busy = true
                        scope.launch {
                            try {
                                check(viewModel.enqueueMoment(bitmap, "", emptyList(), null, null, restoreDate = date)) { "Không thể thêm vào hàng đợi" }
                                selectedDate = null
                                photo = null
                                Toast.makeText(context, "Đã thêm yêu cầu khôi phục vào hàng đợi", Toast.LENGTH_SHORT).show()
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) { error = e.message ?: "Không gửi được yêu cầu" }
                            finally { busy = false }
                        }
                    }
                }) { Text(if (photo == null) "Chọn ảnh" else "Gửi và khôi phục", color = LocketYellow) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { selectedDate = null; photo = null }) { Text("Hủy") } }
        )
    }
}
