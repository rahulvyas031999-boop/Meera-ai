package com.meraai.app
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedTextField

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private fun shortModelBadge(modelId: String): String {
    val m = modelId.lowercase()
    return when {
        "4-helium" in m -> "4-Helium"
        "helium" in m -> "Helium"
        "hydrogen" in m -> "Hydrogen"
        "3.8-flash-lite-tts" in m -> "3.8 Lite TTS"
        "3.8-flash-tts" in m -> "3.8 HD TTS"
        "3.1-flash-tts" in m -> "3.1 TTS"
        "2.5-flash" in m && "tts" in m -> "2.5 TTS"
        "transcribe-1" in m -> "Transcribe 1"
        "live-1" in m -> "Live 1"
        "3.5-transcribe" in m -> "3.5 Transcribe"
        "3.8-flash" in m -> "3.8 Flash"
        "3.7-flash" in m -> "3.7 Flash"
        "3.5-flash-lite" in m -> "3.5 Lite"
        "3.5-flash" in m -> "3.5 Flash"
        "3.1-flash-lite" in m -> "3.1 Lite"
        "3-flash" in m -> "3 Flash"
        "flash-lite-latest" in m -> "Flash-Lite"
        else -> modelId.removePrefix("gemini-").take(15)
    }
}

@Composable
fun MeeraChatModelBar(ui: UiState, vm: VoiceViewModel) {
    val p = LocalMeeraColors.current
    val ctx = LocalContext.current
    var pickerTab by remember { mutableStateOf<String?>(null) }
    var showContextDialog by remember { mutableStateOf(false) }
    val activeBrief by MeeraWorkingContext.briefFlow.collectAsState()
    LaunchedEffect(Unit) { MeeraWorkingContext.ensureLoaded(ctx) }

    val pillBg = if (p.isDark) Color(0xFF162036) else Color(0xFFF3F6FB)
    val pillBorder = if (p.isDark) Color(0xFF283759) else Color(0xFFDCE5F2)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ModelBarPill(
            prefix = "🧠",
            label = shortModelBadge(ui.chatModel),
            accent = p.accentPrimary,
            bg = pillBg,
            border = pillBorder,
            textColor = p.textPrimary,
            onClick = { pickerTab = "BRAIN" }
        )
        ModelBarPill(
            prefix = "🔊",
            label = shortModelBadge(ui.ttsModel),
            accent = Color(0xFF0EA5E9),
            bg = pillBg,
            border = pillBorder,
            textColor = p.textPrimary,
            onClick = { pickerTab = "TTS" }
        )
        ModelBarPill(
            prefix = "🎙️",
            label = shortModelBadge(ui.sttModel),
            accent = Color(0xFF10B981),
            bg = pillBg,
            border = pillBorder,
            textColor = p.textPrimary,
            onClick = { pickerTab = "STT" }
        )
        ModelBarPill(
            prefix = "📋",
            label = if (activeBrief.isNotBlank()) "संदर्भ • ON" else "संदर्भ",
            accent = if (activeBrief.isNotBlank()) Color(0xFF10B981) else Color(0xFF8B5CF6),
            bg = pillBg,
            border = pillBorder,
            textColor = p.textPrimary,
            onClick = { showContextDialog = true }
        )
    }

    pickerTab?.let { activeTab ->
        MeeraChatModelPickerDialog(
            initialTab = activeTab,
            ui = ui,
            vm = vm,
            onDismiss = { pickerTab = null }
        )
    }

    if (showContextDialog) {
        MeeraChatContextDialog(
            ui = ui,
            onDismiss = { showContextDialog = false }
        )
    }
}

