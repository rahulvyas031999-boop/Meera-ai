package com.meraai.app

import android.content.Context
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private data class GlobeDot3D(val x: Float, val y: Float, val z: Float, val lat: Float)

private object GlobeMeshCache {
    val dots: List<GlobeDot3D> = buildList {
        val count = 190
        val goldenAngle = (PI * (3.0 - sqrt(5.0))).toFloat()
        for (i in 0 until count) {
            val y = 1f - (i.toFloat() / (count - 1).toFloat()) * 2f
            val r = sqrt((1f - y * y).coerceAtLeast(0f))
            val theta = goldenAngle * i
            add(GlobeDot3D(cos(theta) * r, y, sin(theta) * r, y))
        }
    }

    val neuralNodes: List<GlobeDot3D> = buildList {
        val count = 48
        val goldenAngle = (PI * (3.0 - sqrt(5.0))).toFloat()
        for (i in 0 until count) {
            val y = 1f - (i.toFloat() / (count - 1).toFloat()) * 2f
            val r = sqrt((1f - y * y).coerceAtLeast(0f))
            val theta = goldenAngle * i
            add(GlobeDot3D(cos(theta) * r, y, sin(theta) * r, y))
        }
    }

    val neuralEdges: List<Pair<Int, Int>> = buildList {
        val pts = neuralNodes
        for (i in pts.indices) {
            for (j in i + 1 until pts.size) {
                val dx = pts[i].x - pts[j].x
                val dy = pts[i].y - pts[j].y
                val dz = pts[i].z - pts[j].z
                val distSq = dx * dx + dy * dy + dz * dz
                if (distSq < 0.42f) {
                    add(i to j)
                }
            }
        }
    }
}

object MeeraOrbPrefs {
    private const val PREF_NAME = "meera_orb_settings"
    private const val KEY_STYLE = "orb_style"
    private const val KEY_SIZE = "orb_size_dp"

    val STYLES = listOf(
        "DOT_GLOBE_HUD" to "3D Dot-Globe HUD (आर्चर / जार्विस)",
        "NEURAL_MESH_HUD" to "Neural Mesh HUD (3D न्यूरल वेब)",
        "QUANTUM_SPECTRUM_HUD" to "Quantum Spectrum HUD (रडार + इक्वलाइज़र)",
        "ARC_MATRIX_HUD" to "Arc Matrix HUD (जार्विस कोर)"
    )

    private val VALID_CODES = STYLES.map { it.first }.toSet()

    fun getStyle(ctx: Context): String {
        val saved = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_STYLE, "DOT_GLOBE_HUD") ?: "DOT_GLOBE_HUD"
        return if (saved in VALID_CODES) saved else "DOT_GLOBE_HUD"
    }

    fun setStyle(ctx: Context, style: String) {
        val clean = if (style in VALID_CODES) style else "DOT_GLOBE_HUD"
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_STYLE, clean).apply()
    }

    fun getSizeDp(ctx: Context): Float =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getFloat(KEY_SIZE, 220f).coerceIn(150f, 300f)

    fun setSizeDp(ctx: Context, sizeDp: Float) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_SIZE, sizeDp.coerceIn(150f, 300f)).apply()
    }

    fun styleLabel(code: String): String =
        STYLES.firstOrNull { it.first == code }?.second ?: "3D Dot-Globe HUD (आर्चर / जार्विस)"
}

