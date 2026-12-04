package org.un1box.android

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ThemeMode(val label: String) { SYSTEM("System"), DARK("Dark"), LIGHT("Light") }
enum class OverlayLevel(val label: String) { OFF("Off"), FPS("FPS"), COMPACT("Basic"), FULL("Full") }

/** Whether IPAs are run inside the emulated iOS device or handed to the external HyperHLE-Reborn app. */
enum class ExecutionMode(val label: String) { EMULATION("Emulation"), HYPERHLE("HyperHLE") }
enum class OverlayCorner(val label: String, val glyph: String) { TOP_LEFT("Top left", "↖"), TOP_RIGHT("Top right", "↗"), BOTTOM_LEFT("Bottom left", "↙"), BOTTOM_RIGHT("Bottom right", "↘") }
enum class OverlayGraph(val label: String) { FRAME_TIME("Frame time"), FPS("Frame rate") }
/**
 * Settings -> Screen scaling. [native] is the presenter's PresentScale (un1box_jni.cpp): 0 posts a guest-sized
 * buffer the display hardware scales, 1 a whole-number multiple it brings to size (Pixel perfect sizes the view to
 * that multiple, so nothing is scaled), 2 draws nearest neighbour at the view's size on the CPU.
 */
enum class ScreenScaling(val label: String, val about: String, val native: Int) {
    SMOOTH("Smooth", "Blends pixels: soft, with no jagged edges", 0),
    SHARP("Sharp", "Hard-edged pixels, some a little wider than others", 2),
    CRISP("Crisp", "Sharp pixels, evened out with a hint of blending", 1),
    PIXEL_PERFECT("Pixel perfect", "Whole-number sizes only, with a border", 1),
}

/** Settings -> Screen scaling -> Real size: which devices show at the real device's size. */
enum class RealSize(val label: String) { OFF("Off"), IPADS("iPads"), ALL("All") }

/**
 * Settings -> Screen scaling -> Custom resolution: the device drawn around a custom panel. NATIVE keeps the board's
 * own frame; IPOD and IPAD draw the panel as that device, so an iPod touch can show an iPad's screen and vice versa.
 */
enum class CustomPanel(val label: String) { NATIVE("This device"), IPOD("iPod touch"), IPAD("iPad") }

/**
 * Settings -> Graphics -> GPU driver. [PLATFORM] hands the guest to Android's own EGL/GLES driver
 * (provider 0 in un1box_jni.cpp), which is the route every phone's GPU -- Mali included -- runs
 * fastest, and the one the engine's GLES work targets. [ANGLE] is the packaged translator: never the
 * default, and offered only when the APK carries it. One entry per route: there is no second native
 * mode, because nothing the engine does differently for one exists.
 */
enum class GraphicsProvider(val label: String, val nativeChoice: Int) { PLATFORM("Native GLES", 0), ANGLE("ANGLE", 1) }

/** The entries Settings may offer: the native route always, ANGLE only while this APK carries it and
 *  the crash ANGLE_PROVIDER_OFFERED records stays unfixed. */
fun offeredGraphicsProviders(bundled: Boolean): List<GraphicsProvider> =
    GraphicsProvider.entries.filter { it != GraphicsProvider.ANGLE || (bundled && ANGLE_PROVIDER_OFFERED) }

/** Whether the fullscreen menu offers the fake SMS. Not offered: on the iPhone 4 with iOS
 *  7.1.2 the modem refuses it (or the guest ignores the +CMT), and the model's own message is
 *  all the diagnosis there was. The dialog, the plumbing and the engine's properties stay;
 *  the AT trace (IOS_BB_TRACE, an engine switch) is how to pick it up again. */
const val FAKE_SMS_OFFERED = false

/** Whether the fullscreen menu offers the fake battery. Not offered: the write reaches the
 *  machine (no refusal, the model's gauge and PMU voltage follow), but the guest does not show
 *  the level -- the iOS 7.1.2 side needs the power-event nudge the TODO records. */
const val FAKE_BATTERY_OFFERED = true

/** Whether Settings offers the bundled ANGLE provider. It is staged, selectable and permitted in
 *  code, but not offered: choosing it boots the guest and then a null GL entry on the engine's
 *  GL thread kills it (adb tombstone: SIGSEGV, Instruction Abort at 0x0, thread gles-gl). Flip
 *  this to true when that entry is found and either emulated or refused. */
const val ANGLE_PROVIDER_OFFERED = false

