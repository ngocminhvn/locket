package com.locket.app.ui.screens

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.locket.app.model.CaptionOverlays
import java.text.Normalizer
import java.time.LocalDate

internal fun DecorativePreset.overlay() = CaptionOverlays.make(
    "static_content", text, id, colors = colors, textColor = textColor, blur = null,
    icon = emoji.takeIf(String::isNotBlank)?.let { CaptionOverlays.icon("emoji", it) }
)

private enum class PresetCategory(val key: String, val label: String) {
    LOVE("love", "Tình cảm"), LIFE("life", "Đời sống"), GEN_Z("genz", "Gen Z"), MEME("meme", "Meme"),
    SEASON("season", "Lễ hội"), DECOR("decor", "Trang trí"), WORK("work", "Học tập và công việc")
}

private data class CatalogEntry(
    val preset: DecorativePreset,
    val category: PresetCategory,
    val start: LocalDate?,
    val end: LocalDate?
) {
    val searchText = normalizedSearch("${preset.text} ${preset.emoji} ${preset.id} ${category.label}")
}

private val combiningMarks = Regex("\\p{M}+")
private fun normalizedSearch(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        .replace(combiningMarks, "").replace('đ', 'd').replace('_', ' ')

private fun loadCatalog(context: Context): List<CatalogEntry> =
    context.assets.open("caption-presets.tsv").bufferedReader().useLines { lines ->
        lines.map { line ->
            val row = line.split('\t')
            CatalogEntry(
                DecorativePreset("caption:${row[0]}", row[1], row[2], row[3].split(',').filter(String::isNotBlank), row[4]),
                PresetCategory.entries.first { it.key == row[5] },
                row.getOrNull(6)?.let(LocalDate::parse), row.getOrNull(7)?.let(LocalDate::parse)
            )
        }.toList()
    }

@Composable
internal fun CaptionLibrary(account: String, onDismiss: () -> Unit, onSelect: (DecorativePreset) -> Unit) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val catalog by produceState<List<CatalogEntry>?>(null, context) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { loadCatalog(context) }
    }
    val prefs = remember(context) { context.getSharedPreferences("caption_library", Context.MODE_PRIVATE) }
    var favorites by remember(account) { mutableStateOf(prefs.getStringSet("favorites:$account", emptySet()).orEmpty().toSet()) }
    var favoriteOnly by remember { mutableStateOf(false) }
    var category by remember { mutableStateOf<PresetCategory?>(null) }
    var query by remember { mutableStateOf("") }
    val entries = remember(catalog, today, query, category, favoriteOnly, favorites) {
        val search = normalizedSearch(query.trim())
        catalog.orEmpty().filter { entry ->
            (entry.start == null || !today.isBefore(entry.start)) &&
                (entry.end == null || !today.isAfter(entry.end)) &&
                (category == null || entry.category == category) &&
                (!favoriteOnly || entry.preset.id in favorites) &&
                search in entry.searchText
        }.sortedByDescending { it.category == PresetCategory.SEASON }
    }
    CaptionPickerSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            Text("Kho mẫu chú thích", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            LocketInputField(query, { query = it }, label = { Text("Tìm mẫu") })
            Row(verticalAlignment = Alignment.CenterVertically) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { menu = true }) { Text(category?.label ?: "Tất cả danh mục") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        (listOf(null) + PresetCategory.entries).forEach { choice ->
                            DropdownMenuItem(text = { Text(choice?.label ?: "Tất cả danh mục") },
                                onClick = { category = choice; menu = false })
                        }
                    }
                }
                FilterChip(selected = favoriteOnly, onClick = { favoriteOnly = !favoriteOnly }, label = { Text("Yêu thích") })
            }
            LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 16.dp)) {
                if (entries.isEmpty()) item {
                    Text(if (catalog == null) "Đang tải mẫu…" else "Không tìm thấy mẫu", Modifier.padding(vertical = 12.dp))
                }
                items(entries, key = { it.preset.id }) { entry ->
                    val preset = entry.preset
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).padding(vertical = 4.dp)) {
                            val preview = remember(preset) { CaptionOverlays.decode(preset.overlay()) }
                            MomentOverlayPill(preview, preset.text,
                                Modifier.clickable { onSelect(preset) })
                        }
                        val favorite = preset.id in favorites
                        TextButton(onClick = {
                            favorites = if (favorite) favorites - preset.id else favorites + preset.id
                            prefs.edit().putStringSet("favorites:$account", favorites).apply()
                        }) { Text(if (favorite) "Bỏ lưu" else "Lưu") }
                    }
                }
            }
        }
    }
}
