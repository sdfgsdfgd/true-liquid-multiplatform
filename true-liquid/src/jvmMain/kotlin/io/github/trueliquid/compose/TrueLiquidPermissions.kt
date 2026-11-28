package io.github.trueliquid.compose

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

enum class TrueLiquidScreenCapturePermission {
    Granted,
    NotGranted,
    Unsupported,
}

internal val TrueLiquidMode.capturesDesktop: Boolean
    get() = this == TrueLiquidMode.CaptureShader || this == TrueLiquidMode.Auto

internal fun TrueLiquidMode.withPermission(access: TrueLiquidScreenCapturePermission): TrueLiquidMode =
    if (capturesDesktop && access != TrueLiquidScreenCapturePermission.Granted) TrueLiquidMode.VisualEffect else this

enum class TrueLiquidBackend {
    CaptureShader,
    NativeGlass,
    VisualEffect,
    Noop,
}

data class TrueLiquidBackendState(
    val backend: TrueLiquidBackend,
    val screenCapturePermission: TrueLiquidScreenCapturePermission,
    val label: String,
)

object TrueLiquidPermissions {
    private val requested = AtomicBoolean(false)
    private val status = MutableStateFlow(TrueLiquidScreenCapturePermission.Unsupported)

    /** Current OS permission as observed by the window material. */
    val screenCapturePermission: StateFlow<TrueLiquidScreenCapturePermission> = status.asStateFlow()

    fun screenCaptureStatus(): TrueLiquidScreenCapturePermission =
        TrueLiquidNative.screenCapturePermissionStatus().also { status.value = it }

    /** Ask macOS once per host process. macOS owns the grant and may require an app relaunch. */
    fun requestScreenCaptureAccess(): TrueLiquidScreenCapturePermission {
        val current = screenCaptureStatus()
        if (current != TrueLiquidScreenCapturePermission.NotGranted || !requested.compareAndSet(false, true)) return current
        TrueLiquidNative.requestScreenCapturePermission()
        return screenCaptureStatus()
    }

    fun openScreenRecordingSettings(): Boolean =
        TrueLiquidNative.openScreenRecordingSettings()
}