@Composable
fun MeeraHudOrbStage(
    ui: UiState,
    vm: VoiceViewModel,
    orbStyle: String,
    orbSizeDp: Float,
    isDark: Boolean,
    onOpenVision: () -> Unit = {},
    onOpenYaadein: () -> Unit = {}
) {
    val p = LocalMeeraColors.current
    val muted by MicMute.flow.collectAsState()
    val bgTasks by MeeraBackgroundMonitor.tasks.collectAsState()
    val runningTask = bgTasks.firstOrNull { it.status == "RUNNING" }

    val micActive = !muted && (ui.state == VState.LISTENING || ui.state == VState.USER_SPEAKING || ui.state == VState.ASSISTANT_SPEAKING)
    val toolActive = ui.state == VState.PROCESSING || runningTask != null
    val visionActive = MeeraVision.cameraOn
    val memActive = ui.memoryCount > 0

    val stageHeight = (orbSizeDp + 44f).coerceIn(210f, 310f)
    val globeSize = (orbSizeDp * 0.88f).coerceIn(145f, 244f)
    val lineBase = if (isDark) Color(0xFF38BDF8) else p.accentPrimary

    val hudInf = rememberInfiniteTransition(label = "hud_pulse_inf")
    val pulseT by hudInf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse_t"
    )
    val scanY by hudInf.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "scan_y"
    )

    Box(
        Modifier
            .fillMaxWidth()
            .height(stageHeight.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val orbR = (globeSize.dp.toPx() / 2f) * 0.68f
            val strokeW = 1.4.dp.toPx()
            val edgeInsetX = 86.dp.toPx()
            val nodeCenterY = 26.dp.toPx()

            fun samplePolyline(a: Offset, b: Offset, c: Offset, t: Float): Offset {
                val seg1 = sqrt((b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y))
                val seg2 = sqrt((c.x - b.x) * (c.x - b.x) + (c.y - b.y) * (c.y - b.y))
                val total = (seg1 + seg2).coerceAtLeast(1f)
                val d = t.coerceIn(0f, 1f) * total
                return if (d <= seg1) {
                    val f = (d / seg1.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    Offset(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
                } else {
                    val f = ((d - seg1) / seg2.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    Offset(b.x + (c.x - b.x) * f, b.y + (c.y - b.y) * f)
                }
            }

            fun drawHudBranch(
                dirX: Float,
                dirY: Float,
                active: Boolean,
                activeCol: Color,
                inwardFlow: Boolean,
                phaseOffset: Float
            ) {
                val col = if (active) activeCol.copy(alpha = 0.85f) else lineBase.copy(alpha = if (isDark) 0.28f else 0.34f)
                val start = Offset(cx + dirX * orbR * 0.84f, cy + dirY * orbR * 0.62f)
                val endX = if (dirX < 0f) {
                    edgeInsetX.coerceAtMost(cx - orbR * 1.05f)
                } else {
                    (size.width - edgeInsetX).coerceAtLeast(cx + orbR * 1.05f)
                }
                val endY = if (dirY < 0f) nodeCenterY else size.height - nodeCenterY
                val elbowX = if (dirX < 0f) {
                    (endX + 18.dp.toPx()).coerceAtMost(start.x - 6.dp.toPx())
                } else {
                    (endX - 18.dp.toPx()).coerceAtLeast(start.x + 6.dp.toPx())
                }
                val elbow = Offset(elbowX, endY)
                val end = Offset(endX, endY)

                drawLine(col, start, elbow, strokeW, StrokeCap.Round)
                drawLine(col, elbow, end, strokeW, StrokeCap.Round)
                drawCircle(col, radius = if (active) 3.2.dp.toPx() else 2.0.dp.toPx(), center = start)
                drawCircle(col, radius = if (active) 3.2.dp.toPx() else 2.0.dp.toPx(), center = end)

                // Moving Data Pulses along HUD lines
                val packetCount = if (active) 2 else 1
                for (k in 0 until packetCount) {
                    val rawT = (pulseT + phaseOffset + k * 0.5f) % 1f
                    val t = if (inwardFlow) 1f - rawT else rawT
                    val pt = samplePolyline(start, elbow, end, t)
                    val pCol = if (active) activeCol else lineBase
                    val glowAlpha = if (active) 0.42f else 0.18f
                    val coreAlpha = if (active) 0.96f else 0.45f
                    drawCircle(
                        color = pCol.copy(alpha = glowAlpha),
                        radius = (if (active) 5.8f else 3.8f).dp.toPx(),
                        center = pt
                    )
                    drawCircle(
                        color = if (active) Color.White.copy(alpha = coreAlpha) else pCol.copy(alpha = coreAlpha),
                        radius = (if (active) 2.4f else 1.6f).dp.toPx(),
                        center = pt
                    )
                }
            }

            drawHudBranch(-1f, -1f, micActive, Color(0xFF2EE6A8), inwardFlow = true, phaseOffset = 0.0f)
            drawHudBranch(1f, -1f, toolActive, Color(0xFFF59E0B), inwardFlow = false, phaseOffset = 0.25f)
            drawHudBranch(-1f, 1f, visionActive, Color(0xFF38BDF8), inwardFlow = true, phaseOffset = 0.50f)
            drawHudBranch(1f, 1f, memActive, Color(0xFFA855F7), inwardFlow = false, phaseOffset = 0.75f)
        }

        MeeraDynamicOrb(
            state = ui.state,
            vm = vm,
            orbStyle = orbStyle,
            persona = ui.persona,
            isDark = isDark,
            scanY = if (toolActive || visionActive) scanY else null,
            modifier = Modifier.size(globeSize.dp)
        )

        HudNodePill(
            label = "MIC",
            sub = when {
                muted -> "MUTE"
                ui.state == VState.USER_SPEAKING -> "VOICE"
                micActive -> "LIVE"
                else -> "IDLE"
            },
            active = micActive,
            activeColor = Color(0xFF2EE6A8),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(top = 6.dp),
            onClick = { if (ui.state != VState.IDLE) vm.toggleMute() }
        )

        HudNodePill(
            label = "TOOL",
            sub = if (runningTask != null) "${runningTask.percent}%" else if (toolActive) "RUN" else "READY",
            active = toolActive,
            activeColor = Color(0xFFF59E0B),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 6.dp),
            onClick = { MeeraBackgroundMonitor.openMonitor() }
        )

        HudNodePill(
            label = "VISION",
            sub = if (visionActive) "ON" else "SCAN",
            active = visionActive,
            activeColor = Color(0xFF38BDF8),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = 6.dp),
            onClick = onOpenVision
        )

        HudNodePill(
            label = "MEMORY",
            sub = "${ui.memoryCount}",
            active = memActive,
            activeColor = Color(0xFFA855F7),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 6.dp),
            onClick = onOpenYaadein
        )
    }
}

