package com.meraai.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class OrbColorPreset(
    val id: String,
    val label: String,
    val core: Color,
    val mid: Color,
    val accent: Color
)

object MeeraHomeVisualPrefs {
    private const val PREFS = "meera_living_home_prefs"
    private const val KEY_MODE = "visual_mode"      // "ORB" or "AVATAR"
    private const val KEY_COLOR = "orb_color_id"    // "OCEAN", "EMERALD", "ROSE"
    private const val AVATAR_FILE = "meera_custom_avatar.jpg"

    val COLOR_PRESETS = listOf(
        OrbColorPreset(
            id = "OCEAN",
            label = "Ocean Aurora",
            core = Color(0xFF47E1FF),
            mid = Color(0xFF60A5FA),
            accent = Color(0xFFC084FC)
        ),
        OrbColorPreset(
            id = "EMERALD",
            label = "Mint Aurora",
            core = Color(0xFF34D399),
            mid = Color(0xFF2DD4BF),
            accent = Color(0xFF38BDF8)
        ),
        OrbColorPreset(
            id = "ROSE",
            label = "Sunset Rose",
            core = Color(0xFFFB7185),
            mid = Color(0xFFF472B6),
            accent = Color(0xFFA78BFA)
        )
    )

    fun getVisualMode(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, "ORB") ?: "ORB"

    fun setVisualMode(ctx: Context, mode: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODE, mode).apply()
    }

    fun getColorId(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_COLOR, "OCEAN") ?: "OCEAN"

    fun setColorId(ctx: Context, id: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_COLOR, id).apply()
    }

    fun presetFor(id: String): OrbColorPreset =
        COLOR_PRESETS.firstOrNull { it.id == id } ?: COLOR_PRESETS.first()

    fun loadCustomAvatarBitmap(ctx: Context): Bitmap? {
        return try {
            val f = File(ctx.filesDir, AVATAR_FILE)
            if (!f.exists() || f.length() <= 0L) return null
            BitmapFactory.decodeFile(f.absolutePath)
        } catch (_: Exception) {
            null
        }
    }

    fun saveCustomAvatarFromUri(ctx: Context, uri: Uri): Bitmap? {
        return try {
            val raw = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
            val maxDim = 512
            val scale = minOf(1f, maxDim.toFloat() / maxOf(raw.width, raw.height).coerceAtLeast(1))
            val w = (raw.width * scale).toInt().coerceAtLeast(1)
            val h = (raw.height * scale).toInt().coerceAtLeast(1)
            val scaled = if (scale < 0.99f) Bitmap.createScaledBitmap(raw, w, h, true) else raw
            if (scaled !== raw) try { raw.recycle() } catch (_: Exception) {}
            val out = File(ctx.filesDir, AVATAR_FILE)
            FileOutputStream(out).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            scaled
        } catch (_: Exception) {
            null
        }
    }

    fun clearCustomAvatar(ctx: Context) {
        try { File(ctx.filesDir, AVATAR_FILE).delete() } catch (_: Exception) {}
    }
}

@Composable
fun MeeraOrbAvatarSwitchPill(
    visualMode: String,
    onSelect: (String) -> Unit
) {
    val p = LocalMeeraColors.current
    val trackBg = if (p.isDark) Color(0xFF1A243B) else Color(0xFFE4ECF7)
    val activeBg = if (p.isDark) Color(0xFF2B3A5E) else Color.White
    val borderCol = if (p.isDark) Color(0xFF2B3A5C) else Color(0xFFD5E1F0)

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(trackBg)
            .border(1.dp, borderCol, RoundedCornerShape(20.dp))
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf("ORB" to "Orb", "AVATAR" to "Avatar").forEach { (id, label) ->
            val selected = visualMode == id
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (selected) activeBg else Color.Transparent)
                    .clickable { onSelect(id) }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (selected) p.textPrimary else p.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun MeeraOrbColorDotsRow(
    selectedColorId: String,
    onSelectColor: (String) -> Unit
) {
    val p = LocalMeeraColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (p.isDark) Color(0xFF151F34).copy(alpha = 0.65f) else Color.White.copy(alpha = 0.72f))
            .border(0.8.dp, if (p.isDark) Color(0xFF263556) else Color(0xFFDCE5F2), RoundedCornerShape(16.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        MeeraHomeVisualPrefs.COLOR_PRESETS.forEach { preset ->
            val selected = preset.id == selectedColorId
            Box(
                modifier = Modifier
                    .size(if (selected) 15.dp else 12.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(preset.core, preset.mid, preset.accent)))
                    .border(
                        width = if (selected) 1.8.dp else 0.8.dp,
                        color = if (selected) p.textPrimary else Color.White.copy(alpha = 0.75f),
                        shape = CircleShape
                    )
                    .clickable { onSelectColor(preset.id) }
            )
        }
    }
}

