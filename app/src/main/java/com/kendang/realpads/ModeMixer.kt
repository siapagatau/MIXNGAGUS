package com.kendang.realpads

import android.content.Context
import android.media.AudioManager
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendang.realpads.skin.MixerBridge
import com.kendang.realpads.skin.SkinUiState
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------------------------------------------------
// MODE MIXER: 4 strip tetap (MIC, YOUTUBE, AUDIO app lain, MASTER), disusun seperti mixer meja. Dari atas:
//   saklar sumber -> knob EQ / kirim efek -> tombol efek (ketuk = ON/OFF, tekan lama = setelan)
//   -> fader + meter peak-hold -> nilai dB -> MUTE / SOLO -> pelat nama (ketuk = warna).
// Di atas strip: tab tampilan, RINGKAS (sembunyikan knob & tombol efek), dan SCENE Nyanyi / MC / Musik (ketuk = pakai, tekan lama = simpan).
// ---------------------------------------------------------------------------------------------------------------------

private const val MIC = 0
private const val YT = 1
private const val APPS = 2
private const val MASTER = 3

private val Names = listOf("MIC", "YOUTUBE", "AUDIO", "MASTER")
private val Sources = listOf("Mic HP", "Pemutar", "App lain", "Speaker")
private val FxLabels = listOf("EQ", "Komp", "Gate", "Reverb", "Delay")
private val FxShort = listOf("EQ", "CMP", "GATE", "REV", "DLY")
private fun fxShort(i: Int, j: Int) = if (i == MIC && j == 4) "ECHO" else FxShort[j]
private val TabNames = listOf("Semua", "Vokal", "Musik", "Lainnya")

private const val STRIP_H = 720
private const val COMPACT_H = 400
private val SceneNames = listOf("Nyanyi", "MC", "Musik")
private const val KNOB_H = 64
private const val FX_H = 34
private const val STRIP_MAX_W = 180

private val Red = Color(0xFFE05050)
private val Gold = Color(0xFFE0C040)

private fun mixPrefs(c: Context) = c.getSharedPreferences("mix_label", Context.MODE_PRIVATE)

/** Warna label channel pilihan pengguna (tersimpan). */
private object MixLabel {
    val defaults = listOf(0xFF465A74, 0xFF74404A, 0xFF33646E, 0xFF6E6438).map { Color(it) }
    var colors by mutableStateOf(defaults)
        private set
    var names by mutableStateOf(Names)
        private set
    var subs by mutableStateOf(Sources)
        private set
    var icons by mutableStateOf(List(4) { "" })
        private set
    fun title(i: Int) = "${icons[i]} ${names[i]}".trim()
    fun setIdentity(c: Context, i: Int, name: String, sub: String, icon: String, color: Color) {
        val n = name.trim().ifEmpty { Names[i] }
        names = names.toMutableList().also { it[i] = n }
        subs = subs.toMutableList().also { it[i] = sub.trim() }
        icons = icons.toMutableList().also { it[i] = icon }
        mixPrefs(c).edit().putString("n$i", n).putString("s$i", sub.trim()).putString("i$i", icon).apply()
        set(c, i, color)
    }
    private var loaded = false
    fun load(c: Context) {
        if (loaded) return
        val p = mixPrefs(c)
        colors = defaults.mapIndexed { i, d -> Color(p.getInt("c$i", d.toArgb())) }
        names = Names.mapIndexed { i, d -> p.getString("n$i", d) ?: d }
        subs = Sources.mapIndexed { i, d -> p.getString("s$i", d) ?: d }
        icons = List(4) { p.getString("i$it", "") ?: "" }
        loaded = true
    }
    fun set(c: Context, i: Int, color: Color) {
        colors = colors.toMutableList().also { it[i] = color }
        mixPrefs(c).edit().putInt("c$i", color.toArgb()).apply()
    }
}

/** Mute / Solo untuk MIC, YOUTUBE, AUDIO app lain. MASTER memakai mute volume sistem. */
private object Ms {
    var mute by mutableStateOf(setOf<Int>())
        private set
    var solo by mutableStateOf(setOf<Int>())
        private set
    var micCut = false
        private set
    private var micWasOn = false
    var appsCut = false
        private set
    private var appsForcedOn = false   // EQ AUDIO dinyalakan hanya demi mute -> dimatikan lagi saat mute dilepas

    /** true = EQ AUDIO sedang menyala hanya karena mute, bukan pilihan pengguna. */
    val eqForced get() = appsCut && appsForcedOn

    fun keepEq() { appsForcedOn = false }

    fun off(i: Int) = i in mute || (solo.isNotEmpty() && i !in solo)
    val any get() = mute.isNotEmpty() || solo.isNotEmpty()

    fun toggleMute(i: Int, ui: SkinUiState, bridge: MixerBridge) {
        mute = if (i in mute) mute - i else mute + i
        apply(ui, bridge)
    }

    fun toggleSolo(i: Int, ui: SkinUiState, bridge: MixerBridge) {
        solo = if (i in solo) solo - i else solo + i
        apply(ui, bridge)
    }

    /** Sumber dihidupkan lagi dari tempat lain -> strip ini tidak boleh tetap tertulis mute. */
    fun release(i: Int, ui: SkinUiState, bridge: MixerBridge) {
        mute = mute - i
        if (solo.isNotEmpty()) solo = solo + i
        apply(ui, bridge)
    }

    fun clear(ui: SkinUiState, bridge: MixerBridge) {
        mute = emptySet()
        solo = emptySet()
        apply(ui, bridge)
    }

