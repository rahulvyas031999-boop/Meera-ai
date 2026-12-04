package com.meraai.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun PremiumGitHubTokenVaultDialog(
    ctx: Context,
    hasSavedToken: Boolean,
    isForPrivateDownload: Boolean,
    onSaveAndDownload: (String, Boolean) -> Unit,
    onSaveOnly: (String) -> Unit,
    onDeleteToken: () -> Unit,
    onDismiss: () -> Unit
) {
    val p = LocalMeeraColors.current
    val initialToken = remember(hasSavedToken) {
        if (hasSavedToken) (MeeraTokenVault.getToken(ctx) ?: "") else ""
    }
    var token by remember { mutableStateOf(initialToken) }
    var visible by remember { mutableStateOf(false) }
    var saveEncrypted by remember { mutableStateOf(true) }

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
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .border(1.dp, p.cardBorder, RoundedCornerShape(22.dp))
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = p.accentPrimary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("GitHub Token Vault", color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text("AES-256 Android Keystore", color = p.accentSuccess, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (hasSavedToken) {
                        Surface(color = p.accentSuccess.copy(alpha = 0.16f), shape = RoundedCornerShape(8.dp)) {
                            Text("Saved", color = p.accentSuccess, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }

                Text(
                    if (isForPrivateDownload) "Private repository export ke liye apna GitHub Personal Access Token daalein."
                    else "Aapka GitHub Token encrypted roop mein surakshit hai. Show दबाकर देख सकते हैं या नया टोकन अपडेट कर सकते हैं।",
                    color = p.textSecondary,
                    fontSize = 12.5.sp
                )

                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    singleLine = true,
                    label = { Text("GitHub Token (ghp_...)") },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    colors = tfColors,
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (token.isNotBlank()) {
                                IconButton(
                                    onClick = {
                                        val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cb.setPrimaryClip(ClipData.newPlainText("github_token", token.trim()))
                                        Toast.makeText(ctx, "Token copied!", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", tint = p.textSecondary, modifier = Modifier.size(16.dp))
                                }
                            }
                            Surface(
                                color = p.accentPrimary.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .clickable { visible = !visible }
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = null,
                                        tint = p.accentPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (visible) "Hide" else "Show", color = p.accentPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { saveEncrypted = !saveEncrypted },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = saveEncrypted,
                        onCheckedChange = { saveEncrypted = it },
                        colors = CheckboxDefaults.colors(checkedColor = p.accentPrimary, uncheckedColor = p.textSecondary)
                    )
                    Text("Token ko encrypted save karein (Android Keystore)", color = p.textPrimary, fontSize = 12.5.sp)
                }

                if (hasSavedToken) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onDeleteToken() }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Remove Saved Encrypted Token", color = Color(0xFFEF4444), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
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
                        Text("Cancel", color = p.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    val canSave = token.trim().isNotEmpty()
                    Surface(
                        color = if (canSave) p.accentPrimary else p.cardBorder,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable(enabled = canSave) {
                            val clean = token.trim()
                            if (isForPrivateDownload) onSaveAndDownload(clean, saveEncrypted) else onSaveOnly(clean)
                        }
                    ) {
                        Text(
                            if (isForPrivateDownload) "Save & Export" else "Encrypted Save",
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

@Composable
fun MultiApiKeyVaultDialog(
    ctx: Context,
    onSaved: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val p = LocalMeeraColors.current
    val prefs = remember { Prefs(ctx) }

    val slots = remember {
        mutableStateListOf<Prefs.ApiKeySlot>().apply {
            val loaded = prefs.getApiKeySlots()
            if (loaded.isEmpty()) add(Prefs.ApiKeySlot(1, "API Key 1", "", true))
            else addAll(loaded)
        }
    }
    var voiceSlotId by remember { mutableIntStateOf(prefs.voiceApiKeySlotId.coerceAtLeast(1)) }
    val taskSlotIds = remember {
        mutableStateListOf<Int>().apply { addAll(prefs.getTaskApiKeySlotIds()) }
    }
    val visibleMap = remember { mutableStateMapOf<Int, Boolean>() }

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
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .border(1.dp, p.cardBorder, RoundedCornerShape(22.dp))
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Header + Add Key Button
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Key, contentDescription = null, tint = p.accentPrimary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Gemini API Key Vault", color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text("Manual Role Routing • Shared Brain", color = p.textSecondary, fontSize = 11.sp)
                        }
                    }
                    Surface(
                        color = p.accentPrimary,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable {
                            val nextId = (slots.maxOfOrNull { it.id } ?: 0) + 1
                            slots.add(Prefs.ApiKeySlot(nextId, "API Key $nextId", "", true))
                        }
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Add Key", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Scrollable Keys List
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    slots.forEachIndexed { idx, slot ->
                        val isVisible = visibleMap[slot.id] == true
                        val isVoice = voiceSlotId == slot.id
                        val isTask = slot.id in taskSlotIds

                        Surface(
                            color = p.card,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    1.dp,
                                    if (isVoice) p.accentPrimary.copy(alpha = 0.7f) else p.cardBorder,
                                    RoundedCornerShape(14.dp)
                                )
                        ) {
                            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "API Key ${idx + 1}",
                                        color = p.textPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Switch(
                                            checked = slot.enabled,
                                            onCheckedChange = { on -> slots[idx] = slot.copy(enabled = on) }
                                        )
                                        if (slots.size > 1) {
                                            IconButton(
                                                onClick = {
                                                    val removedId = slot.id
                                                    slots.removeAt(idx)
                                                    taskSlotIds.remove(removedId)
                                                    if (voiceSlotId == removedId) {
                                                        voiceSlotId = slots.firstOrNull()?.id ?: 1
                                                    }
                                                },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = slot.key,
                                    onValueChange = { v -> slots[idx] = slot.copy(key = v) },
                                    singleLine = true,
                                    label = { Text("Paste Gemini API Key") },
                                    visualTransformation = if (isVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    colors = tfColors,
                                    trailingIcon = {
                                        Surface(
                                            color = p.accentPrimary.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .padding(end = 6.dp)
                                                .clickable { visibleMap[slot.id] = !isVisible }
                                        ) {
                                            Row(
                                                Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    if (isVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                    contentDescription = null,
                                                    tint = p.accentPrimary,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                Text(if (isVisible) "Hide" else "Show", color = p.accentPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                // Manual Role Pills (Voice vs Tasks)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Surface(
                                        color = if (isVoice) p.accentPrimary else p.panel,
                                        shape = RoundedCornerShape(9.dp),
                                        modifier = Modifier
                                            .border(1.dp, if (isVoice) p.accentPrimary else p.cardBorder, RoundedCornerShape(9.dp))
                                            .clickable {
                                                voiceSlotId = slot.id
                                                if (!slot.enabled) slots[idx] = slot.copy(enabled = true)
                                            }
                                    ) {
                                        Text(
                                            if (isVoice) "🎙️ Voice / Live (Active)" else "🎙️ Set Voice",
                                            color = if (isVoice) Color.White else p.textSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                        )
                                    }

                                    Surface(
                                        color = if (isTask) p.accentSuccess else p.panel,
                                        shape = RoundedCornerShape(9.dp),
                                        modifier = Modifier
                                            .border(1.dp, if (isTask) p.accentSuccess else p.cardBorder, RoundedCornerShape(9.dp))
                                            .clickable {
                                                if (isTask) taskSlotIds.remove(slot.id)
                                                else {
                                                    taskSlotIds.add(slot.id)
                                                    if (!slot.enabled) slots[idx] = slot.copy(enabled = true)
                                                }
                                            }
                                    ) {
                                        Text(
                                            if (isTask) "⚡ Tasks / Workers (ON)" else "⚡ Use for Tasks",
                                            color = if (isTask) Color.White else p.textSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Routing Summary
                val validCount = slots.count { it.key.trim().isNotEmpty() }
                val voiceIdx = slots.indexOfFirst { it.id == voiceSlotId }.let { if (it >= 0) it + 1 else 1 }
                val taskNums = slots.mapIndexedNotNull { i, s -> if (s.id in taskSlotIds) "Key ${i + 1}" else null }
                val routeText = if (taskNums.isEmpty()) {
                    "Routing: Voice = API Key $voiceIdx • Tasks = Auto other active key (ya Key $voiceIdx)"
                } else {
                    "Routing: Voice = API Key $voiceIdx • Tasks = ${taskNums.joinToString(", ")}"
                }
                Text(routeText, color = p.accentSuccess, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)

                // Footer Buttons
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
                        color = if (validCount > 0) p.accentPrimary else p.cardBorder,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable(enabled = validCount > 0) {
                            val nonEmpty = slots.filter { it.key.trim().isNotEmpty() }
                            val newVoiceId = nonEmpty.indexOfFirst { it.id == voiceSlotId }.let { if (it >= 0) it + 1 else 1 }
                            val newTaskIds = nonEmpty.mapIndexedNotNull { i, s -> if (s.id in taskSlotIds) i + 1 else null }
                            prefs.saveApiKeyVault(nonEmpty, newVoiceId, newTaskIds)
                            onSaved(prefs.getVoiceApiKey())
                        }
                    ) {
                        Text("Save Vault", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp))
                    }
                }
            }
        }
    }
}
