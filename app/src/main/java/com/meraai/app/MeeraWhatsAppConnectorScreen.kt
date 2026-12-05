package com.meraai.app

import android.content.Context
import android.content.Intent
import android.provider.Settings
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private fun isNotificationListenerEnabled(ctx: Context): Boolean {
    return try {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners").orEmpty()
        flat.contains(ctx.packageName)
    } catch (_: Exception) {
        false
    }
}

@Composable
fun MeeraWhatsAppConnectorOverlay(vm: VoiceViewModel) {
    val show by MeeraWhatsAppConnector.showConnectorScreen.collectAsState()
    if (!show) return

    val ctx = LocalContext.current
    val p = LocalMeeraColors.current
    val scope = rememberCoroutineScope()

    val rules by MeeraWhatsAppConnector.rulesFlow.collectAsState()
    val logsCount by MeeraWhatsAppConnector.logsCountFlow.collectAsState()
    val runningRuleId by MeeraWhatsAppConnector.runningRuleIdFlow.collectAsState()

    var refreshTick by remember { mutableIntStateOf(0) }
    var editingRule by remember { mutableStateOf<WhatsAppRule?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var lastRunBanner by remember { mutableStateOf("") }
    var lastRunWasFile by remember { mutableStateOf(false) }
    var previewRule by remember { mutableStateOf<WhatsAppRule?>(null) }

    fun launchRuleExecution(ruleToRun: WhatsAppRule, selectedFiles: List<ScannedWaMedia>?) {
        val countNote = if (selectedFiles != null) " (${selectedFiles.size} चुनी गई फ़ाइलें)" else ""
        lastRunBanner = "⏳ रूल '${ruleToRun.name}' चल रहा है$countNote..."
        lastRunWasFile = false
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                MeeraWhatsAppConnector.executeRule(ctx, ruleToRun, selectedFiles)
            }
            val okFile = res.rawDataForAi.contains("VERIFIED_SUCCESS") && !ruleToRun.outputFormat.equals("SUMMARY", true)
            lastRunBanner = res.spokenReply
            lastRunWasFile = okFile
            Toast.makeText(ctx, res.spokenReply.take(80), Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(show) {
        if (show) {
            MeeraWhatsAppConnector.ensureLoaded(ctx)
            refreshTick++
        }
    }

    val notifOn = remember(refreshTick) { isNotificationListenerEnabled(ctx) }
    val storageOn = remember(refreshTick) { MeeraWhatsAppConnector.hasAllFilesAccess() }
    val pyReady = remember(refreshTick) { MeeraPythonBillBridge.canRunTermuxPython(ctx) }

    Dialog(
        onDismissRequest = { MeeraWhatsAppConnector.closeConnectorScreen() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = p.panel,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                // Top Bar
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.ChatBubble,
                            contentDescription = null,
                            tint = p.accentSuccess,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                "WhatsApp Connector",
                                color = p.textPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "1-Tap Custom Rules • Normal & Archived",
                                color = p.textSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { refreshTick++ }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = p.textSecondary)
                        }
                        IconButton(onClick = { MeeraWhatsAppConnector.closeConnectorScreen() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = p.textPrimary)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Connector Status Card
                Surface(
                    color = p.card,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().border(1.dp, p.cardBorder, RoundedCornerShape(16.dp))
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Notification Index: ${if (notifOn) "ON" else "OFF"} ($logsCount msgs)",
                                color = if (notifOn) p.accentSuccess else Color(0xFFF59E0B),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (!notifOn) {
                                Surface(
                                    color = p.accentPrimary.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.clickable {
                                        try {
                                            ctx.startActivity(
                                                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        } catch (_: Exception) {}
                                    }
                                ) {
                                    Text(
                                        "Enable",
                                        color = p.accentPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "WhatsApp Media Access: ${if (storageOn) "GRANTED" else "NEEDED"}",
                                color = if (storageOn) p.accentSuccess else Color(0xFFEF4444),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (!storageOn) {
                                Surface(
                                    color = p.accentSuccess.copy(alpha = 0.18f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.clickable {
                                        MeeraWhatsAppConnector.openAllFilesPermissionSettings(ctx)
                                    }
                                ) {
                                    Text(
                                        "Allow Folder Access",
                                        color = p.accentSuccess,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Python Batch Engine (50 files): ${if (pyReady) "READY (Termux)" else "SETUP NEEDED"}",
                                color = if (pyReady) p.accentSuccess else Color(0xFFF59E0B),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (!pyReady) {
                                Surface(
                                    color = p.accentPrimary.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.clickable {
                                        MeeraWhatsAppConnector.closeConnectorScreen()
                                        MeeraTermuxEngine.openTerminal(ctx)
                                    }
                                ) {
                                    Text(
                                        "Setup",
                                        color = p.accentPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Live Execution Result Banner
                if (lastRunBanner.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = p.accentPrimary.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().border(1.dp, p.accentPrimary.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(lastRunBanner, color = p.textPrimary, fontSize = 12.sp)
                            if (lastRunWasFile) {
                                Surface(
                                    color = p.accentSuccess.copy(alpha = 0.18f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.clickable {
                                        MeeraWhatsAppConnector.closeConnectorScreen()
                                        MeeraFileVault.openVaultScreen()
                                    }
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.Description, contentDescription = null, tint = p.accentSuccess, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(5.dp))
                                        Text("File Vault खोलें", color = p.accentSuccess, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Rules Header + New Rule Button
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "My Custom Rules (${rules.size})",
                        color = p.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        color = p.accentPrimary,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.clickable {
                            editingRule = null
                            showEditor = true
                        }
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New Rule", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Rules List
                if (rules.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            "कोई कस्टम रूल नहीं है। '+ New Rule' पर टैप करके अपना बिल/रिपोर्ट रूल जोड़ें।",
                            color = p.textSecondary,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(rules, key = { it.id }) { rule ->
                            val isRunning = runningRuleId == rule.id
                            WhatsAppRuleCard(
                                rule = rule,
                                isRunning = isRunning,
                                anyRunning = runningRuleId != null,
                                onRun = {
                                    if (rule.dataScope.equals("TEXT", true)) {
                                        launchRuleExecution(rule, null)
                                    } else {
                                        previewRule = rule
                                    }
                                },
                                onEdit = {
                                    editingRule = rule
                                    showEditor = true
                                },
                                onDelete = {
                                    MeeraWhatsAppConnector.deleteRule(ctx, rule.id)
                                    Toast.makeText(ctx, "रूल डिलीट हो गया", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    previewRule?.let { pRule ->
        WhatsAppFilePreviewDialog(
            ctx = ctx,
            rule = pRule,
            onDismiss = { previewRule = null },
            onConfirmRun = { updatedRule, chosenMedia ->
                previewRule = null
                launchRuleExecution(updatedRule, chosenMedia)
            }
        )
    }

    if (showEditor) {
        WhatsAppRuleEditorDialog(
            initial = editingRule,
            onDismiss = { showEditor = false },
            onSave = { saved ->
                MeeraWhatsAppConnector.saveRule(ctx, saved)
                showEditor = false
                Toast.makeText(ctx, "रूल '${saved.name}' सेव हो गया!", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@Composable
private fun WhatsAppRuleCard(
    rule: WhatsAppRule,
    isRunning: Boolean,
    anyRunning: Boolean,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val p = LocalMeeraColors.current
    val timeFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    Surface(
        color = p.card,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, p.cardBorder, RoundedCornerShape(16.dp))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    rule.name,
                    color = p.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (rule.isArchived) {
                        SmallRuleTag("Archived", Color(0xFFF59E0B))
                    }
                    SmallRuleTag(rule.outputFormat.uppercase(), p.accentPrimary)
                }
            }

            val chatsLabel = if (rule.targetChats.isEmpty()) "All WhatsApp Chats" else rule.targetChats.joinToString(", ")
            Text(
                "Chats: $chatsLabel  •  ${rule.dataScope}  •  ${rule.timeRange}",
                color = p.textSecondary,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (rule.customPrompt.isNotBlank()) {
                Text(
                    rule.customPrompt,
                    color = p.textPrimary.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (rule.lastRunAt > 0L || rule.lastRunStatus.isNotBlank()) {
                val whenStr = if (rule.lastRunAt > 0L) timeFmt.format(Date(rule.lastRunAt)) else ""
                Text(
                    "Last: $whenStr ${if (rule.lastRunStatus.isNotBlank()) "• ${rule.lastRunStatus}" else ""}".trim(),
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(2.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = if (isRunning) p.accentPrimary.copy(alpha = 0.25f) else p.accentSuccess,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.clickable(enabled = !anyRunning) { onRun() }
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isRunning) {
                            CircularProgressIndicator(
                                color = p.accentPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Running...", color = p.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Run (1-Tap)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit", tint = p.accentPrimary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallRuleTag(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.16f),
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun SelectChipRow(
    label: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit
) {
    val p = LocalMeeraColors.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = p.textSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (opt in options) {
                val active = opt.equals(selected, true)
                Surface(
                    color = if (active) p.accentPrimary else p.card,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .border(1.dp, if (active) p.accentPrimary else p.cardBorder, RoundedCornerShape(10.dp))
                        .clickable { onSelect(opt) }
                ) {
                    Text(
                        opt,
                        color = if (active) Color.White else p.textPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun WhatsAppRuleEditorDialog(
    initial: WhatsAppRule?,
    onDismiss: () -> Unit,
    onSave: (WhatsAppRule) -> Unit
) {
    val p = LocalMeeraColors.current
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var chatsText by remember { mutableStateOf(initial?.targetChats?.joinToString(", ") ?: "") }
    var isArchived by remember { mutableStateOf(initial?.isArchived ?: false) }
    var dataScope by remember { mutableStateOf(initial?.dataScope ?: "ALL") }
    var timeRange by remember { mutableStateOf(initial?.timeRange ?: "TODAY") }
    var outputFormat by remember { mutableStateOf(initial?.outputFormat ?: "EXCEL") }
    var customPrompt by remember { mutableStateOf(initial?.customPrompt ?: "") }

    val tfColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = p.textPrimary,
        unfocusedTextColor = p.textPrimary,
        focusedBorderColor = p.accentPrimary,
        unfocusedBorderColor = p.cardBorder,
        focusedLabelColor = p.accentPrimary,
        unfocusedLabelColor = p.textSecondary
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = p.panel,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth().padding(14.dp).border(1.dp, p.cardBorder, RoundedCornerShape(20.dp))
        ) {
            Column(
                Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    if (initial == null) "New WhatsApp Custom Rule" else "Edit Custom Rule",
                    color = p.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Rule Name (जैसे: RFD Daily Billing)") },
                    singleLine = true,
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = chatsText,
                    onValueChange = { chatsText = it },
                    label = { Text("Target Groups / Chats (comma से अलग करें, खाली = All)") },
                    singleLine = true,
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Archived Chat है?", color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("Archived ग्रुप के नोटिफ़िकेशन बंद होते हैं", color = p.textSecondary, fontSize = 11.sp)
                    }
                    Switch(checked = isArchived, onCheckedChange = { isArchived = it })
                }

                SelectChipRow("Data Scope", listOf("ALL", "PDF", "IMAGE", "WORD", "TEXT"), dataScope) { dataScope = it }
                SelectChipRow("Time Range", listOf("TODAY", "YESTERDAY", "LAST_7_DAYS", "ALL_RECENT"), timeRange) { timeRange = it }
                SelectChipRow("Output Format", listOf("EXCEL", "PDF", "WORD", "SUMMARY"), outputFormat) { outputFormat = it }

                OutlinedTextField(
                    value = customPrompt,
                    onValueChange = { customPrompt = it },
                    label = { Text("Custom Rule / Columns (यहाँ पेस्ट करें)") },
                    placeholder = {
                        Text(
                            "जैसे: Bill No, Date, Prepared By, Party Name, Quality, Rolls, Weight (0.00), Grand Total + SUM फ़ॉर्मूला।",
                            color = p.textSecondary,
                            fontSize = 12.sp
                        )
                    },
                    minLines = 4,
                    maxLines = 7,
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = p.card,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable { onDismiss() }
                    ) {
                        Text("Cancel", color = p.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        color = p.accentPrimary,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable {
                            val cleanName = name.trim().ifBlank { "WhatsApp Rule" }
                            val chats = chatsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                            val finalPrompt = customPrompt.trim().ifBlank {
                                "Extract Bill No, Date, Prepared By, Party Name, Quality, Rolls, Weight (0.00), and Grand Total."
                            }
                            onSave(
                                WhatsAppRule(
                                    id = initial?.id ?: UUID.randomUUID().toString().take(8),
                                    name = cleanName,
                                    targetChats = chats,
                                    isArchived = isArchived,
                                    dataScope = dataScope,
                                    timeRange = timeRange,
                                    customPrompt = finalPrompt,
                                    outputFormat = outputFormat,
                                    lastRunAt = initial?.lastRunAt ?: 0L,
                                    lastRunStatus = initial?.lastRunStatus ?: ""
                                )
                            )
                        }
                    ) {
                        Text("Save Rule", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun WhatsAppFilePreviewDialog(
    ctx: Context,
    rule: WhatsAppRule,
    onDismiss: () -> Unit,
    onConfirmRun: (WhatsAppRule, List<ScannedWaMedia>) -> Unit
) {
    val p = LocalMeeraColors.current
    val timeFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    var activeRange by remember(rule.id) { mutableStateOf(rule.timeRange) }
    var scannedFiles by remember(rule.id) { mutableStateOf<List<ScannedWaMedia>>(emptyList()) }
    var matchedLogsCount by remember(rule.id) { mutableIntStateOf(0) }
    var scanning by remember(rule.id) { mutableStateOf(true) }
    val checkedMap = remember(rule.id) { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(rule.id, activeRange) {
        scanning = true
        val (files, logsCnt) = withContext(Dispatchers.IO) {
            val f = MeeraWhatsAppConnector.scanWhatsAppMedia(rule.dataScope, activeRange, 100)
            val l = MeeraWhatsAppConnector.getMatchingLogs(ctx, rule.targetChats, activeRange).size
            f to l
        }
        scannedFiles = files
        matchedLogsCount = logsCnt
        checkedMap.clear()
        files.take(50).forEach { checkedMap[it.path] = true }
        scanning = false
    }

    val selectedList = scannedFiles.filter { checkedMap[it.path] == true }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = p.panel,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .border(1.dp, p.cardBorder, RoundedCornerShape(20.dp))
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Select WhatsApp Files",
                            color = p.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "${rule.name} • ${rule.outputFormat} • $matchedLogsCount msgs",
                            color = p.textSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = p.textSecondary)
                    }
                }

                SelectChipRow(
                    label = "Time Range (Files & Private Folder)",
                    options = listOf("TODAY", "YESTERDAY", "LAST_7_DAYS", "ALL_RECENT"),
                    selected = activeRange
                ) { activeRange = it }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Found: ${scannedFiles.size} • Selected: ${selectedList.size} (Max 50)",
                        color = p.accentSuccess,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Select All",
                            color = p.accentPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                checkedMap.clear()
                                scannedFiles.take(50).forEach { checkedMap[it.path] = true }
                            }
                        )
                        Text(
                            "Clear",
                            color = p.textSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { checkedMap.clear() }
                        )
                    }
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 340.dp)
                ) {
                    when {
                        scanning -> {
                            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = p.accentPrimary, strokeWidth = 2.5.dp)
                            }
                        }
                        scannedFiles.isEmpty() -> {
                            Box(Modifier.fillMaxWidth().height(120.dp).padding(8.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    "इस टाइम रेंज ($activeRange) में WhatsApp Documents / Private फ़ोल्डर में कोई बिल फ़ाइल नहीं मिली। ऊपर से TODAY या LAST_7_DAYS चुनें, या पहले WhatsApp में बिल PDF डाउनलोड करें।",
                                    color = p.textSecondary,
                                    fontSize = 12.5.sp
                                )
                            }
                        }
                        else -> {
                            LazyColumn(
                                Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(scannedFiles, key = { it.path }) { item ->
                                    val isChecked = checkedMap[item.path] == true
                                    val isPrivate = item.sourceDir.equals("Private", true)
                                    val sizeKb = (item.sizeBytes / 1024L).coerceAtLeast(1L)
                                    Surface(
                                        color = if (isChecked) p.accentPrimary.copy(alpha = 0.08f) else p.card,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .border(
                                                1.dp,
                                                if (isChecked) p.accentPrimary.copy(alpha = 0.5f) else p.cardBorder,
                                                RoundedCornerShape(12.dp)
                                            )
                                            .clickable { checkedMap[item.path] = !isChecked }
                                    ) {
                                        Row(
                                            Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Checkbox(
                                                checked = isChecked,
                                                onCheckedChange = { checkedMap[item.path] = it },
                                                colors = CheckboxDefaults.colors(
                                                    checkedColor = p.accentPrimary,
                                                    uncheckedColor = p.textSecondary
                                                )
                                            )
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    item.name,
                                                    color = p.textPrimary,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Spacer(Modifier.height(2.dp))
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    SmallRuleTag(item.kind, p.accentPrimary)
                                                    if (isPrivate) {
                                                        SmallRuleTag("Private", Color(0xFFF59E0B))
                                                    }
                                                    Text(
                                                        "${sizeKb} KB • ${timeFmt.format(Date(item.lastModified))}",
                                                        color = p.textSecondary,
                                                        fontSize = 10.5.sp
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

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = p.card,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable { onDismiss() }
                    ) {
                        Text(
                            "Cancel",
                            color = p.textSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    val canRun = selectedList.isNotEmpty() || matchedLogsCount > 0
                    Surface(
                        color = if (canRun) p.accentSuccess else p.cardBorder,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable(enabled = canRun) {
                            onConfirmRun(rule.copy(timeRange = activeRange), selectedList)
                        }
                    ) {
                        Text(
                            "Run (${selectedList.size} Files)",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                        )
                    }
                }
            }
        }
    }
}