    fun apply(ui: SkinUiState, bridge: MixerBridge) {
        // MIC. Keadaan engine dibaca langsung: saklar mic bersifat "balik", jadi tidak boleh dikirim dua kali.
        if (off(MIC) && !micCut) {
            micCut = true
            micWasOn = AudioEngine.nativeIsRunning()
            if (micWasOn) bridge.setToggle("mic.toggle", false)
        } else if (!off(MIC) && micCut) {
            micCut = false
            if (micWasOn && !AudioEngine.nativeIsRunning()) bridge.setToggle("mic.toggle", true)
        }

        ChUi.ytMuted = off(YT)
        YtReverb.pushVol()

        // AUDIO app lain: hanya bisa dibisukan lewat efek global, yang tidak dipakai selama mode YOUTUBE.
        val cutApps = off(APPS) && !YtUi.mode
        if (cutApps && !appsCut) {
            appsCut = true
            appsForcedOn = ui.toggles["eqaudio.toggle"] != true
            GlobalEqEngine.setMuteDb(-96f)
            if (appsForcedOn) bridge.setToggle("eqaudio.toggle", true)
        } else if (!cutApps && appsCut) {
            appsCut = false
            GlobalEqEngine.setMuteDb(0f)
            if (appsForcedOn && ui.toggles["eqaudio.toggle"] == true) bridge.setToggle("eqaudio.toggle", false)
            appsForcedOn = false
        }
    }
}

/**
 * SCENE: simpan / panggil cepat fader, saklar, dan SEMUA knob efek (reverb, echo, EQ mic, EQ AUDIO, kompresor, EQ 31 band,
 * reverb / delay YouTube). MASTER (volume sistem) dan saklar MIC sengaja TIDAK ikut, supaya memanggil scene tidak tiba-tiba
 * mengeraskan speaker atau menyalakan mic (feedback). FX (BERSIH SOUND, FX RACK, PARAMETRIC) tidak ikut.
 */
/** Riwayat Urungkan / Ulangi (selama aplikasi hidup, maksimal 50 langkah). */
private object History {
    private var list by mutableStateOf(listOf<String>())
    private var pos by mutableIntStateOf(-1)
    private var appliedAt = 0L
    val canUndo get() = pos > 0
    val canRedo get() = pos < list.lastIndex
    fun push(s: String) {
        if (s == list.getOrNull(pos)) return
        // Perubahan sesaat setelah undo/redo = hasil penerapan, bukan langkah baru.
        if (System.currentTimeMillis() - appliedAt < 1500) {
            list = list.toMutableList().also { it[pos] = s }
            return
        }
        list = (list.take(pos + 1) + s).takeLast(50)
        pos = list.lastIndex
    }
    fun step(d: Int): String? {
        val next = list.getOrNull(pos + d) ?: return null
        pos += d
        appliedAt = System.currentTimeMillis()
        return next
    }
}

private object MixScene {
    const val COUNT = 3
    private val values: List<String> = listOf(
        "mic.volume", "mic.gate", "eqmic.low", "eqmic.mid", "eqmic.high",
        "reverb.wet", "reverb.dry", "reverb.width", "reverb.damp", "reverb.room", "reverb.cess",
        "echo.delay", "echo.feedback", "echo.mix",
        MicFx.COMP_THRESH, MicFx.COMP_RATIO, MicFx.COMP_ATTACK, MicFx.COMP_RELEASE, MicFx.COMP_GAIN,
        "eqaudio.gain", "eqaudio.sub", "eqaudio.low", "eqaudio.mid", "eqaudio.high",
        Eq31.gainFn(Eq31.LEFT), Eq31.gainFn(Eq31.RIGHT)
    ) + Comp.VALUE_FUNCTIONS + (0..1).flatMap { side -> (0 until Eq31.BANDS).map { Eq31.fn(side, it) } }
    private val toggles = listOf(
        "eqmic.toggle", MicFx.COMP_TOGGLE, "reverb.toggle", "echo.toggle", "eqaudio.toggle", Comp.TOGGLE, Eq31.TOGGLE
    )
    var names by mutableStateOf(SceneNames)
        private set
    fun rename(c: Context, list: List<String>) {
        names = list.mapIndexed { n, v -> v.trim().ifEmpty { SceneNames[n] } }
        val e = mixPrefs(c).edit()
        names.forEachIndexed { n, v -> e.putString("sceneName$n", v) }
        e.apply()
    }
    var saved by mutableStateOf(setOf<Int>())
        private set
    var last by mutableIntStateOf(-1)
        private set
    private var loaded = false

    fun load(c: Context) {
        if (loaded) return
        names = SceneNames.mapIndexed { n, d -> mixPrefs(c).getString("sceneName$n", d) ?: d }
        saved = (0 until COUNT).filter { mixPrefs(c).contains("scene$it") }.toSet()
        loaded = true
    }

    fun save(c: Context, n: Int, ui: SkinUiState) {
        mixPrefs(c).edit().putString("scene$n", snapshot(ui)).apply()
        saved = saved + n
        last = n
    }