@Composable
private fun HudNodePill(
    label: String,
    sub: String,
    active: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val p = LocalMeeraColors.current
    val borderCol = if (active) activeColor.copy(alpha = 0.85f) else p.cardBorder
    val bgCol = if (active) activeColor.copy(alpha = if (p.isDark) 0.16f else 0.12f) else p.card.copy(alpha = 0.94f)

    Surface(
        color = bgCol,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .border(1.dp, borderCol, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (active) activeColor else p.textSecondary.copy(alpha = 0.45f))
            )
            Column {
                Text(
                    label,
                    color = if (active) activeColor else p.textSecondary,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.6.sp
                )
                Text(
                    sub,
                    color = p.textPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun MeeraDynamicOrb(
    state: VState,
    vm: VoiceViewModel,
    orbStyle: String = "DOT_GLOBE_HUD",
    persona: String = "Meera",
    isDark: Boolean = true,
    scanY: Float? = null,
    modifier: Modifier = Modifier
) {
    val lvlRaw by vm.level.collectAsStateWithLifecycle()
    val lvl by animateFloatAsState(
        targetValue = lvlRaw.coerceIn(0f, 1f),
        animationSpec = tween(70),
        label = "orb_lvl"
    )

    val targetPrimary = when (state) {
        VState.USER_SPEAKING -> Color(0xFF10B981)
        VState.PROCESSING -> Color(0xFFF59E0B)
        VState.ASSISTANT_SPEAKING -> when (persona) {
            "Jarvis" -> Color(0xFF0EA5E9)
            "Rudra" -> Color(0xFFF97316)
            else -> Color(0xFF38BDF8)
        }
        VState.ERROR -> Color(0xFFEF4444)
        VState.LISTENING -> Color(0xFF06B6D4)
        else -> when (persona) {
            "Jarvis" -> Color(0xFF2563EB)
            "Rudra" -> Color(0xFFEA580C)
            else -> Color(0xFF4F46E5)
        }
    }

    val targetSecondary = when (state) {
        VState.USER_SPEAKING -> Color(0xFF38BDF8)
        VState.PROCESSING -> Color(0xFFEC4899)
        VState.ASSISTANT_SPEAKING -> when (persona) {
            "Jarvis" -> Color(0xFF6366F1)
            "Rudra" -> Color(0xFFEF4444)
            else -> Color(0xFF2EE6A8)
        }
        else -> Color(0xFF38BDF8)
    }

    val primaryColor by animateColorAsState(targetPrimary, tween(400), label = "p_col")
    val secondaryColor by animateColorAsState(targetSecondary, tween(400), label = "s_col")

    val inf = rememberInfiniteTransition(label = "orb_inf")
    val phase by inf.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(3000, easing = LinearEasing), RepeatMode.Restart),
        label = "phase"
    )
    val spin by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(7200, easing = LinearEasing), RepeatMode.Restart),
        label = "spin"
    )
    val breathe by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2300, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathe"
    )

    val activeRipple = state == VState.USER_SPEAKING || state == VState.ASSISTANT_SPEAKING

    Canvas(modifier = modifier) {
        when (orbStyle) {
            "NEURAL_MESH_HUD" -> drawNeuralMeshHudOrb(primaryColor, secondaryColor, lvl, phase, spin, breathe, state, activeRipple, isDark)
            "QUANTUM_SPECTRUM_HUD" -> drawQuantumSpectrumHudOrb(primaryColor, secondaryColor, lvl, phase, spin, breathe, state, activeRipple, isDark)
            "ARC_MATRIX_HUD" -> drawArcMatrixHudOrb(primaryColor, secondaryColor, lvl, phase, spin, breathe, state, activeRipple, isDark)
            else -> drawDotGlobeHudOrb(primaryColor, secondaryColor, lvl, phase, spin, breathe, state, activeRipple, isDark)
        }
        if (scanY != null) {
            drawHoloScanBeam(secondaryColor, scanY)
        }
    }
}