@Composable
fun MeeraLivingCompanionStage(
    ui: UiState,
    vm: VoiceViewModel,
    visualMode: String,
    colorId: String,
    isDark: Boolean
) {
    val ctx = LocalContext.current
    val lvlRaw by vm.level.collectAsStateWithLifecycle()
    val lvl by animateFloatAsState(
        targetValue = lvlRaw.coerceIn(0f, 1f),
        animationSpec = tween(75),
        label = "living_lvl"
    )
    val preset = MeeraHomeVisualPrefs.presetFor(colorId)
    val targetCore = when (ui.state) {
        VState.ERROR -> Color(0xFFEF4444)
        VState.PROCESSING -> Color(0xFFF59E0B)
        else -> preset.core
    }
    val targetMid = when (ui.state) {
        VState.ERROR -> Color(0xFFB91C1C)
        VState.PROCESSING -> Color(0xFFEC4899)
        else -> preset.mid
    }
    val targetAccent = when (ui.state) {
        VState.ERROR -> Color(0xFFFCA5A5)
        VState.PROCESSING -> Color(0xFFFDE047)
        else -> preset.accent
    }
    val coreCol by animateColorAsState(targetCore, tween(420), label = "c_core")
    val midCol by animateColorAsState(targetMid, tween(420), label = "c_mid")
    val accentCol by animateColorAsState(targetAccent, tween(420), label = "c_acc")

    var customAvatar by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(Unit) {
        customAvatar = MeeraHomeVisualPrefs.loadCustomAvatarBitmap(ctx)
    }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val saved = MeeraHomeVisualPrefs.saveCustomAvatarFromUri(ctx, uri)
            if (saved != null) {
                customAvatar = saved
                Toast.makeText(ctx, "नया अवतार सेट हो गया!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(ctx, "इमेज लोड नहीं हो पाई", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Crossfade(targetState = visualMode, animationSpec = tween(320), label = "orb_avatar_fade") { mode ->
        if (mode == "AVATAR") {
            MeeraAnimatedAvatarStage(
                state = ui.state,
                level = lvl,
                core = coreCol,
                mid = midCol,
                accent = accentCol,
                isDark = isDark,
                customBitmap = customAvatar,
                onPickAvatar = { avatarPicker.launch("image/*") },
                onClearAvatar = {
                    MeeraHomeVisualPrefs.clearCustomAvatar(ctx)
                    customAvatar = null
                    Toast.makeText(ctx, "डिफ़ॉल्ट मीरा अवतार वापस सेट हुआ", Toast.LENGTH_SHORT).show()
                }
            )
        } else {
            MeeraFluidLivingOrb(
                state = ui.state,
                level = lvl,
                core = coreCol,
                mid = midCol,
                accent = accentCol,
                isDark = isDark
            )
        }
    }
}

@Composable
private fun MeeraFluidLivingOrb(
    state: VState,
    level: Float,
    core: Color,
    mid: Color,
    accent: Color,
    isDark: Boolean
) {
    val inf = rememberInfiniteTransition(label = "aurora_orb_inf")
    val spin by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(11000, easing = LinearEasing), RepeatMode.Restart),
        label = "a_spin"
    )
    val counterSpin by inf.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(15000, easing = LinearEasing), RepeatMode.Restart),
        label = "a_cspin"
    )
    val breathe by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "a_breathe"
    )
    val ripple by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3400, easing = LinearEasing), RepeatMode.Restart),
        label = "a_ripple"
    )

    val activeBoost = when (state) {
        VState.ASSISTANT_SPEAKING, VState.USER_SPEAKING -> 0.14f + level * 0.24f
        VState.LISTENING -> 0.06f + level * 0.15f
        VState.PROCESSING -> 0.10f
        else -> 0.02f
    }

    Box(
        modifier = Modifier.size(264.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val baseR = size.minDimension * (0.29f + breathe * 0.015f + activeBoost * 0.14f)
            val rad1 = spin * (PI / 180.0)
            val rad2 = counterSpin * (PI / 180.0)

            // 1. Soft atmospheric sky-aurora mist glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        core.copy(alpha = if (isDark) 0.32f else 0.26f),
                        accent.copy(alpha = if (isDark) 0.18f else 0.14f),
                        Color.Transparent
                    ),
                    center = c,
                    radius = baseR * 1.72f
                ),
                radius = baseR * 1.72f,
                center = c
            )

            // 2. Three airy frosted concentric halo rings (like the sample!)
            val haloColor = if (isDark) core else Color.White
            drawCircle(
                color = haloColor.copy(alpha = if (isDark) 0.14f else 0.52f),
                radius = baseR * 1.54f,
                center = c,
                style = Stroke(width = 1.2.dp.toPx())
            )
            drawCircle(
                color = haloColor.copy(alpha = if (isDark) 0.22f else 0.72f),
                radius = baseR * 1.30f,
                center = c,
                style = Stroke(width = 1.6.dp.toPx())
            )
            drawCircle(
                color = haloColor.copy(alpha = if (isDark) 0.28f else 0.85f),
                radius = baseR * 1.12f,
                center = c,
                style = Stroke(width = 1.4.dp.toPx())
            )
            val rr = baseR * (1.06f + ripple * 0.56f)
            drawCircle(
                color = (if (isDark) accent else Color.White).copy(alpha = (1f - ripple) * (if (isDark) 0.28f else 0.65f)),
                radius = rr,
                center = c,
                style = Stroke(width = 1.8.dp.toPx())
            )

            // 3. Translucent volumetric plasma core (4 overlapping orbiting light clouds — NO flat solid ball!)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        core.copy(alpha = if (isDark) 0.52f else 0.44f),
                        mid.copy(alpha = if (isDark) 0.46f else 0.38f),
                        accent.copy(alpha = if (isDark) 0.34f else 0.26f),
                        Color.Transparent
                    ),
                    center = c,
                    radius = baseR * 1.05f
                ),
                radius = baseR * 1.02f,
                center = c
            )

            val cloud1 = Offset(c.x + (cos(rad1) * baseR * 0.26f).toFloat(), c.y + (sin(rad1) * baseR * 0.22f).toFloat())
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(core.copy(alpha = 0.78f), core.copy(alpha = 0.25f), Color.Transparent),
                    center = cloud1,
                    radius = baseR * 0.78f
                ),
                radius = baseR * 0.78f,
                center = cloud1
            )

            val cloud2 = Offset(c.x + (cos(rad2 + 2.2) * baseR * 0.28f).toFloat(), c.y + (sin(rad2 + 2.2) * baseR * 0.24f).toFloat())
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.72f), accent.copy(alpha = 0.20f), Color.Transparent),
                    center = cloud2,
                    radius = baseR * 0.76f
                ),
                radius = baseR * 0.76f,
                center = cloud2
            )

            val cloud3 = Offset(c.x - (cos(rad1 * 0.7) * baseR * 0.22f).toFloat(), c.y - (sin(rad1 * 0.7) * baseR * 0.22f).toFloat())
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.58f), mid.copy(alpha = 0.22f), Color.Transparent),
                    center = cloud3,
                    radius = baseR * 0.62f
                ),
                radius = baseR * 0.62f,
                center = cloud3
            )

            // 4. Five flowing silky energy ribbons (double-pass soft glow + crisp luminous core)
            val ribbonConfigs = listOf(
                Triple(spin, 1.80f to 1.08f, core),
                Triple(counterSpin + 42f, 1.12f to 1.76f, accent),
                Triple(spin * 0.72f + 98f, 1.66f to 1.28f, Color.White),
                Triple(counterSpin * 0.60f + 150f, 1.48f to 0.92f, core),
                Triple(spin * 1.15f + 210f, 0.96f to 1.54f, accent)
            )
            ribbonConfigs.forEachIndexed { idx, (ang, ratioPair, col) ->
                val rw = baseR * ratioPair.first
                val rh = baseR * ratioPair.second
                val tl = Offset(c.x - rw / 2f, c.y - rh / 2f)
                val sz = Size(rw, rh)
                rotate(ang, pivot = c) {
                    drawOval(
                        brush = Brush.sweepGradient(
                            listOf(Color.Transparent, col.copy(alpha = 0.30f), Color.White.copy(alpha = 0.34f), col.copy(alpha = 0.20f), Color.Transparent),
                            center = c
                        ),
                        topLeft = tl,
                        size = sz,
                        style = Stroke(width = (6.5f + idx % 2 * 2f).dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawOval(
                        brush = Brush.sweepGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.88f), col.copy(alpha = 0.85f), Color.Transparent),
                            center = c
                        ),
                        topLeft = tl,
                        size = sz,
                        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            // 5. Delicate stardust sparkles drifting inside the aurora sphere
            for (i in 0 until 28) {
                val speed = if (i % 2 == 0) 0.9f else -0.65f
                val ang = ((spin * speed) + i * 13.5f) * (PI / 180.0)
                val dist = baseR * (0.28f + ((i * 7) % 10) * 0.068f)
                val px = c.x + (cos(ang) * dist).toFloat()
                val py = c.y + (sin(ang) * dist * 0.90).toFloat()
                val dotR = (0.9f + (i % 3) * 0.55f).dp.toPx()
                drawCircle(
                    color = Color.White.copy(alpha = 0.48f + (i % 4) * 0.12f),
                    radius = dotR,
                    center = Offset(px, py)
                )
            }

            // 6. Subtle crystalline glass edge highlight
            drawCircle(
                color = Color.White.copy(alpha = if (isDark) 0.25f else 0.60f),
                radius = baseR * 0.98f,
                center = c,
                style = Stroke(width = 1.1.dp.toPx())
            )
        }
    }
}

