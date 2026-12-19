package com.meraai.app

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun MeeraFileVaultOverlay(vm: VoiceViewModel) {
    val isOpen by MeeraFileVault.vaultScreenOpenFlow.collectAsState()
    if (!isOpen) return

    val ctx = LocalContext.current
    val p = LocalMeeraColors.current
    val files by MeeraFileVault.filesFlow.collectAsState()
    val activeFile by MeeraFileVault.activeFileFlow.collectAsState()

    var selectedFilter by remember { mutableStateOf("ALL") }
    var studioPrompt by remember { mutableStateOf("") }

    LaunchedEffect(isOpen) {
        MeeraFileVault.ensureLoaded(ctx)
    }

    val attachLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.onSharedUrisReceived(uris)
    }

    val filtered = remember(files, selectedFilter) {
        if (selectedFilter == "ALL") files else files.filter { it.kind == selectedFilter }
    }

    val canvasBg = if (p.isDark) p.bg else Color(0xFFF7F7F5)
    val cardBg = if (p.isDark) Color(0xFF151F33) else Color(0xFFFFFFFF)
    val subtleSurface = if (p.isDark) Color(0xFF1A253D) else Color(0xFFF1F2F4)
    val hairline = if (p.isDark) Color(0xFF26334F) else Color(0xFFE6E7EB)
    val chipActiveBg = if (p.isDark) Color(0xFFF8FAFC) else Color(0xFF1F2937)
    val chipActiveText = if (p.isDark) Color(0xFF0F172A) else Color(0xFFFFFFFF)

    Dialog(
        onDismissRequest = { MeeraFileVault.closeVaultScreen() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = canvasBg,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                // Claude-style clean header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Files & AI Studio",
                            color = p.textPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "${files.size} फ़ाइलें सेव हैं • 3-Speed AI File Studio",
                            color = p.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = subtleSurface,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .border(1.dp, hairline, RoundedCornerShape(14.dp))
                                .clickable { attachLauncher.launch(arrayOf("*/*")) }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.AttachFile, contentDescription = "अटैच", tint = p.textPrimary, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Attach", color = p.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(subtleSurface)
                                .border(1.dp, hairline, CircleShape)
                                .clickable { MeeraFileVault.closeVaultScreen() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "बंद करें", tint = p.textPrimary, modifier = Modifier.size(17.dp))
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Clean Minimal AI File Studio Bar
                Surface(
                    color = cardBg,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, hairline, RoundedCornerShape(18.dp))
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "नई फ़ाइल बनाएँ",
                            color = p.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = studioPrompt,
                            onValueChange = { studioPrompt = it },
                            placeholder = { Text("जैसे: Monthly expense sheet with GST & Total...", fontSize = 12.5.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val btnSpecs = listOf(
                                Triple("EXCEL", "+ Excel", if (p.isDark) Color(0xFF133827) to Color(0xFF4ADE80) else Color(0xFFDCFCE7) to Color(0xFF15803D)),
                                Triple("PDF", "+ PDF", if (p.isDark) Color(0xFF3E191D) to Color(0xFFF87171) else Color(0xFFFEE2E2) to Color(0xFFB91C1C)),
                                Triple("WORD", "+ Word", if (p.isDark) Color(0xFF162C4E) to Color(0xFF60A5FA) else Color(0xFFDBEAFE) to Color(0xFF1D4ED8))
                            )
                            btnSpecs.forEach { (fmt, label, colors) ->
                                Surface(
                                    color = colors.first,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            val q = studioPrompt.trim()
                                            if (q.isBlank()) {
                                                Toast.makeText(ctx, "पहले ऊपर फ़ाइल का विवरण लिखें", Toast.LENGTH_SHORT).show()
                                            } else {
                                                studioPrompt = ""
                                                MeeraFileVault.closeVaultScreen()
                                                vm.sendTextQuery("AI File Studio से $fmt फ़ाइल बनाओ: $q", speakAloud = true)
                                            }
                                        }
                                ) {
                                    Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                        Text(label, color = colors.second, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Minimalist Slate Filter Pills
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("ALL", "EXCEL", "IMAGE", "PDF", "WORD").forEach { kind ->
                        val sel = selectedFilter == kind
                        Surface(
                            color = if (sel) chipActiveBg else cardBg,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .border(1.dp, if (sel) chipActiveBg else hairline, RoundedCornerShape(14.dp))
                                .clickable { selectedFilter = kind }
                        ) {
                            Text(
                                kind,
                                color = if (sel) chipActiveText else p.textSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                if (filtered.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "इस कैटेगरी में अभी कोई फ़ाइल नहीं है।\nऊपर Attach दबाएँ या किसी ऐप से Share to Meera AI करें।",
                            color = p.textSecondary,
                            fontSize = 13.5.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filtered, key = { it.id }) { item ->
                            val isActive = activeFile?.id == item.id
                            val badgeBg = when (item.kind) {
                                "EXCEL" -> if (p.isDark) Color(0xFF133827) else Color(0xFFDCFCE7)
                                "PDF" -> if (p.isDark) Color(0xFF3E191D) else Color(0xFFFEE2E2)
                                "IMAGE" -> if (p.isDark) Color(0xFF2A2145) else Color(0xFFEDE9FE)
                                else -> if (p.isDark) Color(0xFF162C4E) else Color(0xFFDBEAFE)
                            }
                            val badgeTint = when (item.kind) {
                                "EXCEL" -> if (p.isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
                                "PDF" -> if (p.isDark) Color(0xFFF87171) else Color(0xFFB91C1C)
                                "IMAGE" -> if (p.isDark) Color(0xFFA78BFA) else Color(0xFF6D28D9)
                                else -> if (p.isDark) Color(0xFF60A5FA) else Color(0xFF1D4ED8)
                            }
                            val prettyTitle = remember(item.name) {
                                val base = item.name.substringBeforeLast('.')
                                    .replace(Regex("_\\d{8}_\\d{6}$"), "")
                                    .replace('_', ' ')
                                    .replace('-', ' ')
                                    .trim()
                                    .ifBlank { item.name }
                                base.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                            }
                            val ext = item.name.substringAfterLast('.', "").uppercase()
                            val kb = (item.sizeBytes / 1024).coerceAtLeast(1)
                            val typeLabel = when (item.kind) {
                                "EXCEL" -> "Spreadsheet · ${ext.ifBlank { "XLSX" }}"
                                "PDF" -> "Document · PDF"
                                "IMAGE" -> "Image · ${ext.ifBlank { "JPG" }}"
                                else -> "Document · ${ext.ifBlank { "DOCX" }}"
                            }

                            Surface(
                                color = cardBg,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        width = if (isActive) 1.2.dp else 1.dp,
                                        color = if (isActive) badgeTint.copy(alpha = 0.55f) else hairline,
                                        shape = RoundedCornerShape(18.dp)
                                    )
                            ) {
                                Column {
                                    // Main Claude-style tappable card row (1-tap Open + right Share ↑)
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (!MeeraFileVault.openInExternalApp(ctx, item)) {
                                                    Toast.makeText(ctx, "इस फ़ाइल को खोलने वाला ऐप नहीं मिला", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Box(
                                            Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(badgeBg),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (item.kind == "IMAGE") {
                                                Icon(Icons.Rounded.Image, contentDescription = null, tint = badgeTint, modifier = Modifier.size(20.dp))
                                            } else {
                                                Canvas(Modifier.size(19.dp)) {
                                                    val sw = 1.6.dp.toPx()
                                                    val stroke = Stroke(width = sw, cap = StrokeCap.Round)
                                                    drawRoundRect(
                                                        color = badgeTint,
                                                        topLeft = Offset(sw, sw),
                                                        size = Size(size.width - sw * 2, size.height - sw * 2),
                                                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                                                        style = stroke
                                                    )
                                                    if (item.kind == "EXCEL") {
                                                        drawLine(badgeTint, Offset(sw, size.height * 0.42f), Offset(size.width - sw, size.height * 0.42f), sw)
                                                        drawLine(badgeTint, Offset(sw, size.height * 0.70f), Offset(size.width - sw, size.height * 0.70f), sw)
                                                        drawLine(badgeTint, Offset(size.width * 0.44f, size.height * 0.42f), Offset(size.width * 0.44f, size.height - sw), sw)
                                                    } else {
                                                        drawLine(badgeTint, Offset(size.width * 0.28f, size.height * 0.36f), Offset(size.width * 0.72f, size.height * 0.36f), sw, StrokeCap.Round)
                                                        drawLine(badgeTint, Offset(size.width * 0.28f, size.height * 0.56f), Offset(size.width * 0.72f, size.height * 0.56f), sw, StrokeCap.Round)
                                                        drawLine(badgeTint, Offset(size.width * 0.28f, size.height * 0.74f), Offset(size.width * 0.56f, size.height * 0.74f), sw, StrokeCap.Round)
                                                    }
                                                }
                                            }
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(
                                                    prettyTitle,
                                                    color = p.textPrimary,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (isActive) {
                                                    Box(
                                                        Modifier
                                                            .size(7.dp)
                                                            .clip(CircleShape)
                                                            .background(badgeTint)
                                                    )
                                                }
                                            }
                                            Text(
                                                "$typeLabel · $kb KB · ${item.timeLabel}",
                                                color = p.textSecondary,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val previewLine = item.extractedPreview.trim()
                                            if (previewLine.isNotBlank()) {
                                                Text(
                                                    previewLine,
                                                    color = p.textSecondary.copy(alpha = 0.82f),
                                                    fontSize = 10.5.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Box(
                                            Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .clickable { MeeraFileVault.shareExternally(ctx, item) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Canvas(Modifier.size(18.dp)) {
                                                val sw = 1.6.dp.toPx()
                                                val ic = p.textPrimary.copy(alpha = 0.78f)
                                                val cx = size.width / 2f
                                                drawLine(ic, Offset(cx, size.height * 0.14f), Offset(cx, size.height * 0.64f), sw, StrokeCap.Round)
                                                drawLine(ic, Offset(cx - size.width * 0.22f, size.height * 0.34f), Offset(cx, size.height * 0.14f), sw, StrokeCap.Round)
                                                drawLine(ic, Offset(cx + size.width * 0.22f, size.height * 0.34f), Offset(cx, size.height * 0.14f), sw, StrokeCap.Round)
                                                drawLine(ic, Offset(size.width * 0.16f, size.height * 0.60f), Offset(size.width * 0.16f, size.height * 0.86f), sw, StrokeCap.Round)
                                                drawLine(ic, Offset(size.width * 0.84f, size.height * 0.60f), Offset(size.width * 0.84f, size.height * 0.86f), sw, StrokeCap.Round)
                                                drawLine(ic, Offset(size.width * 0.16f, size.height * 0.86f), Offset(size.width * 0.84f, size.height * 0.86f), sw, StrokeCap.Round)
                                            }
                                        }
                                    }

                                    HorizontalDivider(color = hairline.copy(alpha = 0.65f), thickness = 0.7.dp)

                                    // Quiet minimal footer strip (no cluttered colored boxes)
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        Text(
                                            if (isActive) "● Active" else "Set Active",
                                            color = if (isActive) badgeTint else p.textSecondary,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                            modifier = Modifier.clickable {
                                                MeeraFileVault.selectActiveFile(item)
                                                Toast.makeText(ctx, "एक्टिव फ़ाइल: $prettyTitle", Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                        Text(
                                            "AI से पूछें",
                                            color = p.textSecondary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.clickable {
                                                MeeraFileVault.selectActiveFile(item)
                                                MeeraFileVault.closeVaultScreen()
                                                vm.sendTextQuery("इस फ़ाइल '${item.name}' को ध्यान से पढ़कर संक्षेप में समझाओ", speakAloud = true)
                                            }
                                        )
                                        val canUndo = remember(item.id, item.timestamp) { MeeraFileVault.hasUndoBackup(ctx, item.id) }
                                        if (canUndo) {
                                            Text(
                                                "↩️ Undo",
                                                color = if (p.isDark) Color(0xFFFBBF24) else Color(0xFFB45309),
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.clickable {
                                                    val restored = MeeraFileVault.undoLastEdit(ctx, item.id)
                                                    if (restored != null) {
                                                        Toast.makeText(ctx, "↩️ '${restored.name}' का पिछला वर्ज़न वापस आ गया!", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(ctx, "पिछला बैकअप उपलब्ध नहीं है", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            )
                                        }
                                        Spacer(Modifier.weight(1f))
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "हटाएँ",
                                            tint = p.textSecondary.copy(alpha = 0.75f),
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clickable {
                                                    MeeraFileVault.deleteFile(ctx, item.id)
                                                    Toast.makeText(ctx, "फ़ाइल हटाई गई", Toast.LENGTH_SHORT).show()
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