/** True when this APK carries the bundled provider the angle-gl route dlopens (Android/DEBUG-ANGLE.md):
 *  the staging task writes that receipt for every variant it was given the five properties for. */
fun angleProviderBundled(context: Context): Boolean = Build.SUPPORTED_ABIS.any { abi ->
    val metadata = if (abi == "x86_64") "angle-runtime.json" else "angle-runtime-$abi.json"
    runCatching { context.assets.open("providers/$metadata").close() }.isSuccess
}

/** User preferences, as Compose state backed by SharedPreferences. Read on the main thread. */
class AppSettings(private val context: Context) {
    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)

    private inline fun <reified E : Enum<E>> enumPref(key: String, default: E) =
        mutableStateOf(prefs.getString(key, null)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default)

    private val executionModeState = enumPref("executionMode", ExecutionMode.EMULATION)
    var executionMode: ExecutionMode get() = executionModeState.value; set(v) { executionModeState.value = v; prefs.edit().putString("executionMode", v.name).apply() }

    private val languageState = enumPref("language", UiLanguage.AUTO)
    var language: UiLanguage get() = languageState.value; set(v) { languageState.value = v; prefs.edit().putString("language", v.name).apply() }

    private val themeState = enumPref("theme", ThemeMode.SYSTEM)
    var theme: ThemeMode get() = themeState.value; set(v) { themeState.value = v; prefs.edit().putString("theme", v.name).apply() }

    private val tiltState = mutableStateOf(prefs.getBoolean("tilt", true))
    var tilt: Boolean get() = tiltState.value; set(v) { tiltState.value = v; prefs.edit().putBoolean("tilt", v).apply() }

    private val volumeKeysState = mutableStateOf(prefs.getBoolean("volumeKeys", false))
    var volumeKeys: Boolean get() = volumeKeysState.value; set(v) { volumeKeysState.value = v; prefs.edit().putBoolean("volumeKeys", v).apply() }

    /* Headphones in the device's jack: iOS skips its speaker processing (mono, EQ, limiter). Read at start. */
    private val headphonesState = mutableStateOf(prefs.getBoolean("headphones", true))
    var headphones: Boolean get() = headphonesState.value; set(v) { headphonesState.value = v; prefs.edit().putBoolean("headphones", v).apply() }

    /* This phone's cameras into the emulated device. Needs CAMERA, so it starts off. */
    private val cameraState = mutableStateOf(prefs.getBoolean("camera", false))
    var camera: Boolean get() = cameraState.value; set(v) { cameraState.value = v; prefs.edit().putBoolean("camera", v).apply() }

    /* This phone's microphone into the emulated device's input. Needs RECORD_AUDIO, so it starts off. */
    private val microphoneState = mutableStateOf(prefs.getBoolean("microphone", false))
    var microphone: Boolean get() = microphoneState.value; set(v) { microphoneState.value = v; prefs.edit().putBoolean("microphone", v).apply() }

    private val hapticsState = mutableStateOf(prefs.getBoolean("haptics", true))
    var haptics: Boolean get() = hapticsState.value; set(v) { hapticsState.value = v; prefs.edit().putBoolean("haptics", v).apply() }

    /* The phone vibrates while an emulated iPhone runs its vibration motor (EngineService's guest-vibrator). */
    private val vibrationState = mutableStateOf(prefs.getBoolean("vibration", true))
    var vibration: Boolean get() = vibrationState.value; set(v) { vibrationState.value = v; prefs.edit().putBoolean("vibration", v).apply() }

    private val autoResumeState = mutableStateOf(prefs.getBoolean("autoResume", true))
    var autoResume: Boolean get() = autoResumeState.value; set(v) { autoResumeState.value = v; prefs.edit().putBoolean("autoResume", v).apply() }

    private val reduceAppSwitchPausesState = mutableStateOf(prefs.getBoolean("reduceAppSwitchPauses", true))
    var reduceAppSwitchPauses: Boolean get() = reduceAppSwitchPausesState.value; set(v) { reduceAppSwitchPausesState.value = v; prefs.edit().putBoolean("reduceAppSwitchPauses", v).apply() }

    /* Uses less host RAM: shrinks the emulator's translated-code cache and skips huge pages. Games may run a little slower. Applies at the next guest start. */
    private val lowMemoryState = mutableStateOf(prefs.getBoolean("lowMemory", false))
    var lowMemory: Boolean get() = lowMemoryState.value; set(v) { lowMemoryState.value = v; prefs.edit().putBoolean("lowMemory", v).apply() }

    /* The guest's own panel size instead of the selected device's, in pixels. Applies at the next guest start. */
    private val customResolutionState = mutableStateOf(prefs.getBoolean("customResolution", false))
    var customResolution: Boolean get() = customResolutionState.value; set(v) { customResolutionState.value = v; prefs.edit().putBoolean("customResolution", v).apply() }
    private val customResolutionWidthState = mutableIntStateOf(prefs.getInt("customResolutionWidth", 320))
    var customResolutionWidth: Int get() = customResolutionWidthState.value; set(v) { customResolutionWidthState.value = v; prefs.edit().putInt("customResolutionWidth", v).apply() }
    private val customResolutionHeightState = mutableIntStateOf(prefs.getInt("customResolutionHeight", 480))
    var customResolutionHeight: Int get() = customResolutionHeightState.value; set(v) { customResolutionHeightState.value = v; prefs.edit().putInt("customResolutionHeight", v).apply() }

    /* The frame a custom panel is drawn in; the virtual device follows it, so an iPod touch can look like an iPad. */
    private val customPanelState = enumPref("customPanel", CustomPanel.NATIVE)
    var customPanel: CustomPanel get() = customPanelState.value; set(v) { customPanelState.value = v; prefs.edit().putString("customPanel", v.name).apply() }

    /** Picks a custom panel's frame together with the panel size that frame is drawn for. */
    fun pickCustomPanel(panel: CustomPanel, board: String?) {
        customPanel = panel
        val pixels = customPanelPixels(panel, board)
        customResolutionWidth = pixels.width
        customResolutionHeight = pixels.height
    }

    /** True when this APK carries the bundled provider (see [angleProviderBundled]). */
    val angleProviderBundled: Boolean = angleProviderBundled(context)

    /** The fake battery the menu last applied: the dialog opens on it, not on the model's default. */
    private val fakeBatteryLevelState = mutableIntStateOf(prefs.getInt("fakeBatteryLevel", 80))
    var fakeBatteryLevel: Int get() = fakeBatteryLevelState.value; set(v) { fakeBatteryLevelState.value = v; prefs.edit().putInt("fakeBatteryLevel", v).apply() }
    private val fakeBatteryChargingState = mutableIntStateOf(prefs.getInt("fakeBatteryCharging", 0))
    var fakeBatteryCharging: Int get() = fakeBatteryChargingState.value; set(v) { fakeBatteryChargingState.value = v; prefs.edit().putInt("fakeBatteryCharging", v).apply() }

    private val graphicsProviderState = enumPref("graphicsProvider", GraphicsProvider.PLATFORM)
    var graphicsProvider: GraphicsProvider get() = graphicsProviderState.value; set(v) { graphicsProviderState.value = v; prefs.edit().putString("graphicsProvider", v.name).apply() }

    init {
        // A build whose APK carries no provider cannot honour a stored ANGLE choice, and one that
        // carries it does not offer it yet (ANGLE_PROVIDER_OFFERED): either way the preference
        // falls back to the platform driver rather than selecting a route that cannot run.
        if ((!angleProviderBundled || !ANGLE_PROVIDER_OFFERED) && graphicsProviderState.value == GraphicsProvider.ANGLE)
            graphicsProvider = GraphicsProvider.PLATFORM
    }

    // "screenScaling" since 0.0.15. The old "scaling" key's Sharp was a whole-number multiple filtered to fit by the
    // display hardware: Crisp now.
    private val scalingState = mutableStateOf(prefs.getString("screenScaling", null)?.let { name -> ScreenScaling.entries.firstOrNull { it.name == name } }
        ?: if (prefs.getString("scaling", null) == "SHARP") ScreenScaling.CRISP else ScreenScaling.SMOOTH)
    var scaling: ScreenScaling get() = scalingState.value; set(v) { scalingState.value = v; prefs.edit().putString("screenScaling", v.name).apply() }

    private val realSizeState = enumPref("realSize", RealSize.OFF)
    var realSize: RealSize get() = realSizeState.value; set(v) { realSizeState.value = v; prefs.edit().putString("realSize", v.name).apply() }

    /* This phone's measured pixels per millimetre (Measure this display); 0 uses what the system reports. */
    private val displayPxPerMmState = mutableStateOf(prefs.getFloat("displayPxPerMm", 0f))
    var displayPxPerMm: Float get() = displayPxPerMmState.value; set(v) { displayPxPerMmState.value = v; prefs.edit().putFloat("displayPxPerMm", v).apply() }
    /** The density the system reports, in pixels per millimetre (many phones are a few percent off). */
    val systemPxPerMm: Float get() = context.resources.displayMetrics.let { (it.xdpi + it.ydpi) / 2f / 25.4f }
    val pxPerMm: Float get() = displayPxPerMm.takeIf { it > 0f } ?: systemPxPerMm
    /** Pixels per millimetre when [board] shows at its real size; null when it doesn't (Pixel perfect sets its own size). */
    fun realPxPerMm(board: String?): Float? = when {
        scaling == ScreenScaling.PIXEL_PERFECT -> null
        realSize == RealSize.ALL || (realSize == RealSize.IPADS && (board?.startsWith("k48") == true ||
            (customResolution && customPanel == CustomPanel.IPAD))) -> pxPerMm
        else -> null
    }

    /* Pixel perfect's multiple; 0 is the largest that fits. */
    private val integerScaleState = mutableStateOf(prefs.getInt("integerScale", 0))
    var integerScale: Int get() = integerScaleState.value; set(v) { integerScaleState.value = v; prefs.edit().putInt("integerScale", v).apply() }

    private val overlayState = enumPref("overlay", OverlayLevel.OFF)
    var overlay: OverlayLevel get() = overlayState.value; set(v) { overlayState.value = v; prefs.edit().putString("overlay", v.name).apply() }

    private val overlayCornerState = enumPref("overlayCorner", OverlayCorner.TOP_LEFT)
    var overlayCorner: OverlayCorner get() = overlayCornerState.value; set(v) { overlayCornerState.value = v; prefs.edit().putString("overlayCorner", v.name).apply() }

    private val overlayGraphState = enumPref("overlayGraph", OverlayGraph.FRAME_TIME)
    var overlayGraph: OverlayGraph get() = overlayGraphState.value; set(v) { overlayGraphState.value = v; prefs.edit().putString("overlayGraph", v.name).apply() }

    private val overlayOpacityState = mutableStateOf(prefs.getFloat("overlayOpacity", 0.55f))
    var overlayOpacity: Float get() = overlayOpacityState.value; set(v) { overlayOpacityState.value = v; prefs.edit().putFloat("overlayOpacity", v).apply() }

    private val overlayInDeviceViewState = mutableStateOf(prefs.getBoolean("overlayInDeviceView", true))
    var overlayInDeviceView: Boolean get() = overlayInDeviceViewState.value; set(v) { overlayInDeviceViewState.value = v; prefs.edit().putBoolean("overlayInDeviceView", v).apply() }

    /* Screenshot in the device page's dock: off by default, also for phones that had it before (full screen's menu keeps it). */
    private val screenshotButtonState = mutableStateOf(prefs.getBoolean("screenshotButton", false))
    var screenshotButton: Boolean get() = screenshotButtonState.value; set(v) { screenshotButtonState.value = v; prefs.edit().putBoolean("screenshotButton", v).apply() }
    /* The Carrier button on every device with a modem (each device's own setting in 0.0.15's test builds). */
    private val carrierButtonState = mutableStateOf(prefs.getBoolean("carrierButton", false))
    var carrierButton: Boolean get() = carrierButtonState.value; set(v) { carrierButtonState.value = v; prefs.edit().putBoolean("carrierButton", v).apply() }
    /* The device page's dock tucked away to a tab at the right edge, so it doesn't cover the device. */
    private val dockHiddenState = mutableStateOf(prefs.getBoolean("dockHidden", false))
    var dockHidden: Boolean get() = dockHiddenState.value; set(v) { dockHiddenState.value = v; prefs.edit().putBoolean("dockHidden", v).apply() }
    private val hitchButtonState = mutableStateOf(prefs.getBoolean("hitchButton", false))
    var hitchButton: Boolean get() = hitchButtonState.value; set(v) { hitchButtonState.value = v; prefs.edit().putBoolean("hitchButton", v).apply() }

    private val detailedTimingState = mutableStateOf(prefs.getBoolean("detailedTiming", false))
    var detailedTiming: Boolean get() = detailedTimingState.value; set(v) { detailedTimingState.value = v; prefs.edit().putBoolean("detailedTiming", v).apply() }
}