@Composable
private fun MeeraAnimatedAvatarStage(
    state: VState,
    level: Float,
    core: Color,
    mid: Color,
    accent: Color,
    isDark: Boolean,
    customBitmap: Bitmap?,
    onPickAvatar: () -> Unit,
    onClearAvatar: () -> Unit
) {
    val inf = rememberInfiniteTransition(label = "avatar_stage_inf")
    val spin by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(10000, easing = LinearEasing), RepeatMode.Restart),
        label = "av_spin"
    )
    val breathe by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "av_breathe"
    )
    val blinkCycle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3800, easing = LinearEasing), RepeatMode.Restart),
        label = "av_blink"
    )
    val isBlinking = blinkCycle > 0.94f
    val isSpeaking = state == VState.ASSISTANT_SPEAKING
    val speakAmp = if (isSpeaking) (0.25f + level * 0.75f).coerceIn(0.2f, 1f) else 0f

    Box(
        modifier = Modifier.size(264.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val ringR = size.minDimension * (0.37f + breathe * 0.014f + level * 0.05f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        core.copy(alpha = if (isDark) 0.30f else 0.22f),
                        accent.copy(alpha = if (isDark) 0.14f else 0.12f),
                        Color.Transparent
                    ),
                    center = c,
                    radius = ringR * 1.42f
                ),
                radius = ringR * 1.42f,
                center = c
            )
            rotate(spin, pivot = c) {
                drawCircle(
                    brush = Brush.sweepGradient(
                        listOf(core, accent, Color.White.copy(alpha = 0.85f), mid, core),
                        center = c
                    ),
                    radius = ringR,
                    center = c,
                    style = Stroke(width = (3.0f + level * 3.2f).dp.toPx())
                )
            }
            drawCircle(
                color = Color.White.copy(alpha = if (isDark) 0.22f else 0.75f),
                radius = ringR * 1.12f,
                center = c,
                style = Stroke(width = 1.3.dp.toPx())
            )
        }

        Box(
            modifier = Modifier
                .size(176.dp)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            if (isDark) Color(0xFF1A2542) else Color(0xFFEAF3FF),
                            if (isDark) Color(0xFF10192E) else Color(0xFFF6F2FF)
                        )
                    )
                )
                .border(2.5.dp, Color.White.copy(alpha = if (isDark) 0.35f else 0.92f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (customBitmap != null) {
                Image(
                    bitmap = customBitmap.asImageBitmap(),
                    contentDescription = "Meera Avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val bobY = breathe * 3.dp.toPx()

                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(core.copy(alpha = 0.22f), Color.Transparent),
                            center = Offset(w * 0.5f, h * 0.44f),
                            radius = w * 0.52f
                        )
                    )
                    drawOval(
                        color = Color(0xFF2B1D1A),
                        topLeft = Offset(w * 0.16f, h * 0.14f + bobY),
                        size = Size(w * 0.68f, h * 0.72f)
                    )
                    drawOval(
                        brush = Brush.verticalGradient(listOf(core.copy(alpha = 0.75f), mid.copy(alpha = 0.85f))),
                        topLeft = Offset(w * 0.12f, h * 0.72f + bobY * 0.6f),
                        size = Size(w * 0.76f, h * 0.42f)
                    )
                    drawRoundRect(
                        color = Color(0xFFE5AE8B),
                        topLeft = Offset(w * 0.43f, h * 0.61f + bobY),
                        size = Size(w * 0.14f, h * 0.16f),
                        cornerRadius = CornerRadius(12f, 12f)
                    )
                    drawOval(
                        brush = Brush.radialGradient(
                            listOf(Color(0xFFFAD0B4), Color(0xFFECB28C)),
                            center = Offset(w * 0.46f, h * 0.43f + bobY),
                            radius = w * 0.34f
                        ),
                        topLeft = Offset(w * 0.27f, h * 0.24f + bobY),
                        size = Size(w * 0.46f, h * 0.45f)
                    )
                    drawCircle(Color(0xFFF48FB1).copy(alpha = 0.28f), radius = w * 0.062f, center = Offset(w * 0.34f, h * 0.51f + bobY))
                    drawCircle(Color(0xFFF48FB1).copy(alpha = 0.28f), radius = w * 0.062f, center = Offset(w * 0.66f, h * 0.51f + bobY))

                    val bangs = Path().apply {
                        moveTo(w * 0.24f, h * 0.40f + bobY)
                        quadraticBezierTo(w * 0.30f, h * 0.18f + bobY, w * 0.52f, h * 0.21f + bobY)
                        quadraticBezierTo(w * 0.72f, h * 0.22f + bobY, w * 0.76f, h * 0.42f + bobY)
                        quadraticBezierTo(w * 0.66f, h * 0.29f + bobY, w * 0.51f, h * 0.30f + bobY)
                        quadraticBezierTo(w * 0.36f, h * 0.29f + bobY, w * 0.24f, h * 0.40f + bobY)
                        close()
                    }
                    drawPath(bangs, color = Color(0xFF2B1D1A))
                    drawCircle(color = Color(0xFF9F1239), radius = w * 0.012f, center = Offset(w * 0.50f, h * 0.385f + bobY))

                    val browStroke = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(Color(0xFF2B1D1A), Offset(w * 0.35f, h * 0.405f + bobY), Offset(w * 0.44f, h * 0.398f + bobY), browStroke.width, StrokeCap.Round)
                    drawLine(Color(0xFF2B1D1A), Offset(w * 0.56f, h * 0.398f + bobY), Offset(w * 0.65f, h * 0.405f + bobY), browStroke.width, StrokeCap.Round)

                    val eyeY = h * 0.455f + bobY
                    if (isBlinking) {
                        drawLine(Color(0xFF2B1D1A), Offset(w * 0.36f, eyeY), Offset(w * 0.44f, eyeY), 2.4.dp.toPx(), StrokeCap.Round)
                        drawLine(Color(0xFF2B1D1A), Offset(w * 0.56f, eyeY), Offset(w * 0.64f, eyeY), 2.4.dp.toPx(), StrokeCap.Round)
                    } else {
                        for (ex in listOf(w * 0.40f, w * 0.60f)) {
                            drawCircle(Color.White, radius = w * 0.044f, center = Offset(ex, eyeY))
                            drawCircle(Color(0xFF3B2219), radius = w * 0.030f, center = Offset(ex, eyeY))
                            drawCircle(Color(0xFF111827), radius = w * 0.016f, center = Offset(ex, eyeY))
                            drawCircle(Color.White, radius = w * 0.010f, center = Offset(ex - w * 0.011f, eyeY - w * 0.011f))
                        }
                    }

                    val mouthY = h * 0.565f + bobY
                    if (isSpeaking && speakAmp > 0.25f) {
                        val openH = (w * 0.025f + speakAmp * w * 0.032f)
                        drawOval(
                            color = Color(0xFFB84A5E),
                            topLeft = Offset(w * 0.44f, mouthY - openH * 0.45f),
                            size = Size(w * 0.12f, openH)
                        )
                    } else {
                        val smile = Path().apply {
                            moveTo(w * 0.43f, mouthY)
                            quadraticBezierTo(w * 0.50f, mouthY + h * 0.045f, w * 0.57f, mouthY)
                        }
                        drawPath(smile, color = Color(0xFFC0566B), style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round))
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 28.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (customBitmap != null) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (isDark) Color(0xFF1F2937) else Color.White)
                        .border(1.dp, if (isDark) Color(0xFF374151) else Color(0xFFE2E8F0), CircleShape)
                        .clickable { onClearAvatar() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "डिफ़ॉल्ट अवतार", tint = Color(0xFFEF4444), modifier = Modifier.size(14.dp))
                }
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (isDark) Color(0xFF1E293B) else Color.White)
                    .border(1.dp, core.copy(alpha = 0.65f), CircleShape)
                    .clickable { onPickAvatar() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Image, contentDescription = "गैलरी से अवतार बदलें", tint = core, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun MeeraCompanionGlassCardsRow(
    ui: UiState,
    onWeatherTap: () -> Unit,
    onMemoriesTap: () -> Unit
) {
    val p = LocalMeeraColors.current
    val ctx = LocalContext.current

    var nowTick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowTick++
        }
    }
    val (timeText, dayText, isNight) = remember(nowTick) {
        val cal = Calendar.getInstance()
        val t = SimpleDateFormat("hh:mm", Locale.US).format(Date())
        val ampm = SimpleDateFormat("a", Locale.US).format(Date())
        val d = SimpleDateFormat("dd MMM", Locale.US).format(Date())
        val hr = cal.get(Calendar.HOUR_OF_DAY)
        Triple("$t $ampm", d, hr < 6 || hr >= 19)
    }

    val moodCycles = remember {
        listOf(
            "AUTO" to "खुश",
            "PLAYFUL_NAKHRA" to "नटखट",
            "ROMANTIC_SOFT" to "प्यार भरा",
            "CALM_SOOTHING" to "शांत",
            "ENERGETIC_CHEERFUL" to "जोश भरा"
        )
    }
    var activeStyle by remember { mutableStateOf(Cfg.activeVoiceStyle) }
    val moodLabel = when (ui.state) {
        VState.USER_SPEAKING -> "सुन रही"
        VState.PROCESSING -> "सोच रही"
        VState.ASSISTANT_SPEAKING -> "बोल रही"
        else -> moodCycles.firstOrNull { it.first == activeStyle }?.second ?: "खुश"
    }

    val glassBg = if (p.isDark) Color(0xFF151F35).copy(alpha = 0.90f) else Color.White.copy(alpha = 0.92f)
    val glassBorder = if (p.isDark) Color(0xFF263556) else Color(0xFFE4ECF7)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        // Card 1: Compact Horizontal Time & Weather Briefing Card
        Surface(
            color = glassBg,
            shape = RoundedCornerShape(18.dp),
            shadowElevation = if (p.isDark) 0.dp else 3.dp,
            modifier = Modifier
                .weight(1.12f)
                .border(1.dp, glassBorder, RoundedCornerShape(18.dp))
                .clickable { onWeatherTap() }
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Canvas(Modifier.size(22.dp)) {
                    val sw = 1.6.dp.toPx()
                    if (isNight) {
                        val ic = Color(0xFF6366F1)
                        val moon = Path().apply {
                            moveTo(size.width * 0.56f, size.height * 0.16f)
                            quadraticBezierTo(size.width * 0.14f, size.height * 0.24f, size.width * 0.22f, size.height * 0.64f)
                            quadraticBezierTo(size.width * 0.32f, size.height * 0.92f, size.width * 0.78f, size.height * 0.78f)
                            quadraticBezierTo(size.width * 0.44f, size.height * 0.74f, size.width * 0.42f, size.height * 0.44f)
                            quadraticBezierTo(size.width * 0.42f, size.height * 0.28f, size.width * 0.56f, size.height * 0.16f)
                            close()
                        }
                        drawPath(moon, color = ic, style = Stroke(sw, cap = StrokeCap.Round))
                        drawLine(ic, Offset(size.width * 0.78f, size.height * 0.18f), Offset(size.width * 0.78f, size.height * 0.34f), sw * 0.85f, StrokeCap.Round)
                        drawLine(ic, Offset(size.width * 0.70f, size.height * 0.26f), Offset(size.width * 0.86f, size.height * 0.26f), sw * 0.85f, StrokeCap.Round)
                    } else {
                        val ic = Color(0xFFF59E0B)
                        drawCircle(ic, radius = size.minDimension * 0.22f, center = center, style = Stroke(sw))
                        for (a in 0 until 8) {
                            val rad = a * PI / 4.0
                            val r1 = size.minDimension * 0.34f
                            val r2 = size.minDimension * 0.46f
                            drawLine(
                                ic,
                                Offset(center.x + (cos(rad) * r1).toFloat(), center.y + (sin(rad) * r1).toFloat()),
                                Offset(center.x + (cos(rad) * r2).toFloat(), center.y + (sin(rad) * r2).toFloat()),
                                sw,
                                StrokeCap.Round
                            )
                        }
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(timeText, color = p.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(dayText, color = p.textSecondary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // Card 2: Compact Horizontal Memories Card
        Surface(
            color = glassBg,
            shape = RoundedCornerShape(18.dp),
            shadowElevation = if (p.isDark) 0.dp else 3.dp,
            modifier = Modifier
                .weight(0.94f)
                .border(1.dp, glassBorder, RoundedCornerShape(18.dp))
                .clickable { onMemoriesTap() }
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Canvas(Modifier.size(22.dp)) {
                    val sw = 1.6.dp.toPx()
                    val ic = Color(0xFF6366F1)
                    drawRoundRect(
                        ic,
                        topLeft = Offset(size.width * 0.16f, size.height * 0.12f),
                        size = Size(size.width * 0.68f, size.height * 0.76f),
                        cornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx()),
                        style = Stroke(sw)
                    )
                    drawLine(ic, Offset(size.width * 0.34f, size.height * 0.38f), Offset(size.width * 0.68f, size.height * 0.38f), sw, StrokeCap.Round)
                    drawLine(ic, Offset(size.width * 0.34f, size.height * 0.58f), Offset(size.width * 0.58f, size.height * 0.58f), sw, StrokeCap.Round)
                }
                Column(Modifier.weight(1f)) {
                    Text("${ui.memoryCount}", color = p.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text("यादें", color = p.textSecondary, fontSize = 10.5.sp, maxLines = 1)
                }
            }
        }

        // Card 3: Compact Horizontal Mood Switcher Card
        Surface(
            color = glassBg,
            shape = RoundedCornerShape(18.dp),
            shadowElevation = if (p.isDark) 0.dp else 3.dp,
            modifier = Modifier
                .weight(0.94f)
                .border(1.dp, glassBorder, RoundedCornerShape(18.dp))
                .clickable {
                    val curIdx = moodCycles.indexOfFirst { it.first == activeStyle }.coerceAtLeast(0)
                    val next = moodCycles[(curIdx + 1) % moodCycles.size]
                    activeStyle = next.first
                    Cfg.activeVoiceStyle = next.first
                    Toast.makeText(ctx, "मीरा का मूड: ${next.second}", Toast.LENGTH_SHORT).show()
                }
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Canvas(Modifier.size(22.dp)) {
                    val sw = 1.6.dp.toPx()
                    val ic = Color(0xFFEC4899)
                    drawCircle(ic, radius = size.minDimension * 0.40f, center = center, style = Stroke(sw))
                    drawCircle(ic, radius = 1.5.dp.toPx(), center = Offset(size.width * 0.37f, size.height * 0.42f))
                    drawCircle(ic, radius = 1.5.dp.toPx(), center = Offset(size.width * 0.63f, size.height * 0.42f))
                    val smile = Path().apply {
                        moveTo(size.width * 0.34f, size.height * 0.58f)
                        quadraticBezierTo(size.width * 0.50f, size.height * 0.74f, size.width * 0.66f, size.height * 0.58f)
                    }
                    drawPath(smile, color = ic, style = Stroke(sw, cap = StrokeCap.Round))
                }
                Column(Modifier.weight(1f)) {
                    Text(moodLabel, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("मूड", color = p.textSecondary, fontSize = 10.5.sp, maxLines = 1)
                }
            }
        }
    }
}
