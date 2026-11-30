package com.locket.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.locket.app.api.safeMomentDiagnostic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

private data class UiFailure(val title: String, val message: String)
private val pendingFailures = MutableStateFlow<List<UiFailure>>(emptyList())

/** Only call for an explicit user-visible failure, not background polling or cancellation. */
internal fun reportFailure(message: String, title: String = "Thao tác thất bại") {
    val failure = UiFailure(title, safeMomentDiagnostic(message.ifBlank { "Không có thông tin chi tiết" }))
    pendingFailures.update { rows ->
        if (failure in rows || rows.size >= 5) rows else rows + failure
    }
}

/** Shared inline details, also used by the persistent moment-upload error card. */
@Composable
internal fun FailureDetails(
    message: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.error,
    fontSize: TextUnit = 13.sp
) {
    val detail = remember(message) { safeMomentDiagnostic(message) }
    val context = LocalContext.current
    Column(modifier) {
        SelectionContainer {
            Text(detail, modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)
                .verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
                color = color, fontSize = fontSize)
        }
        TextButton(onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Chi tiết lỗi Locket", detail)
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                clip.description.extras = android.os.PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
            }
            clipboard.setPrimaryClip(clip)
        }, modifier = Modifier.align(Alignment.End)) { Text("Sao chép lỗi") }
    }
}

/** One host for former error toasts. Loading errors remain inline on their own screen. */
@Composable
internal fun FailureHost() {
    val failures by pendingFailures.collectAsState()
    failures.firstOrNull()?.let { failure ->
        val dismiss = { pendingFailures.update { rows -> rows.filterNot { it == failure } } }
        AlertDialog(onDismissRequest = dismiss,
            title = { Text(failure.title) },
            text = { FailureDetails(failure.message) },
            confirmButton = { TextButton(onClick = dismiss) { Text("Đóng") } })
    }
}