    fun snapshot(ui: SkinUiState): String {
        val parts = ArrayList<String>()
        for (k in values) ui.values[k]?.let { parts += "$k=$it" }
        for (k in toggles) {
            val isOn = ui.toggles[k] == true && !(k == "eqaudio.toggle" && Ms.eqForced)
            parts += "$k=${if (isOn) 1 else 0}"
        }
        parts += "yt=${ChUi.ytKnob}"
        val fx = SysReverbUi.s
        parts += "ytRev=${fx.gain}"
        parts += "ytDly=${fx.delayGain}"
        parts += "ytRevOn=${if (fx.reverbOn) 1 else 0}"
        parts += "ytDlyOn=${if (fx.echoOn) 1 else 0}"
        return parts.joinToString(";")
    }

    fun raw(c: Context, n: Int) = mixPrefs(c).getString("scene$n", null)
    fun mark(n: Int) { last = n }

    fun recall(c: Context, n: Int, ui: SkinUiState, bridge: MixerBridge, ytFx: Boolean) {
        restore(c, mixPrefs(c).getString("scene$n", null) ?: return, ui, bridge, ytFx)
        last = n
    }

    fun restore(c: Context, raw: String, ui: SkinUiState, bridge: MixerBridge, ytFx: Boolean) {
        val map = raw.split(';').mapNotNull {
            val p = it.split('=')
            if (p.size == 2) p[1].toFloatOrNull()?.let { v -> p[0] to v } else null
        }.toMap()
        // Mute / Solo sengaja dibiarkan: melepasnya bisa menyalakan mic tiba-tiba.
        // Hanya yang berubah yang dikirim (EQ 31 band = puluhan nilai).
        for (k in values) map[k]?.let { if (ui.values[k] != it) bridge.setValue(k, it) }
        for (k in toggles) map[k]?.let { v ->
            // Selama AUDIO di-mute, EQ AUDIO harus tetap menyala.
            if (k == "eqaudio.toggle" && Ms.appsCut) return@let
            val want = v > 0.5f
            if (k == "eqaudio.toggle" && want) Ms.keepEq()
            if ((ui.toggles[k] == true) != want) bridge.setToggle(k, want)
        }
        map["yt"]?.let { ChUi.setYtKnob(c, it) }
        val gain = map["ytRev"]
        val delayGain = map["ytDly"]
        if (gain != null && delayGain != null) SysReverbUi.update(c) { it.copy(gain = gain, delayGain = delayGain) }
        // Saklar reverb / delay YouTube hanya diterapkan bila pemutarnya aktif, supaya scene tidak membuka YouTube sendiri.
        if (ytFx) {
            map["ytRevOn"]?.let { YtReverb.setReverb(c, it > 0.5f) }
            map["ytDlyOn"]?.let { YtReverb.setDelay(c, it > 0.5f) }
        }
    }
}

/** Ketuk dan tekan-lama; dipakai tombol di bawah. */
@Composable
private fun Modifier.press(enabled: Boolean, onTap: () -> Unit, onHold: (() -> Unit)? = null): Modifier {
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onHold)
    if (!enabled) return this
    return pointerInput(onHold != null) {
        detectTapGestures(
            onTap = { tap() },
            onLongPress = if (onHold != null) ({ hold?.invoke() }) else null
        )
    }
}

@Composable
private fun Btn(
    label: String, modifier: Modifier, on: Boolean = false, onColor: Color = ThemeState.accentColor,
    enabled: Boolean = true, onHold: (() -> Unit)? = null, tap: () -> Unit
) {
    Box(
        modifier
            .background(if (on) onColor else PanelColor, BtnShape)
            .press(enabled, tap, onHold),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (on) bestTextColorFor(onColor) else if (!enabled) TextDim else Color.White,
            fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1
        )
    }
}

/** Tombol efek: garis hijau = aktif, bingkai warna tema = setelannya sedang terbuka. */
@Composable
private fun FxKey(label: String, active: Boolean, open: Boolean, modifier: Modifier, onPower: () -> Unit, onOpen: () -> Unit) {
    Column(
        modifier
            .background(if (active) PanelColor else BgColor, BtnShape)
            .border(1.dp, if (open) ThemeState.accentColor else Color.Transparent, BtnShape)
            .press(true, onPower, onOpen),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.width(16.dp).height(3.dp).background(if (active) IndicatorGreen else PadColor))
        Text(
            label, color = if (active) Color.White else TextDim, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 2.dp)
        )
    }
}

private class StripKnob(
    val label: String, val value: Float, val bipolar: Boolean, val dim: Boolean,
    val onChange: (Float) -> Unit, val onReset: () -> Unit, val enabled: Boolean = true
)

/** Knob kecil strip: putar mengelilingi pusat (sama dengan knob besar), ketuk dua kali = nilai awal. */
@Composable
private fun MiniKnob(k: StripKnob, modifier: Modifier) {
    var active by remember { mutableStateOf(false) }
    Column(
        modifier.alpha(if (!k.enabled) 0.3f else if (k.dim && !active) 0.55f else 1f),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        KnobDial(
            k.value, k.bipolar, active,
            Modifier.weight(1f).fillMaxWidth().then(
                if (k.enabled) Modifier.knobGesture(k.value, k.onChange, { active = it }, k.onReset) else Modifier
            )
        )
        Text(
            k.label, color = if (active) IndicatorGreen else PadTextColor, fontSize = 11.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false
        )
    }
}