private fun DrawScope.drawHoloScanBeam(c: Color, scanNorm: Float) {
    val r = size.minDimension / 2f * 0.72f
    val y = center.y + scanNorm * r * 0.85f
    val halfW = sqrt((r * r - (y - center.y) * (y - center.y)).coerceAtLeast(0f))
    if (halfW > 8f) {
        drawLine(
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, c.copy(alpha = 0.75f), Color.White.copy(alpha = 0.9f), c.copy(alpha = 0.75f), Color.Transparent),
                startX = center.x - halfW,
                endX = center.x + halfW
            ),
            start = Offset(center.x - halfW, y),
            end = Offset(center.x + halfW, y),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

// ============================================================================
// STYLE 1: 3D Dot-Globe HUD (Archer / Jarvis)
// ============================================================================
private fun DrawScope.drawDotGlobeHudOrb(
    c1: Color,
    c2: Color,
    lvl: Float,
    phase: Float,
    spin: Float,
    breathe: Float,
    state: VState,
    rippling: Boolean,
    isDark: Boolean
) {
    val c = center
    val baseR = size.minDimension / 2f * 0.62f
    val r = baseR * (1f + 0.035f * breathe + 0.22f * lvl)

    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(c2.copy(alpha = if (isDark) 0.34f else 0.22f), c1.copy(alpha = if (isDark) 0.16f else 0.10f), Color.Transparent),
            center = c,
            radius = r * 1.55f
        ),
        radius = r * 1.55f,
        center = c
    )

    val outerR = r * 1.18f
    drawCircle(color = c1.copy(alpha = if (isDark) 0.22f else 0.28f), radius = outerR, center = c, style = Stroke(width = 1.dp.toPx()))
    rotate(degrees = spin * (if (state == VState.PROCESSING) 1.8f else 0.85f), pivot = c) {
        for (i in 0 until 4) {
            drawArc(
                color = if (i % 2 == 0) c2.copy(alpha = 0.85f) else c1.copy(alpha = 0.65f),
                startAngle = i * 90f + 12f,
                sweepAngle = if (rippling) 44f else 30f,
                useCenter = false,
                topLeft = c - Offset(outerR, outerR),
                size = Size(outerR * 2f, outerR * 2f),
                style = Stroke(width = (2.2f + lvl * 1.8f).dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }

    val innerHudR = r * 1.07f
    rotate(degrees = -spin * 1.15f, pivot = c) {
        for (t in 0 until 24) {
            val ang = (t * 15.0 * PI / 180.0).toFloat()
            val tickLen = if (t % 3 == 0) 6.dp.toPx() else 3.dp.toPx()
            val p1 = c + Offset(cos(ang) * (innerHudR - tickLen), sin(ang) * (innerHudR - tickLen))
            val p2 = c + Offset(cos(ang) * innerHudR, sin(ang) * innerHudR)
            drawLine(color = c2.copy(alpha = if (t % 3 == 0) 0.65f else 0.28f), start = p1, end = p2, strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
        }
    }

    val rotY = (spin * PI / 180.0).toFloat()
    val rotX = 0.34f + 0.10f * sin(phase)
    val cosY = cos(rotY); val sinY = sin(rotY)
    val cosX = cos(rotX); val sinX = sin(rotX)
    val dotBasePx = (2.1f + lvl * 1.1f).dp.toPx()

    for (d in GlobeMeshCache.dots) {
        val wave = if (rippling) 1f + lvl * 0.18f * sin(d.lat * 5.5f + phase * 2.2f) else 1f
        val x0 = d.x * wave; val y0 = d.y * wave; val z0 = d.z * wave
        val x1 = x0 * cosY + z0 * sinY
        val z1 = -x0 * sinY + z0 * cosY
        val y2 = y0 * cosX - z1 * sinX
        val z2 = y0 * sinX + z1 * cosX

        val depth = ((z2 + 1.15f) / 2.3f).coerceIn(0.08f, 1f)
        val persp = 0.86f + 0.24f * depth
        val sx = c.x + x1 * r * persp
        val sy = c.y + y2 * r * persp
        val dotCol = if (d.lat > 0f) c2 else c1
        val alpha = (0.14f + 0.86f * depth * depth).coerceIn(0.12f, 1f)
        val dotR = dotBasePx * (0.45f + 0.78f * depth)

        if (depth > 0.72f) {
            drawCircle(color = dotCol.copy(alpha = alpha * 0.28f), radius = dotR * 2.1f, center = Offset(sx, sy))
        }
        drawCircle(
            color = if (depth > 0.86f && rippling) Color.White.copy(alpha = alpha * 0.92f) else dotCol.copy(alpha = alpha),
            radius = dotR,
            center = Offset(sx, sy)
        )
    }

    val coreR = r * (0.19f + 0.14f * lvl + 0.03f * breathe)
    drawCircle(
        brush = Brush.radialGradient(colors = listOf(Color.White.copy(alpha = 0.90f), c2.copy(alpha = 0.70f), Color.Transparent), center = c, radius = coreR * 2.1f),
        radius = coreR * 2.1f,
        center = c
    )
}

// ============================================================================
// STYLE 2: Neural Mesh HUD (3D Constellation / Synapse Web)
// ============================================================================
private fun DrawScope.drawNeuralMeshHudOrb(
    c1: Color,
    c2: Color,
    lvl: Float,
    phase: Float,
    spin: Float,
    breathe: Float,
    state: VState,
    rippling: Boolean,
    isDark: Boolean
) {
    val c = center
    val baseR = size.minDimension / 2f * 0.62f
    val r = baseR * (1f + 0.03f * breathe + 0.20f * lvl)

    drawCircle(
        brush = Brush.radialGradient(
            listOf(c1.copy(alpha = if (isDark) 0.30f else 0.18f), c2.copy(alpha = 0.12f), Color.Transparent),
            center = c,
            radius = r * 1.55f
        ),
        radius = r * 1.55f,
        center = c
    )

    val outerR = r * 1.18f
    rotate(degrees = -spin * 0.7f, pivot = c) {
        for (i in 0 until 6) {
            drawArc(
                color = if (i % 2 == 0) c1.copy(alpha = 0.78f) else c2.copy(alpha = 0.55f),
                startAngle = i * 60f + 10f,
                sweepAngle = 28f,
                useCenter = false,
                topLeft = c - Offset(outerR, outerR),
                size = Size(outerR * 2f, outerR * 2f),
                style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }

    val rotY = (spin * PI / 180.0).toFloat()
    val rotX = 0.42f + 0.14f * cos(phase)
    val cosY = cos(rotY); val sinY = sin(rotY)
    val cosX = cos(rotX); val sinX = sin(rotX)

    val proj = Array(GlobeMeshCache.neuralNodes.size) { Offset.Zero }
    val depths = FloatArray(GlobeMeshCache.neuralNodes.size)

    for (idx in GlobeMeshCache.neuralNodes.indices) {
        val d = GlobeMeshCache.neuralNodes[idx]
        val pulseScale = if (rippling) 1f + lvl * 0.16f * sin(idx * 0.7f + phase * 2.5f) else 1f
        val x0 = d.x * pulseScale; val y0 = d.y * pulseScale; val z0 = d.z * pulseScale
        val x1 = x0 * cosY + z0 * sinY
        val z1 = -x0 * sinY + z0 * cosY
        val y2 = y0 * cosX - z1 * sinX
        val z2 = y0 * sinX + z1 * cosX
        val depth = ((z2 + 1.15f) / 2.3f).coerceIn(0.08f, 1f)
        val persp = 0.85f + 0.25f * depth
        proj[idx] = Offset(c.x + x1 * r * persp, c.y + y2 * r * persp)
        depths[idx] = depth
    }

    val edgeW = (1.1f + lvl * 0.9f).dp.toPx()
    for ((idx, edge) in GlobeMeshCache.neuralEdges.withIndex()) {
        val dAvg = (depths[edge.first] + depths[edge.second]) * 0.5f
        if (dAvg < 0.22f) continue
        val fire = if (state == VState.PROCESSING || rippling) {
            0.5f + 0.5f * sin(phase * 3f + idx * 0.45f)
        } else 0.35f
        val alpha = (dAvg * (0.28f + 0.50f * fire)).coerceIn(0.08f, 0.85f)
        drawLine(
            color = (if (idx % 2 == 0) c2 else c1).copy(alpha = alpha),
            start = proj[edge.first],
            end = proj[edge.second],
            strokeWidth = edgeW,
            cap = StrokeCap.Round
        )
    }

    val nodePx = (2.6f + lvl * 1.3f).dp.toPx()
    for (idx in proj.indices) {
        val depth = depths[idx]
        val pt = proj[idx]
        val col = if (idx % 3 == 0) c2 else c1
        val alpha = (0.18f + 0.82f * depth).coerceIn(0.15f, 1f)
        val nr = nodePx * (0.45f + 0.70f * depth)
        if (depth > 0.70f) {
            drawCircle(col.copy(alpha = alpha * 0.30f), radius = nr * 2.2f, center = pt)
        }
        drawCircle(if (depth > 0.84f) Color.White.copy(alpha = alpha) else col.copy(alpha = alpha), radius = nr, center = pt)
    }

    drawCircle(
        brush = Brush.radialGradient(listOf(Color.White.copy(alpha = 0.85f), c1.copy(alpha = 0.55f), Color.Transparent), center = c, radius = r * 0.34f),
        radius = r * 0.34f,
        center = c
    )
}

// ============================================================================
// STYLE 3: Quantum Spectrum HUD (Radar Sweep + 360° Digital Audio Equalizer)
// ============================================================================
private fun DrawScope.drawQuantumSpectrumHudOrb(
    c1: Color,
    c2: Color,
    lvl: Float,
    phase: Float,
    spin: Float,
    breathe: Float,
    state: VState,
    rippling: Boolean,
    isDark: Boolean
) {
    val c = center
    val baseR = size.minDimension / 2f * 0.62f
    val r = baseR * (1f + 0.03f * breathe + 0.16f * lvl)

    drawCircle(
        brush = Brush.radialGradient(
            listOf(c2.copy(alpha = if (isDark) 0.32f else 0.20f), c1.copy(alpha = 0.10f), Color.Transparent),
            center = c,
            radius = r * 1.55f
        ),
        radius = r * 1.55f,
        center = c
    )

    for (k in 1..3) {
        drawCircle(
            color = c1.copy(alpha = (0.14f + k * 0.08f)),
            radius = r * (0.34f * k),
            center = c,
            style = Stroke(width = 1.dp.toPx())
        )
    }

    rotate(degrees = spin * (if (state == VState.PROCESSING) 2.2f else 1.25f), pivot = c) {
        drawArc(
            brush = Brush.sweepGradient(
                listOf(Color.Transparent, Color.Transparent, c2.copy(alpha = 0.14f), c2.copy(alpha = 0.52f)),
                center = c
            ),
            startAngle = 280f,
            sweepAngle = 80f,
            useCenter = true,
            topLeft = c - Offset(r * 0.98f, r * 0.98f),
            size = Size(r * 1.96f, r * 1.96f)
        )
    }

    val barCount = 44
    val innerBarR = r * 0.96f
    val barW = 2.2.dp.toPx()
    for (i in 0 until barCount) {
        val ang = (i.toFloat() / barCount) * (2f * PI).toFloat()
        val harmonic = abs(sin(ang * 4f + phase * 2.4f) * cos(ang * 2f - phase * 1.6f))
        val amp = (if (rippling) 0.14f + lvl * 0.34f else 0.07f + breathe * 0.05f) * (0.45f + 0.95f * harmonic)
        val barLen = r * amp
        val p1 = c + Offset(cos(ang) * innerBarR, sin(ang) * innerBarR)
        val p2 = c + Offset(cos(ang) * (innerBarR + barLen), sin(ang) * (innerBarR + barLen))
        drawLine(
            color = if (i % 2 == 0) c2.copy(alpha = 0.90f) else c1.copy(alpha = 0.80f),
            start = p1,
            end = p2,
            strokeWidth = barW,
            cap = StrokeCap.Round
        )
    }

    rotate(degrees = spin * 0.9f, pivot = c) {
        drawOval(
            color = c2.copy(alpha = 0.55f),
            topLeft = c - Offset(r * 0.72f, r * 0.30f),
            size = Size(r * 1.44f, r * 0.60f),
            style = Stroke(width = 1.5.dp.toPx())
        )
    }
    rotate(degrees = -spin * 1.2f + 60f, pivot = c) {
        drawOval(
            color = c1.copy(alpha = 0.55f),
            topLeft = c - Offset(r * 0.72f, r * 0.30f),
            size = Size(r * 1.44f, r * 0.60f),
            style = Stroke(width = 1.5.dp.toPx())
        )
    }

    val coreR = r * (0.24f + 0.12f * lvl)
    drawCircle(
        brush = Brush.radialGradient(listOf(Color.White, c2, c1.copy(alpha = 0.7f), Color.Transparent), center = c, radius = coreR * 1.8f),
        radius = coreR * 1.8f,
        center = c
    )
}

// ============================================================================
// STYLE 4: Arc Matrix HUD (Jarvis / F.R.I.D.A.Y. Digital Reactor Core)
// ============================================================================
private fun DrawScope.drawArcMatrixHudOrb(
    c1: Color,
    c2: Color,
    lvl: Float,
    phase: Float,
    spin: Float,
    breathe: Float,
    state: VState,
    rippling: Boolean,
    isDark: Boolean
) {
    val c = center
    val baseR = size.minDimension / 2f * 0.62f
    val r = baseR * (1f + 0.03f * breathe + 0.20f * lvl)

    drawCircle(
        brush = Brush.radialGradient(
            listOf(c2.copy(alpha = if (isDark) 0.36f else 0.24f), c1.copy(alpha = 0.14f), Color.Transparent),
            center = c,
            radius = r * 1.6f
        ),
        radius = r * 1.6f,
        center = c
    )

    val ringSpecs = listOf(
        Triple(1.18f, 1.0f, 3.0f),
        Triple(1.02f, -1.5f, 2.4f),
        Triple(0.84f, 2.0f, 2.0f)
    )
    ringSpecs.forEachIndexed { idx, (mult, dir, widthDp) ->
        val rr = r * mult
        val speedBoost = if (state == VState.PROCESSING) 1.7f else 1.0f
        rotate(degrees = spin * dir * speedBoost + idx * 45f, pivot = c) {
            val segs = if (idx == 0) 6 else 8
            val step = 360f / segs
            for (s in 0 until segs) {
                drawArc(
                    color = if ((s + idx) % 2 == 0) c2.copy(alpha = 0.88f) else c1.copy(alpha = 0.70f),
                    startAngle = s * step + 6f,
                    sweepAngle = step * (if (rippling) 0.62f else 0.48f),
                    useCenter = false,
                    topLeft = c - Offset(rr, rr),
                    size = Size(rr * 2f, rr * 2f),
                    style = Stroke(width = (widthDp + lvl * 1.4f).dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
    }

    val hexR = r * (0.64f + 0.06f * lvl)
    rotate(degrees = -spin * 0.65f, pivot = c) {
        val hex = Path()
        for (i in 0 until 6) {
            val a = (i * 60.0 * PI / 180.0).toFloat()
            val pt = c + Offset(cos(a) * hexR, sin(a) * hexR)
            if (i == 0) hex.moveTo(pt.x, pt.y) else hex.lineTo(pt.x, pt.y)
            drawCircle(c2.copy(alpha = 0.90f), radius = 3.dp.toPx(), center = pt)
        }
        hex.close()
        drawPath(hex, color = c1.copy(alpha = 0.72f), style = Stroke(width = 1.6.dp.toPx()))
    }

    val matrixR = r * 0.44f
    for (i in 0 until 12) {
        val a = (i * 30.0 * PI / 180.0).toFloat() + phase * 0.6f
        val pt = c + Offset(cos(a) * matrixR, sin(a) * matrixR)
        val glow = 0.45f + 0.55f * abs(sin(phase * 2f + i * 0.5f))
        drawCircle(
            color = if (i % 2 == 0) c2.copy(alpha = glow) else Color.White.copy(alpha = glow * 0.85f),
            radius = (2.0f + lvl * 1.3f).dp.toPx(),
            center = pt
        )
    }

    val coreR = r * (0.25f + 0.14f * lvl + 0.03f * breathe)
    drawCircle(
        brush = Brush.radialGradient(listOf(Color.White, c2.copy(alpha = 0.90f), c1.copy(alpha = 0.55f), Color.Transparent), center = c, radius = coreR * 1.9f),
        radius = coreR * 1.9f,
        center = c
    )
}