@Composable
private fun MeeraChatContextDialog(
    ui: UiState,
    onDismiss: () -> Unit
) {
    val p = LocalMeeraColors.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val savedBrief by MeeraWorkingContext.briefFlow.collectAsState()
    val updatedAt by MeeraWorkingContext.updatedLabelFlow.collectAsState()
    val autoSync by MeeraWorkingContext.autoSyncFlow.collectAsState()
    val refreshing by MeeraWorkingContext.refreshingFlow.collectAsState()
    var draft by remember(savedBrief) { mutableStateOf(savedBrief) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = p.card,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .border(1.dp, p.cardBorder, RoundedCornerShape(24.dp))
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "📋 Chat + Live साझा संदर्भ",
                            color = p.textPrimary,
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            if (updatedAt.isNotBlank()) "अपडेट: $updatedAt • Yaadein टैब से पूरी तरह अलग"
                            else "चैट व लाइव का साझा प्रोजेक्ट संदर्भ (Yaadein से अलग)",
                            color = p.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(p.textSecondary.copy(alpha = 0.12f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "बंद करें", tint = p.textPrimary, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (p.isDark) Color(0xFF141E33) else Color(0xFFF3F6FB))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("ऑटो संदर्भ सिंक", color = p.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("हर 10 मैसेज पर बैकग्राउंड में प्रोजेक्ट ब्रीफ़ अपडेट", color = p.textSecondary, fontSize = 10.5.sp)
                    }
                    Switch(
                        checked = autoSync,
                        onCheckedChange = { MeeraWorkingContext.setAutoSync(ctx, it) }
                    )
                }

                Spacer(Modifier.height(10.dp))

                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = {
                        Text(
                            "अभी कोई संदर्भ ब्रीफ़ सेव नहीं है। 'रिफ्रेश' दबाएँ या यहाँ अपने प्रोजेक्ट/टॉपिक की मुख्य बातें लिखकर सेव करें…",
                            fontSize = 12.sp
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 230.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(color = p.textPrimary, fontSize = 12.5.sp)
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = p.accentPrimary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = !refreshing) {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        MeeraWorkingContext.refreshNowSync(ctx, ui.chatMessages)
                                    }
                                    Toast.makeText(
                                        ctx,
                                        if (ok) "✅ ताज़ा संदर्भ तैयार हो गया!" else "पर्याप्त चैट नहीं मिली या नेटवर्क व्यस्त है",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                    ) {
                        Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text(
                                if (refreshing) "⏳ रिफ्रेश…" else "🔄 रिफ्रेश",
                                color = p.accentPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Surface(
                        color = Color(0xFF10B981).copy(alpha = 0.16f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                MeeraWorkingContext.saveManualBrief(ctx, draft)
                                Toast.makeText(ctx, "💾 संदर्भ सेव हो गया", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }
                    ) {
                        Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text("💾 सेव करें", color = Color(0xFF10B981), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Surface(
                        color = Color(0xFFEF4444).copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(0.85f)
                            .clickable {
                                MeeraWorkingContext.clearBrief(ctx)
                                draft = ""
                                Toast.makeText(ctx, "🗑️ संदर्भ क्लियर हुआ (Yaadein सुरक्षित)", Toast.LENGTH_SHORT).show()
                            }
                    ) {
                        Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text("🗑️ क्लियर", color = Color(0xFFEF4444), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelBarPill(
    prefix: String,
    label: String,
    accent: Color,
    bg: Color,
    border: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(prefix, fontSize = 12.sp)
        Text(
            label,
            color = textColor,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Icon(
            Icons.Rounded.KeyboardArrowDown,
            contentDescription = "बदलें",
            tint = accent,
            modifier = Modifier.size(15.dp)
        )
    }
}

@Composable
private fun MeeraChatModelPickerDialog(
    initialTab: String,
    ui: UiState,
    vm: VoiceViewModel,
    onDismiss: () -> Unit
) {
    val p = LocalMeeraColors.current
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(initialTab) }

    val brainOptions = remember {
        (Cfg.CHAT_BRAIN_OPTIONS + Cfg.TASK_MODEL_OPTIONS.filter { it.first != "AUTO" })
            .distinctBy { it.first }
    }
    val ttsOptions = remember { Cfg.TTS_ENGINE_OPTIONS }
    val sttOptions = remember { Cfg.STT_ENGINE_OPTIONS }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = p.card,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .border(1.dp, p.cardBorder, RoundedCornerShape(24.dp))
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            "Chat AI Models",
                            color = p.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            "ब्रेन, आवाज़ (TTS) और वॉइस-नोट (STT) 1 टैप में बदलें",
                            color = p.textSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(p.textSecondary.copy(alpha = 0.12f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "बंद करें", tint = p.textPrimary, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.height(12.dp))

                // 3-Tab Segmented Bar: Brain | TTS | STT
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (p.isDark) Color(0xFF10182B) else Color(0xFFEFF3F9))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        "BRAIN" to "🧠 Brain",
                        "TTS" to "🔊 Voice TTS",
                        "STT" to "🎙️ Transcribe"
                    ).forEach { (id, title) ->
                        val active = tab == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) p.card else Color.Transparent)
                                .clickable { tab = id }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                title,
                                color = if (active) p.accentPrimary else p.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                val options = when (tab) {
                    "TTS" -> ttsOptions
                    "STT" -> sttOptions
                    else -> brainOptions
                }
                val selectedId = when (tab) {
                    "TTS" -> ui.ttsModel
                    "STT" -> ui.sttModel
                    else -> ui.chatModel
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    options.forEach { (id, desc) ->
                        val isSelected = id == selectedId
                        Surface(
                            color = if (isSelected) p.accentPrimary.copy(alpha = 0.12f) else if (p.isDark) Color(0xFF141E33) else Color(0xFFF9FAFB),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = if (isSelected) 1.4.dp else 1.dp,
                                    color = if (isSelected) p.accentPrimary else p.cardBorder,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    when (tab) {
                                        "TTS" -> {
                                            vm.setTtsModel(id)
                                            Toast.makeText(ctx, "🔊 TTS मॉडल: ${shortModelBadge(id)}", Toast.LENGTH_SHORT).show()
                                        }
                                        "STT" -> {
                                            vm.setSttModel(id)
                                            Toast.makeText(ctx, "🎙️ Voice Note STT: ${shortModelBadge(id)}", Toast.LENGTH_SHORT).show()
                                        }
                                        else -> {
                                            vm.setChatModel(id)
                                            Toast.makeText(ctx, "🧠 Chat Brain: ${shortModelBadge(id)}", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    onDismiss()
                                }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        desc,
                                        color = p.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        id,
                                        color = p.textSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (isSelected) {
                                    Box(
                                        Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(p.accentPrimary),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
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