/** Meter LED bersegmen. */
@Composable
private fun PeakMeter(level: () -> Float, modifier: Modifier) {
    val latest by rememberUpdatedState(level)
    var now by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            now = latest().coerceIn(0f, 1f)
            delay(50)
        }
    }
    Canvas(modifier) {
        val n = 28
        val gap = 1.dp.toPx()
        val h = (size.height - gap * (n - 1)) / n
        val radius = CornerRadius(1.dp.toPx())
        val lit = (now * n).roundToInt()
        for (i in 0 until n) {
            val c = when {
                i < n * 0.6f -> IndicatorGreen
                i < n * 0.85f -> Color(0xFFFFD43B)
                else -> Color(0xFFFF4B4B)
            }
            // Segmen mati tetap berwarna redup, seperti LED asli.
            drawRoundRect(
                if (i < lit) c else c.copy(alpha = 0.14f),
                topLeft = Offset(0f, size.height - (i + 1) * h - i * gap),
                size = Size(size.width, h), cornerRadius = radius
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ModeMixerSection(
    ui: SkinUiState, bridge: MixerBridge, opacity: Float, onSysReverbToggle: () -> Unit,
    modifier: Modifier = Modifier, floating: Boolean = false
) {
    val ctx = LocalContext.current.applicationContext
    remember {
        ChUi.ensureLoaded(ctx); SysReverbUi.ensureLoaded(ctx); Eq31Ui.ensureLoaded(ctx)
        CompUi.ensureLoaded(ctx); YtUi.ensureLoaded(ctx); MixLabel.load(ctx); MixScene.load(ctx)
    }
    LaunchedEffect(Unit) { while (true) { ChUi.refreshMaster(ctx); delay(350) } }
    var tab by remember { mutableIntStateOf(mixPrefs(ctx).getInt("tab", 0).coerceIn(0, TabNames.lastIndex)) }
    var compact by remember { mutableStateOf(mixPrefs(ctx).getBoolean("compact", false)) }
    var open by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var paint by remember { mutableIntStateOf(-1) }   // channel yang identitasnya sedang diubah
    var renaming by remember { mutableStateOf(false) }
    var typing by remember { mutableIntStateOf(-1) }
    var locked by remember { mutableStateOf(mixPrefs(ctx).getStringSet("lock", emptySet())!!.toSet()) }
    var lastGate by remember { mutableFloatStateOf(0.5f) }
    fun on(key: String) = ui.toggles[key] == true
    val ytFx = !floating && YtUi.mode

    // Mic / EQ AUDIO diubah dari kartu, skin, atau notifikasi -> status mute mengikuti keadaan sebenarnya.
    LaunchedEffect(ui.toggles["mic.toggle"]) {
        if (Ms.micCut && AudioEngine.nativeIsRunning()) Ms.release(MIC, ui, bridge)
    }
    LaunchedEffect(ui.toggles["eqaudio.toggle"]) {
        if (Ms.appsCut && !on("eqaudio.toggle")) Ms.release(APPS, ui, bridge)
    }
    LaunchedEffect(YtUi.mode) { if (Ms.any || Ms.appsCut) Ms.apply(ui, bridge) }

    // null = sumber ini tidak punya efek tersebut; selain itu = sedang nyala atau tidak
    fun fxOn(i: Int, j: Int): Boolean? = when (i to j) {
        MIC to 0 -> on("eqmic.toggle")
        MIC to 1 -> on(MicFx.COMP_TOGGLE)
        MIC to 2 -> (ui.values["mic.gate"] ?: 0f) > 0f
        MIC to 3 -> on("reverb.toggle")
        MIC to 4 -> on("echo.toggle")
        YT to 3 -> if (ytFx) SysReverbUi.s.reverbOn else null
        YT to 4 -> if (ytFx) SysReverbUi.s.echoOn else null
        APPS to 0 -> on("eqaudio.toggle")
        APPS to 1 -> on(Comp.TOGGLE)
        MASTER to 0 -> on(Eq31.TOGGLE)
        else -> null
    }

    fun flip(key: String) = bridge.setToggle(key, !on(key))

    /** Tekan lama baris efek = nyalakan / matikan tanpa membuka setelan. */
    fun fxPower(i: Int, j: Int) {
        when (i to j) {
            MIC to 0 -> flip("eqmic.toggle")
            MIC to 1 -> flip(MicFx.COMP_TOGGLE)
            MIC to 2 -> {
                val g = ui.values["mic.gate"] ?: 0f
                if (g > 0f) { lastGate = g; bridge.setValue("mic.gate", 0f) } else bridge.setValue("mic.gate", lastGate)
            }
            MIC to 3 -> flip("reverb.toggle")
            MIC to 4 -> flip("echo.toggle")
            YT to 3 -> YtReverb.setReverb(ctx, !SysReverbUi.s.reverbOn)
            YT to 4 -> YtReverb.setDelay(ctx, !SysReverbUi.s.echoOn)
            APPS to 0 -> flip("eqaudio.toggle")
            APPS to 1 -> flip(Comp.TOGGLE)
            MASTER to 0 -> flip(Eq31.TOGGLE)
        }
    }

    val shown = when (tab) { 1 -> listOf(MIC, MASTER); 2 -> listOf(YT, APPS, MASTER); else -> listOf(MIC, YT, APPS, MASTER) }
        .filter { !(floating && it == YT) }

    fun knob(label: String, fn: String, toggle: String?, bipolar: Boolean = false) = StripKnob(
        label, ui.values[fn] ?: if (bipolar) 0.5f else 0f, bipolar, toggle != null && !on(toggle),
        { bridge.setValue(fn, it) }, { bridge.resetValues(listOf(fn)) }
    )

    fun ytKnobOf(label: String, delayFx: Boolean): StripKnob {
        val s = SysReverbUi.s
        val d = SysReverbSettings()
        fun put(v: Float) {
            if (ytFx) SysReverbUi.update(ctx) { if (delayFx) it.copy(delayGain = v) else it.copy(gain = v) }
        }
        return StripKnob(
            label, volPosFromKnob(if (delayFx) s.delayGain else s.gain), false, !(if (delayFx) s.echoOn else s.reverbOn),
            { put(volKnobFromPos(it)) }, { put(if (delayFx) d.delayGain else d.gain) }, enabled = ytFx
        )
    }

    val scope = rememberCoroutineScope()
    var fading by remember { mutableStateOf<Job?>(null) }

    // Scene Fade: saklar & efek langsung, level MIC / YOUTUBE / AUDIO bergeser halus.
    fun recallScene(n: Int) {
        fading?.cancel()
        val secs = mixPrefs(ctx).getInt("fade", 0)
        if (secs == 0) { MixScene.recall(ctx, n, ui, bridge, ytFx); return }
        val levels = setOf("mic.volume", "eqaudio.gain", "yt")
        val (fade, now) = (MixScene.raw(ctx, n) ?: return).split(';').partition { it.substringBefore('=') in levels }
        MixScene.restore(ctx, now.joinToString(";"), ui, bridge, ytFx)
        MixScene.mark(n)
        val moves = fade.mapNotNull { part ->
            val k = part.substringBefore('=')
            val to = part.substringAfter('=').toFloatOrNull() ?: return@mapNotNull null
            val from = if (k == "yt") ChUi.ytKnob else ui.values[k] ?: 0.5f
            Triple(k, from, to)
        }
        fading = scope.launch {
            val steps = secs * 20
            for (step in 1..steps) {
                delay(50)
                for ((k, from, to) in moves) {
                    val v = from + (to - from) * step / steps
                    if (k == "yt") ChUi.setYtKnob(ctx, v) else bridge.setValue(k, v)
                }
            }
        }
    }

    // Menyimpan di tengah fade dulu menangkap nilai setengah jalan.
    fun saveScene(n: Int) {
        if (fading?.isActive == true) {
            fading?.cancel()
            MixScene.restore(ctx, MixScene.raw(ctx, MixScene.last) ?: "", ui, bridge, ytFx)
        }
        MixScene.save(ctx, n, ui)
    }

    val am = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }

    fun setFader(i: Int, p: Float) {
        if ("$i" in locked) return
        fading?.cancel() // sentuhan tangan selalu menang
        when (i) {
            MIC -> bridge.setValue("mic.volume", volKnobFromPos(p))
            YT -> ChUi.setYtKnob(ctx, volKnobFromPos(p))
            APPS -> bridge.setValue("eqaudio.gain", p)
            else -> {
                // Volume HP bertingkat: di atas dasar selalu minimal 1 tingkat, senyap hanya bila mentok.
                val max = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                ChUi.setMasterKnob(ctx, if (p <= 0.01f) 0f else ceil(p * max) / max)
            }
        }
    }

    // Cari posisi fader yang menghasilkan dB yang diketik.
    fun setDb(i: Int, target: Float) {
        if (i == MASTER) { setFader(i, (target / 100f).coerceIn(0f, 1f)); return }
        var lo = 0f
        var hi = 1f
        repeat(24) {
            val m = (lo + hi) / 2
            val db = if (i == APPS) GlobalEqEngine.gainKnobToDb(m) else volDbFromKnob(volKnobFromPos(m))
            if (db.toFloat() < target) lo = m else hi = m
        }
        setFader(i, hi)
    }

    fun travel(d: Int) {
        val raw = History.step(d) ?: return
        fading?.cancel()
        MixScene.restore(ctx, raw, ui, bridge, ytFx)
        raw.substringAfter("master=", "").substringBefore(';').toFloatOrNull()?.let { ChUi.setMasterKnob(ctx, it) }
    }

    LaunchedEffect(Unit) {
        delay(800) // tunggu nilai awal termuat
        snapshotFlow { MixScene.snapshot(ui) + ";master=${ChUi.masterLevel}" }
            .collectLatest { delay(600); History.push(it) }
    }

    fun knobsOf(i: Int): List<StripKnob> = when (i) {
        MIC -> listOf(
            knob("HI", "eqmic.high", "eqmic.toggle", true), knob("MID", "eqmic.mid", "eqmic.toggle", true),
            knob("LOW", "eqmic.low", "eqmic.toggle", true), knob("GATE", "mic.gate", null),
            knob("REV", "reverb.wet", "reverb.toggle"), knob("ECHO", "echo.mix", "echo.toggle")
        )
        YT -> listOf(ytKnobOf("REV", false), ytKnobOf("DLY", true))
        APPS -> listOf(
            knob("HI", "eqaudio.high", "eqaudio.toggle", true), knob("MID", "eqaudio.mid", "eqaudio.toggle", true),
            knob("LOW", "eqaudio.low", "eqaudio.toggle", true), knob("SUB", "eqaudio.sub", "eqaudio.toggle", true)
        )
        else -> listOf(
            knob("KIRI", Eq31.gainFn(Eq31.LEFT), Eq31.TOGGLE, true), knob("KANAN", Eq31.gainFn(Eq31.RIGHT), Eq31.TOGGLE, true)
        )
    }

    // Jumlah baris sama untuk semua strip yang tampil, supaya fadernya sejajar.
    val knobRows = shown.maxOf { (knobsOf(it).size + 1) / 2 }
    val fxRows = shown.maxOf { i -> (FxLabels.indices.count { fxOn(i, it) != null } + 1) / 2 }

    MixSection("MIXER", false, null, opacity, modifier, fill = false, trailing = {
        HeaderIcon(Icons.AutoMirrored.Rounded.Undo, "Urungkan", History.canUndo) { travel(-1) }
        HeaderIcon(Icons.AutoMirrored.Rounded.Redo, "Ulangi", History.canRedo) { travel(1) }
    }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            TabNames.forEachIndexed { n, t ->
                Btn(t, Modifier.weight(1f).height(32.dp), on = tab == n) {
                    tab = n; open = null; paint = -1
                    mixPrefs(ctx).edit().putInt("tab", n).apply()
                }
            }
            if (tab != 3) Btn("Ringkas", Modifier.weight(1f).height(32.dp), on = compact) {
                compact = !compact; open = null
                mixPrefs(ctx).edit().putBoolean("compact", compact).apply()
            }
        }
        if (tab == 3) {
            ChannelSection(
                ui, bridge, opacity, onSysReverbToggle, Modifier.fillMaxWidth(), floating,
                hide = setOf(ChUi.K_MASTER, ChUi.K_MIC, ChUi.K_YT, ChUi.K_EQAUDIO, ChUi.K_REVERB, ChUi.K_DELAY, ChUi.K_COMP)
            )
        } else {
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (n in 0 until MixScene.COUNT) {
                    val filled = n in MixScene.saved
                    Btn(
                        if (filled) MixScene.names[n] else "${MixScene.names[n]} +", Modifier.weight(1f).height(34.dp),
                        on = MixScene.last == n,
                        onHold = {
                            saveScene(n)
                            Toast.makeText(ctx, "Scene ${MixScene.names[n]} disimpan", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        if (filled) recallScene(n)
                        else {
                            saveScene(n)
                            Toast.makeText(ctx, "Scene ${MixScene.names[n]} disimpan", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                IconBtn(Icons.Rounded.Edit, "Atur scene", Modifier.width(36.dp).height(34.dp)) { renaming = true }
                Btn("Lepas M/S", Modifier.weight(1.2f).height(34.dp), enabled = Ms.any) { Ms.clear(ui, bridge) }
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = 4.dp
                // Lebar tetap: selalu seukuran 4 channel di portrait, di tab mana pun dan saat landscape.
                val cfg = LocalConfiguration.current
                val portraitW = (minOf(cfg.screenWidthDp, cfg.screenHeightDp) - 32).dp
                val colW = minOf(portraitW, maxWidth).let { (it - gap * 3) / 4 }
                Row(
                    Modifier.fillMaxWidth().height((if (compact) COMPACT_H else STRIP_H).dp),
                    horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
                ) {
                    shown.forEach { i -> key(i) {
                        val yt = YtUi.mode
                        val muted = when (i) {
                            MASTER -> ChUi.masterMuted
                            APPS -> !yt && Ms.off(APPS)
                            else -> Ms.off(i)
                        }
                        val pos = when (i) {
                            MIC -> volPosFromKnob(ui.values["mic.volume"] ?: 0.5f)
                            YT -> volPosFromKnob(ChUi.ytKnob)
                            APPS -> ui.values["eqaudio.gain"] ?: 0.5f
                            else -> ChUi.masterLevel
                        }
                        val db = when (i) {
                            MIC -> volDbFromKnob(ui.values["mic.volume"] ?: 0.5f)
                            YT -> volDbFromKnob(ChUi.ytKnob)
                            APPS -> GlobalEqEngine.gainKnobToDb(pos)
                            else -> volDbFromKnob(ChUi.masterLevel)
                        }
                        val plate = MixLabel.colors[i]
                        Column(
                            Modifier.width(colW).fillMaxHeight()
                                .clip(CardShape)
                                .background(tileBg(CtrlPanelColor, opacity)),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(Modifier.fillMaxWidth().height(4.dp).background(plate))
                            Column(
                                Modifier.fillMaxWidth().weight(1f).padding(3.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                val power = Modifier.fillMaxWidth().height(28.dp)
                                when (i) {
                                    MIC -> {
                                        val live = on("mic.toggle")
                                        Btn(if (live) "MIC ON" else "MIC OFF", power, on = live, onColor = IndicatorGreen) {
                                            val want = !live
                                            if (want && Ms.off(MIC)) Ms.release(MIC, ui, bridge)
                                            if (AudioEngine.nativeIsRunning() != want) bridge.setToggle("mic.toggle", want)
                                        }
                                    }
                                    APPS -> {
                                        val live = on("eqaudio.toggle")
                                        Btn(if (live) "EQ ON" else "EQ OFF", power, on = live, onColor = IndicatorGreen) { flip("eqaudio.toggle") }
                                    }
                                    YT -> Btn(if (yt) "AKTIF" else "MATI", power, on = yt, onColor = IndicatorGreen, enabled = false) {}
                                    else -> Btn("SISTEM", power, enabled = false) {}
                                }
                                if (!compact) {
                                    val knobs = knobsOf(i)
                                    for (r in 0 until knobRows) Row(Modifier.fillMaxWidth().height(KNOB_H.dp)) {
                                        for (c in 0..1) {
                                            val k = knobs.getOrNull(r * 2 + c)
                                            if (k != null) MiniKnob(k, Modifier.weight(1f).fillMaxHeight())
                                            else Spacer(Modifier.weight(1f))
                                        }
                                    }
                                    Box(Modifier.fillMaxWidth().height(1.dp).background(PadLineColor))
                                    val fx = FxLabels.indices.filter { fxOn(i, it) != null }
                                    for (r in 0 until fxRows) Row(
                                        Modifier.fillMaxWidth().height(FX_H.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        for (c in 0..1) {
                                            val j = fx.getOrNull(r * 2 + c)
                                            if (j == null) Spacer(Modifier.weight(1f))
                                            else FxKey(
                                                fxShort(i, j), fxOn(i, j) == true, open == i to j, Modifier.weight(1f).fillMaxHeight(),
                                                onPower = { fxPower(i, j) },
                                                onOpen = { open = if (open == i to j) null else i to j }
                                            )
                                        }
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth().weight(1f).alpha(if (muted) 0.4f else 1f),
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    ChannelFader(pos, ChVolTicks, Modifier.weight(1f).fillMaxHeight(), { p -> setFader(i, p) }, {
                                        if ("$i" !in locked) when (i) {
                                            MIC -> bridge.resetValues(listOf("mic.volume"))
                                            YT -> ChUi.setYtKnob(ctx, 0.5f)
                                            APPS -> bridge.resetValues(listOf("eqaudio.gain"))
                                            else -> ChUi.setMasterKnob(ctx, 0.5f)
                                        }
                                    })
                                    val meter = when (i) { MIC -> "meter.mic"; YT -> "meter.yt"; else -> "meter.output" }
                                    PeakMeter(
                                        { if (muted) 0f else chActivity(ui.meters[meter] ?: 0f) },
                                        Modifier.width(11.dp).fillMaxHeight()
                                    )
                                }
                                Row(
                                    Modifier.fillMaxWidth().height(22.dp).background(BgColor, BtnShape),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        if (muted) "MUTE" else if (i == MASTER) "${(ChUi.masterLevel * 100).roundToInt()}%" else chFmtDb(db), color = if (muted) Red else Color.White,
                                        fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                        fontFamily = FontFamily.Monospace,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.weight(1f).clickable(enabled = "$i" !in locked) { typing = i }
                                    )
                                    Icon(
                                        if ("$i" in locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen, "Kunci fader",
                                        tint = if ("$i" in locked) ThemeState.accentColor else TextDim,
                                        modifier = Modifier.clickable {
                                            locked = if ("$i" in locked) locked - "$i" else locked + "$i"
                                            mixPrefs(ctx).edit().putStringSet("lock", locked).apply()
                                        }.padding(horizontal = 4.dp).size(16.dp)
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    val half = Modifier.weight(1f).height(32.dp)
                                    if (i == MASTER) {
                                        Btn("MUTE", half, on = muted, onColor = Red) { ChUi.setMasterMuted(ctx, !ChUi.masterMuted) }
                                    } else {
                                        // Selama mode YOUTUBE, audio app lain tidak bisa dibisukan.
                                        val can = !(i == APPS && yt)
                                        Btn("MUTE", half, on = can && i in Ms.mute, onColor = Red, enabled = can) { Ms.toggleMute(i, ui, bridge) }
                                        Btn("SOLO", half, on = can && i in Ms.solo, onColor = Gold, enabled = can) { Ms.toggleSolo(i, ui, bridge) }
                                    }
                                }
                            }
                            // Pelat nama: netral, warna identitas hanya sebagai garis.
                            Column(
                                Modifier.fillMaxWidth().height(50.dp).background(PanelColor).press(true, { paint = i }),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Column(Modifier.fillMaxWidth().weight(1f), Arrangement.Center, Alignment.CenterHorizontally) {
                                    Text(MixLabel.names[i], color = Color.White, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                                    Text(MixLabel.subs[i], color = PadTextColor, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
                                }
                                Box(Modifier.fillMaxWidth().height(4.dp).background(plate))
                            }
                        }
                    } }
                }
            }

        }

        // Identitas channel & nama scene: dialog seragam dengan fitur lain (sebaris saat floating).
        if (paint >= 0) key(paint) { IdentityDialog(paint, floating) { paint = -1 } }
        if (typing >= 0) key(typing) {
            var text by remember { mutableStateOf("") }
            val done = { typing = -1 }
            MixDialog("${MixLabel.names[typing]} (${if (typing == MASTER) "%" else "dB"})", floating, done, {
                DialogButton("BATAL", done)
                DialogButton("PAKAI", { text.replace(',', '.').toFloatOrNull()?.let { setDb(typing, it) }; done() })
            }) { NameField(if (typing == MASTER) "Contoh: 60" else "Contoh: -6", text, 6) { text = it } }
        }
        if (renaming) SceneNameDialog(floating) { renaming = false }

        // Pengaturan efek = komponen asli aplikasi (bukan salinan).
        open?.takeIf { fxOn(it.first, it.second) != null }?.let { (i, j) ->
            val full = Modifier.fillMaxWidth()
            @Composable fun card(key: String, rowCount: Int = 1) {
                val g = MixGroups.first { it.toggleFn == key }
                MixGroupCard(g, ui, bridge, opacity, full.height(cardHeight(rowCount)), perRow = if (rowCount > 1) 3 else g.controls.size)
            }
            // Panel setelan ada di bawah strip -> gulir otomatis supaya langsung terlihat.
            val into = remember { BringIntoViewRequester() }
            LaunchedEffect(i, j) { delay(80); into.bringIntoView() }
            Column(full.bringIntoViewRequester(into), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(full.height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 4.dp, height = 16.dp).background(MixLabel.colors[i]))
                    Text(
                        "${MixLabel.names[i]} · ${FxLabels[j]}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 6.dp).weight(1f), maxLines = 1
                    )
                    IconBtn(Icons.Rounded.Close, "Tutup", Modifier.width(40.dp).fillMaxHeight()) { open = null }
                }
                when (i to j) {
                    MIC to 0 -> card("eqmic.toggle")
                    MIC to 1 -> card(MicFx.COMP_TOGGLE, 2)
                    MIC to 2 -> card("mic.toggle")
                    MIC to 3 -> card("reverb.toggle", 2)
                    MIC to 4 -> card("echo.toggle")
                    YT to 3 -> ChYtFxStrip(false, ui, opacity, onSysReverbToggle)
                    YT to 4 -> ChYtFxStrip(true, ui, opacity, onSysReverbToggle)
                    APPS to 0 -> card("eqaudio.toggle")
                    APPS to 1 -> CompressorSection(ui, bridge, opacity, full)
                    MASTER to 0 -> EqualizerSection(ui, bridge, opacity, full)
                }
            }
        }
    }
}

private val Swatches = listOf(0xFF465A74, 0xFF74404A, 0xFF33646E, 0xFF6E6438, 0xFF5B4A7A, 0xFF3F6B4A, 0xFF8A5530, 0xFF4A4D55).map { Color(it) }

@Composable
private fun MixDialog(
    title: String, floating: Boolean, onDismiss: () -> Unit,
    buttons: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit
) {
    if (floating) {
        // Jendela floating perlu dilepas dari NOT_FOCUSABLE supaya keyboard bisa muncul.
        DisposableEffect(Unit) {
            FloatingWindowService.setInputFocusable(true)
            onDispose { FloatingWindowService.setInputFocusable(false) }
        }
        InlinePickerCard(title, buttons, content)
    } else AppDialog(title = title, onDismiss = onDismiss, buttons = buttons, content = content)
}

@Composable
private fun NameField(label: String, value: String, max: Int, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { onChange(it.take(max)) }, label = { Text(label) }, singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
            focusedLabelColor = Color.White, unfocusedLabelColor = PadTextColor
        ),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
    )
}

@Composable
private fun IdentityDialog(i: Int, floating: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(MixLabel.names[i]) }
    var sub by remember { mutableStateOf(MixLabel.subs[i]) }
    var color by remember { mutableStateOf(MixLabel.colors[i]) }
    var picking by remember { mutableStateOf(false) }
    if (picking) {
        ColorPickerDialog(
            initial = color, onDismiss = { picking = false }, onConfirm = { color = it; picking = false },
            title = "Warna $name", themeExtras = false, inline = floating,
            onReset = { color = MixLabel.defaults[i]; picking = false }
        )
        return
    }
    MixDialog("Channel", floating, onClose, {
        DialogButton("BATAL", onClose)
        DialogButton("AWAL", { name = Names[i]; sub = Sources[i]; color = MixLabel.defaults[i] })
        DialogButton(
            "SIMPAN", { MixLabel.setIdentity(ctx, i, name, sub, "", color); onClose() },
            container = color, contentColor = bestTextColorFor(color)
        )
    }) {
        NameField("Nama", name, 10) { name = it }
        NameField("Keterangan", sub, 14) { sub = it }
        Text("Warna", color = PadTextColor, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        Swatches.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { c ->
                    Box(Modifier.weight(1f).height(40.dp).background(c, BtnShape).clickable { color = c }, contentAlignment = Alignment.Center) {
                        if (c == color) Icon(Icons.Rounded.Check, "Dipilih", tint = Color.White)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().height(44.dp).background(CtrlPanelColor, BtnShape).clickable { picking = true },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Palette, null, tint = PadTextColor, modifier = Modifier.size(18.dp))
            Text("WARNA LAIN", color = PadTextColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun SceneNameDialog(floating: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var draft by remember { mutableStateOf(MixScene.names) }
    var fade by remember { mutableIntStateOf(mixPrefs(ctx).getInt("fade", 0)) }
    MixDialog("Scene", floating, onClose, {
        DialogButton("AWAL", { draft = SceneNames })
        DialogButton("BATAL", onClose)
        DialogButton("SIMPAN", { MixScene.rename(ctx, draft); mixPrefs(ctx).edit().putInt("fade", fade).apply(); onClose() })
    }) {
        draft.forEachIndexed { n, v ->
            NameField("Scene ${n + 1}", v, 10) { t -> draft = draft.toMutableList().also { it[n] = t } }
        }
        Text("Waktu fade", color = PadTextColor, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0, 1, 3, 5).forEach { t ->
                DialogButton(
                    if (t == 0) "0 dtk" else "$t dtk", { fade = t },
                    container = if (fade == t) ThemeState.accentColor else CtrlPanelColor,
                    contentColor = if (fade == t) bestTextColorFor(ThemeState.accentColor) else PadTextColor
                )
            }
        }
    }
}

@Composable
private fun IconBtn(icon: ImageVector, desc: String, modifier: Modifier, tap: () -> Unit) {
    Box(modifier.background(PanelColor, BtnShape).press(true, tap), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun HeaderIcon(icon: ImageVector, desc: String, enabled: Boolean, tap: () -> Unit) {
    Box(Modifier.width(44.dp).fillMaxHeight().clickable(enabled = enabled, onClick = tap), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = ThemeState.accentTextColor.copy(alpha = if (enabled) 1f else 0.3f), modifier = Modifier.size(20.dp))
    }
}
