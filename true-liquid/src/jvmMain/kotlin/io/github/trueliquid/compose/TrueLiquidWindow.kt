package io.github.trueliquid.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.composed
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import io.github.trueliquid.compose.TrueLiquidDefaults.windowStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener

object TrueLiquidRuntime {
    @Volatile
    private var configured = false

    @Synchronized
    fun configureProcess() {
        if (configured || !TrueLiquidNative.isMac) return
        System.setProperty("compose.interop.blending", "true")
        System.setProperty("sun.awt.noerasebackground", "true")
        System.setProperty("sun.awt.erasebackgroundonresize", "false")
        System.setProperty("skiko.renderApi", "METAL")
        System.setProperty("SKIKO_CLEAR_COLOR", "0x00000000")
        configured = true
    }
}

private val LocalTrueLiquidDragRegions = staticCompositionLocalOf<TrueLiquidDragRegions?> { null }

fun Modifier.trueLiquidDragRegion(enabled: Boolean = true): Modifier = composed {
    val registry = LocalTrueLiquidDragRegions.current
    val id = remember(registry) { registry?.nextId() }
    val density = LocalDensity.current.density
    DisposableEffect(registry, id, enabled) {
        if (!enabled && id != null) registry?.remove(id)
        onDispose { if (id != null) registry?.remove(id) }
    }
    if (enabled && registry != null && id != null) {
        onGloballyPositioned {
            val bounds = it.boundsInWindow()
            registry.set(
                id,
                Rect(
                    bounds.left / density,
                    bounds.top / density,
                    bounds.right / density,
                    bounds.bottom / density,
                )
            )
        }
    } else {
        this
    }
}

class TrueLiquidWindowScope internal constructor(
    private val boxScope: BoxScope,
    val window: ComposeWindow,
    val backendState: TrueLiquidBackendState,
) : BoxScope by boxScope {
    fun beginWindowMove() = TrueLiquidNative.beginWindowMove(window)
    fun endWindowMove() = TrueLiquidNative.endWindowMove(window)
}

private class TrueLiquidDragRegions(val window: ComposeWindow) {
    private var nextId = 0
    private val regions = linkedMapOf<Int, Rect>()

    fun nextId() = nextId++

    fun set(id: Int, rect: Rect) {
        if (regions[id] == rect) return
        regions[id] = rect
        sync()
    }

    fun remove(id: Int) {
        if (regions.remove(id) != null) sync()
    }

    fun clear() {
        if (regions.isEmpty()) return
        regions.clear()
        sync()
    }

    fun sync() {
        TrueLiquidNative.setNativeDragRegions(window, regions.values)
    }
}

/**
 * Applies [style] behind this window's Compose content while the effect is in composition.
 * Create the host with Window(transparent = true, undecorated = true). On macOS the default
 * uses the AppKit material. Other desktop platforms keep the host's own translucent background.
 *
 * @param windowShadow Enables or disables the macOS window shadow. Pass `null` to use the
 *   host window's preference. macOS chooses the shadow's opacity, blur, and offset.
 */
@Composable
fun ComposeWindow.applyTrueLiquid(style: TrueLiquidStyle, windowShadow: Boolean? = true) {
    if (!TrueLiquidNative.isMac) return
    require(isUndecorated && isTransparent) { "True Liquid requires a transparent, undecorated ComposeWindow" }

    val host = this
    val regions = LocalTrueLiquidDragRegions.current?.takeIf { it.window === host }
    var showing by remember(host) { mutableStateOf(host.isShowing) }
    val desktop = style.mode.capturesDesktop
    val focused = LocalWindowInfo.current.isWindowFocused
    val access by TrueLiquidPermissions.screenCapturePermission.collectAsState()
    LaunchedEffect(host, showing, desktop, focused) {
        if (showing) withContext(Dispatchers.IO) {
            if (desktop && focused) TrueLiquidPermissions.requestScreenCaptureAccess() else TrueLiquidPermissions.screenCaptureStatus()
        }
    }
    val mode = style.mode.withPermission(access)
    val material by rememberUpdatedState(if (mode == style.mode) style else style.copy(mode = mode))
    val shadow by rememberUpdatedState(windowShadow)
    DisposableEffect(host) {
        val listener = HierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) showing = host.isShowing
        }
        host.addHierarchyListener(listener)
        showing = host.isShowing
        onDispose {
            host.removeHierarchyListener(listener)
            TrueLiquidNative.clear(host)
        }
    }
    LaunchedEffect(host, showing, regions) {
        if (!showing) return@LaunchedEffect
        fun apply(next: TrueLiquidStyle, windowShadow: Boolean?) {
            TrueLiquidNative.install(host, next, nativeDragEnabled = regions != null, windowShadow = windowShadow)
            regions?.sync()
        }
        // AWT and AppKit finish attaching the backing layers during the first window frames.
        repeat(InstallPasses) {
            apply(material, shadow)
            delay(InstallDelayMs)
        }
        snapshotFlow { material to shadow }.collect { (style, windowShadow) -> apply(style, windowShadow) }
    }
}

