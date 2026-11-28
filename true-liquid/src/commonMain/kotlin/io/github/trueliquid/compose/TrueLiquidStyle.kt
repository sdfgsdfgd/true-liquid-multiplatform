package io.github.trueliquid.compose

import androidx.compose.runtime.Immutable

/**
 * Material shared by the window and Compose surface renderers. Start from [TrueLiquidDefaults]
 * and use [copy] to override individual controls. Strengths use `0..1` unless indicated below.
 *
 * - **Optics** — [refraction] bends the backdrop, [curve] shapes the lens curvature,
 *   [dispersion] separates the color channels, and [depth] sets apparent thickness.
 * - **Surface** — [frost] and [blur] soften the backdrop. [edge] controls rim light.
 *   [cornerRadius] is the corner radius in logical points on desktop (Compose dp for surfaces).
 *   On macOS, [innerShadow] shades the capture shader’s inside rim and [outerShadow] controls the window shadow.
 * - **Color** — [glassAlpha] mixes the shaded image with the backdrop, or sets AppKit material opacity.
 *   [tintAlpha] adds a dark tint. [saturation] uses `0..2` with `1` neutral and [contrast] uses
 *   `-1..1` with `0` neutral. [luminanceClamp] compresses the brightness range.
 * - **Capture** — [captureScale] sets the fraction of the display’s backing resolution (`0.25..1`).
 *   [fps] sets the target capture frame rate (`15..120`). Both apply to desktop capture.
 *
 * [mode] selects the window renderer. [TrueLiquidMode.CaptureShader] supports all four groups on macOS.
 */
@Immutable
data class TrueLiquidStyle(
    val glassAlpha: Float,
    val tintAlpha: Float,
    val refraction: Float,
    val curve: Float,
    val dispersion: Float,
    val frost: Float,
    val blur: Float,
    val saturation: Float,
    val contrast: Float,
    val luminanceClamp: Float,
    val edge: Float,
    val depth: Float,
    val innerShadow: Float,
    val outerShadow: Float,
    val cornerRadius: Float,
    val captureScale: Float,
    val fps: Int,
    val mode: TrueLiquidMode,
)

enum class TrueLiquidMode(val nativeCode: Int, val label: String) {
    Auto(0, "Auto"),
    NativeGlass(1, "Native Glass"),
    CaptureShader(2, "Capture Shader"),
    VisualEffect(3, "Visual Effect"),
}
