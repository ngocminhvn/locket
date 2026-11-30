package com.locket.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.locket.app.api.safeMomentDiagnostic
import com.locket.app.ui.theme.LocketYellow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

private data class UiFailure(val title: String, val message: String, val retry: (() -> Unit)?)
private val pendingFailures = MutableStateFlow<List<UiFailure>>(emptyList())

internal fun reportFailure(message: String, title: String = "Thao tác thất bại", onRetry: (() -> Unit)? = null) {
    val failure = UiFailure(title, safeMomentDiagnostic(message.ifBlank { "Không có thông tin chi tiết" }), onRetry)
    pendingFailures.update { rows ->
        if (rows.any { it.title == failure.title && it.message == failure.message } || rows.size >= 5) rows else rows + failure
    }
}

internal fun clearReportedFailures() { pendingFailures.value = emptyList() }

private fun copyFailure(context: Context, detail: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("Chi tiết lỗi Locket", safeMomentDiagnostic(detail))
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = android.os.PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }
    clipboard.setPrimaryClip(clip)
}

@Composable
internal fun FailureDetails(
    message: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.error,
    fontSize: TextUnit = 13.sp,
    onRetry: (() -> Unit)? = null
) {
    val detail = remember(message) { safeMomentDiagnostic(message) }
    val context = LocalContext.current
    Column(modifier) {
        SelectionContainer {
            Text(detail, modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp)
                .verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
                color = color, fontSize = fontSize)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onRetry != null) TextButton(onClick = onRetry, modifier = Modifier.weight(1f)) { Text("Thử lại") }
            else Spacer(Modifier.weight(1f))
            TextButton(onClick = { copyFailure(context, detail) }, modifier = Modifier.weight(1f)) { Text("Copy mã lỗi") }
        }
    }
}

/** Non-modal heads-up card; the full redacted diagnostic is copied even when collapsed. */
@Composable
internal fun FailureBanner(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onRetry: (() -> Unit)? = null,
    warning: String? = null,
    retryLabel: String = "Thử lại",
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val detail = remember(message) { safeMomentDiagnostic(message) }
    var expanded by remember(title, message) { mutableStateOf(false) }
    Surface(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = .98f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .35f)),
        shadowElevation = 8.dp) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, "Đóng thông báo lỗi", modifier = Modifier.size(18.dp))
                }
            }
            if (expanded) {
                SelectionContainer {
                    Text(detail, modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState()), fontSize = 12.sp)
                }
            } else {
                Text(detail, modifier = Modifier.fillMaxWidth().clickable { expanded = true },
                    fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (warning != null) Text(warning, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (expanded) TextButton(onClick = { expanded = false }) { Text("Thu gọn", fontSize = 12.sp) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onRetry?.invoke() }, enabled = onRetry != null, modifier = Modifier.weight(1f)) {
                    Text(retryLabel, color = if (onRetry != null) LocketYellow else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f))
                }
                TextButton(onClick = { copyFailure(context, detail) }, modifier = Modifier.weight(1f)) {
                    Text("Copy mã lỗi", color = LocketYellow)
                }
            }
        }
    }
}

@Composable
internal fun FailureHost() {
    val failures by pendingFailures.collectAsState()
    failures.firstOrNull()?.let { failure ->
        val dismiss: () -> Unit = { pendingFailures.update { rows -> rows.filterNot { it === failure } } }
        Popup(alignment = Alignment.TopCenter, onDismissRequest = dismiss,
            properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
            FailureBanner(title = failure.title, message = failure.message, onDismiss = dismiss,
                onRetry = failure.retry?.let { retry -> { dismiss(); retry() } },
                modifier = Modifier.statusBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp))
        }
    }
}