/**
 * Applies named controls to a transparent, undecorated window. On macOS, [TrueLiquidMode.CaptureShader]
 * refracts the desktop. The default [TrueLiquidMode.NativeGlass] uses the AppKit material.
 *
 * - **Optics** — [refraction], [curve] (curvature), [dispersion], [depth].
 * - **Surface** — [frost], [blur], [edge] (rim light), [cornerRadius] in points, [innerShadow].
 * - **Color** — [glassAlpha] (glass mix), [tintAlpha], [saturation], [contrast], [luminanceClamp].
 * - **Capture** — [captureScale] (`0.25..1` of backing resolution), [fps] (`15..120` frames per second).
 *
 * Use the [TrueLiquidStyle] overload to share a preset across windows.
 *
 * @param windowShadow Enables or disables the macOS window shadow. Pass `null` to use the
 *   host window's preference. macOS chooses the shadow's opacity, blur, and offset.
 */
@Composable
fun ComposeWindow.applyTrueLiquid(
    /* Renderer */
    mode: TrueLiquidMode = windowStyle.mode,

    /* Color */
    glassAlpha: Float = windowStyle.glassAlpha,
    tintAlpha: Float = windowStyle.tintAlpha,

    /* Optics */
    refraction: Float = windowStyle.refraction,
    curve: Float = windowStyle.curve,
    dispersion: Float = windowStyle.dispersion,
    depth: Float = windowStyle.depth,

    /* Surface */
    frost: Float = windowStyle.frost,
    blur: Float = windowStyle.blur,
    edge: Float = windowStyle.edge,
    innerShadow: Float = windowStyle.innerShadow,

    /* Color · grading */
    saturation: Float = windowStyle.saturation,
    contrast: Float = windowStyle.contrast,
    luminanceClamp: Float = windowStyle.luminanceClamp,

    /* Surface · shape */
    cornerRadius: Float = windowStyle.cornerRadius,

    /* Capture */
    captureScale: Float = windowStyle.captureScale,
    fps: Int = windowStyle.fps,

    /* Window */
    windowShadow: Boolean? = true,
) = applyTrueLiquid(
    TrueLiquidStyle(
        mode = mode,
        refraction = refraction, curve = curve, dispersion = dispersion, depth = depth,
        frost = frost, blur = blur, edge = edge, cornerRadius = cornerRadius,
        innerShadow = innerShadow,
        glassAlpha = glassAlpha, tintAlpha = tintAlpha, saturation = saturation,
        contrast = contrast, luminanceClamp = luminanceClamp,
        captureScale = captureScale, fps = fps,
    ),
    windowShadow = windowShadow,
)

/** Creates a glass window with the same [windowShadow] options as [applyTrueLiquid]. */
@Composable
fun TrueLiquidWindow(
    title: String,
    state: WindowState,
    style: TrueLiquidStyle,
    onCloseRequest: () -> Unit,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopCenter,
    alwaysOnTop: Boolean = true,
    resizable: Boolean = true,
    draggable: Boolean = true,
    windowShadow: Boolean? = true,
    content: @Composable TrueLiquidWindowScope.() -> Unit,
) {
    TrueLiquidRuntime.configureProcess()

    Window(
        title = title,
        state = state,
        undecorated = true,
        transparent = true,
        alwaysOnTop = alwaysOnTop,
        resizable = resizable,
        onCloseRequest = onCloseRequest,
    ) {
        val dragRegions = remember(window) { TrueLiquidDragRegions(window) }
        DisposableEffect(dragRegions) {
            onDispose { dragRegions.clear() }
        }
        val nativeDrag = draggable && TrueLiquidNative.nativePositionDragEnabled
        CompositionLocalProvider(LocalTrueLiquidDragRegions provides dragRegions.takeIf { nativeDrag }) {
            window.applyTrueLiquid(style, windowShadow)
            val access by TrueLiquidPermissions.screenCapturePermission.collectAsState()
            val backend = remember(style.mode, access) { TrueLiquidNative.backendState(style.mode, access) }
            val panel: @Composable () -> Unit = {
                Box(modifier.fillMaxSize(), contentAlignment = contentAlignment) {
                    TrueLiquidWindowScope(this, window, backend).content()
                }
            }
            if (draggable && !nativeDrag) {
                WindowDraggableArea(content = panel)
            } else {
                panel()
            }
        }
    }
}

private const val InstallPasses = 12
private const val InstallDelayMs = 80L
