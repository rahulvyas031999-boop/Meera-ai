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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
            label = "Ocean Blue",
            core = Color(0xFF38BDF8),
            mid = Color(0xFF4F46E5),
            accent = Color(0xFFA78BFA)
        ),
        OrbColorPreset(
            id = "EMERALD",
            label = "Aurora Mint",
            core = Color(0xFF34D399),
            mid = Color(0xFF0D9488),
            accent = Color(0xFF38BDF8)
        ),
        OrbColorPreset(
            id = "ROSE",
            label = "Sunset Rose",
            core = Color(0xFFFB7185),
            mid = Color(0xFFEC4899),
            accent = Color(0xFF8B5CF6)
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
    val trackBg = if (p.isDark) Color(0xFF1A243B) else Color(0xFFE6ECF5)
    val activeBg = if (p.isDark) Color(0xFF2B3A5E) else Color.White
    val borderCol = if (p.isDark) Color(0xFF2B3A5C) else Color(0xFFD9E3F0)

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
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (p.isDark) Color(0xFF151F34).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.72f))
            .border(1.dp, if (p.isDark) Color(0xFF253352) else Color(0xFFE2E8F0), RoundedCornerShape(20.dp))
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        MeeraHomeVisualPrefs.COLOR_PRESETS.forEach { preset ->
            val selected = preset.id == selectedColorId
            Box(
                modifier = Modifier
                    .size(if (selected) 22.dp else 18.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(preset.core, preset.mid, preset.accent)))
                    .border(
                        width = if (selected) 2.2.dp else 1.dp,
                        color = if (selected) p.textPrimary else Color.White.copy(alpha = 0.65f),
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
    val inf = rememberInfiniteTransition(label = "fluid_orb_inf")
    val spin by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "orb_spin"
    )
    val counterSpin by inf.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(13000, easing = LinearEasing), RepeatMode.Restart),
        label = "orb_cspin"
    )
    val breathe by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "orb_breathe"
    )
    val ripple by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2800, easing = LinearEasing), RepeatMode.Restart),
        label = "orb_ripple"
    )

    val activeBoost = when (state) {
        VState.ASSISTANT_SPEAKING, VState.USER_SPEAKING -> 0.14f + level * 0.22f
        VState.LISTENING -> 0.06f + level * 0.15f
        VState.PROCESSING -> 0.10f
        else -> 0.02f
    }

    Box(
        modifier = Modifier.size(236.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val baseR = size.minDimension * (0.31f + breathe * 0.018f + activeBoost * 0.16f)

            // Outer translucent ambient glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        core.copy(alpha = if (isDark) 0.38f else 0.26f),
                        accent.copy(alpha = if (isDark) 0.18f else 0.12f),
                        Color.Transparent
                    ),
                    center = c,
                    radius = baseR * 1.65f
                ),
                radius = baseR * 1.65f,
                center = c
            )

            // Concentric frosted halo ripple rings
            val ringAlphaBase = if (isDark) 0.22f else 0.42f
            for (k in 0..1) {
                val p = (ripple + k * 0.5f) % 1f
                val rr = baseR * (1.06f + p * 0.52f)
                drawCircle(
                    color = (if (isDark) core else Color.White).copy(alpha = (1f - p) * ringAlphaBase),
                    radius = rr,
                    center = c,
                    style = Stroke(width = 1.6.dp.toPx())
                )
            }
            drawCircle(
                color = (if (isDark) accent else Color.White).copy(alpha = if (isDark) 0.20f else 0.55f),
                radius = baseR * 1.24f,
                center = c,
                style = Stroke(width = 1.2.dp.toPx())
            )

            // Main luminous 3D fluid sphere body
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.85f),
                        core.copy(alpha = 0.92f),
                        mid.copy(alpha = 0.88f),
                        accent.copy(alpha = 0.80f)
                    ),
                    center = Offset(c.x - baseR * 0.24f, c.y - baseR * 0.24f),
                    radius = baseR * 1.28f
                ),
                radius = baseR,
                center = c
            )

            // Swirling luminous energy ribbons inside sphere
            rotate(spin, pivot = c) {
                drawOval(
                    brush = Brush.sweepGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.72f), core.copy(alpha = 0.85f), Color.Transparent),
                        center = c
                    ),
                    topLeft = Offset(c.x - baseR * 0.86f, c.y - baseR * 0.52f),
                    size = Size(baseR * 1.72f, baseR * 1.04f),
                    style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            rotate(counterSpin + 52f, pivot = c) {
                drawOval(
                    brush = Brush.sweepGradient(
                        listOf(Color.Transparent, accent.copy(alpha = 0.82f), Color.White.copy(alpha = 0.65f), Color.Transparent),
                        center = c
                    ),
                    topLeft = Offset(c.x - baseR * 0.54f, c.y - baseR * 0.84f),
                    size = Size(baseR * 1.08f, baseR * 1.68f),
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            rotate(spin * 0.65f + 115f, pivot = c) {
                drawOval(
                    brush = Brush.sweepGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.58f), mid.copy(alpha = 0.70f), Color.Transparent),
                        center = c
                    ),
                    topLeft = Offset(c.x - baseR * 0.74f, c.y - baseR * 0.68f),
                    size = Size(baseR * 1.48f, baseR * 1.36f),
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Orbiting micro starlight particles
            for (i in 0 until 18) {
                val ang = ((spin * (if (i % 2 == 0) 1f else -0.7f)) + i * 20f) * (PI / 180.0)
                val dist = baseR * (0.42f + (i % 5) * 0.14f)
                val px = c.x + (cos(ang) * dist).toFloat()
                val py = c.y + (sin(ang) * dist * 0.86).toFloat()
                val dotR = (1.3f + (i % 3) * 0.75f).dp.toPx()
                drawCircle(
                    color = Color.White.copy(alpha = 0.55f + (i % 3) * 0.14f),
                    radius = dotR,
                    center = Offset(px, py)
                )
            }

            // Soft 3D glass rim highlight
            drawCircle(
                color = Color.White.copy(alpha = 0.45f),
                radius = baseR,
                center = c,
                style = Stroke(width = 1.4.dp.toPx())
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
        modifier = Modifier.size(236.dp),
        contentAlignment = Alignment.Center
    ) {
        // Voice-reactive aura & rotating halo ring behind avatar
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val ringR = size.minDimension * (0.38f + breathe * 0.014f + level * 0.055f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        core.copy(alpha = if (isDark) 0.34f else 0.24f),
                        accent.copy(alpha = if (isDark) 0.16f else 0.12f),
                        Color.Transparent
                    ),
                    center = c,
                    radius = ringR * 1.38f
                ),
                radius = ringR * 1.38f,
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
                color = Color.White.copy(alpha = if (isDark) 0.20f else 0.65f),
                radius = ringR * 1.10f,
                center = c,
                style = Stroke(width = 1.2.dp.toPx())
            )
        }

        // Circular Portrait Frame
        Box(
            modifier = Modifier
                .size(164.dp)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            if (isDark) Color(0xFF1A2542) else Color(0xFFEAF3FF),
                            if (isDark) Color(0xFF10192E) else Color(0xFFF6F2FF)
                        )
                    )
                )
                .border(2.5.dp, Color.White.copy(alpha = if (isDark) 0.35f else 0.90f), CircleShape),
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
                // Built-in Charming Animated Companion Portrait (blinking + breathing + speaking smile)
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val bobY = breathe * 3.dp.toPx()

                    // Soft backdrop halo
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(core.copy(alpha = 0.22f), Color.Transparent),
                            center = Offset(w * 0.5f, h * 0.44f),
                            radius = w * 0.52f
                        )
                    )

                    // Back wavy hair volume
                    drawOval(
                        color = Color(0xFF2B1D1A),
                        topLeft = Offset(w * 0.16f, h * 0.14f + bobY),
                        size = Size(w * 0.68f, h * 0.72f)
                    )

                    // Shoulders & cozy pastel sweater
                    drawOval(
                        brush = Brush.verticalGradient(listOf(core.copy(alpha = 0.75f), mid.copy(alpha = 0.85f))),
                        topLeft = Offset(w * 0.12f, h * 0.72f + bobY * 0.6f),
                        size = Size(w * 0.76f, h * 0.42f)
                    )

                    // Neck
                    drawRoundRect(
                        color = Color(0xFFE5AE8B),
                        topLeft = Offset(w * 0.43f, h * 0.61f + bobY),
                        size = Size(w * 0.14f, h * 0.16f),
                        cornerRadius = CornerRadius(12f, 12f)
                    )

                    // Face
                    drawOval(
                        brush = Brush.radialGradient(
                            listOf(Color(0xFFFAD0B4), Color(0xFFECB28C)),
                            center = Offset(w * 0.46f, h * 0.43f + bobY),
                            radius = w * 0.34f
                        ),
                        topLeft = Offset(w * 0.27f, h * 0.24f + bobY),
                        size = Size(w * 0.46f, h * 0.45f)
                    )

                    // Soft rosy cheeks
                    drawCircle(Color(0xFFF48FB1).copy(alpha = 0.28f), radius = w * 0.062f, center = Offset(w * 0.34f, h * 0.51f + bobY))
                    drawCircle(Color(0xFFF48FB1).copy(alpha = 0.28f), radius = w * 0.062f, center = Offset(w * 0.66f, h * 0.51f + bobY))

                    // Hair bangs framing forehead
                    val bangs = Path().apply {
                        moveTo(w * 0.24f, h * 0.40f + bobY)
                        quadraticBezierTo(w * 0.30f, h * 0.18f + bobY, w * 0.52f, h * 0.21f + bobY)
                        quadraticBezierTo(w * 0.72f, h * 0.22f + bobY, w * 0.76f, h * 0.42f + bobY)
                        quadraticBezierTo(w * 0.66f, h * 0.29f + bobY, w * 0.51f, h * 0.30f + bobY)
                        quadraticBezierTo(w * 0.36f, h * 0.29f + bobY, w * 0.24f, h * 0.40f + bobY)
                        close()
                    }
                    drawPath(bangs, color = Color(0xFF2B1D1A))

                    // Small traditional bindi dot
                    drawCircle(color = Color(0xFF9F1239), radius = w * 0.012f, center = Offset(w * 0.50f, h * 0.385f + bobY))

                    // Eyebrows
                    val browStroke = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(Color(0xFF2B1D1A), Offset(w * 0.35f, h * 0.405f + bobY), Offset(w * 0.44f, h * 0.398f + bobY), browStroke.width, StrokeCap.Round)
                    drawLine(Color(0xFF2B1D1A), Offset(w * 0.56f, h * 0.398f + bobY), Offset(w * 0.65f, h * 0.405f + bobY), browStroke.width, StrokeCap.Round)

                    // Expressive blinking eyes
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

                    // Warm smile / animated speaking lips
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

        // Subtle Gallery Avatar Picker Pill at bottom-right of ring
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 26.dp, bottom = 22.dp),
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
        val t = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
        val d = SimpleDateFormat("EEE, dd MMM", Locale.US).format(Date())
        val hr = cal.get(Calendar.HOUR_OF_DAY)
        Triple(t, d, hr < 6 || hr >= 19)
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

    val glassBg = if (p.isDark) Color(0xFF151F35).copy(alpha = 0.88f) else Color.White.copy(alpha = 0.88f)
    val glassBorder = if (p.isDark) Color(0xFF263556) else Color(0xFFE3EAF4)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Card 1: Local Time & Tap for Weather Briefing
        Surface(
            color = glassBg,
            shape = RoundedCornerShape(18.dp),
            shadowElevation = if (p.isDark) 0.dp else 2.dp,
            modifier = Modifier
                .weight(1f)
                .border(1.dp, glassBorder, RoundedCornerShape(18.dp))
                .clickable { onWeatherTap() }
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Canvas(Modifier.size(20.dp)) {
                    val sw = 1.7.dp.toPx()
                    val ic = if (isNight) Color(0xFF818CF8) else Color(0xFFF59E0B)
                    if (isNight) {
                        drawCircle(ic, radius = size.minDimension * 0.34f, center = center, style = Stroke(sw))
                        drawCircle(ic, radius = size.minDimension * 0.10f, center = Offset(size.width * 0.78f, size.height * 0.24f))
                    } else {
                        drawCircle(ic, radius = size.minDimension * 0.22f, center = center, style = Stroke(sw))
                        for (a in 0 until 8) {
                            val rad = a * PI / 4.0
                            val r1 = size.minDimension * 0.33f
                            val r2 = size.minDimension * 0.45f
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
                Text(timeText, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(dayText, color = p.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        // Card 2: Memories
        Surface(
            color = glassBg,
            shape = RoundedCornerShape(18.dp),
            shadowElevation = if (p.isDark) 0.dp else 2.dp,
            modifier = Modifier
                .weight(1f)
                .border(1.dp, glassBorder, RoundedCornerShape(18.dp))
                .clickable { onMemoriesTap() }
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Canvas(Modifier.size(20.dp)) {
                    val sw = 1.7.dp.toPx()
                    val ic = Color(0xFF6366F1)
                    drawRoundRect(
                        ic,
                        topLeft = Offset(size.width * 0.18f, size.height * 0.14f),
                        size = Size(size.width * 0.64f, size.height * 0.72f),
                        cornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx()),
                        style = Stroke(sw)
                    )
                    drawLine(ic, Offset(size.width * 0.34f, size.height * 0.38f), Offset(size.width * 0.66f, size.height * 0.38f), sw, StrokeCap.Round)
                    drawLine(ic, Offset(size.width * 0.34f, size.height * 0.58f), Offset(size.width * 0.58f, size.height * 0.58f), sw, StrokeCap.Round)
                }
                Text("${ui.memoryCount}", color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text("यादें", color = p.textSecondary, fontSize = 11.sp, maxLines = 1)
            }
        }

        // Card 3: Live Mood (Tap to cycle Meera's voice mood)
        Surface(
            color = glassBg,
            shape = RoundedCornerShape(18.dp),
            shadowElevation = if (p.isDark) 0.dp else 2.dp,
            modifier = Modifier
                .weight(1f)
                .border(1.dp, glassBorder, RoundedCornerShape(18.dp))
                .clickable {
                    val curIdx = moodCycles.indexOfFirst { it.first == activeStyle }.coerceAtLeast(0)
                    val next = moodCycles[(curIdx + 1) % moodCycles.size]
                    activeStyle = next.first
                    Cfg.activeVoiceStyle = next.first
                    Toast.makeText(ctx, "मीरा का मूड: ${next.second}", Toast.LENGTH_SHORT).show()
                }
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Canvas(Modifier.size(20.dp)) {
                    val sw = 1.7.dp.toPx()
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
                Text(moodLabel, color = p.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("मूड", color = p.textSecondary, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}
