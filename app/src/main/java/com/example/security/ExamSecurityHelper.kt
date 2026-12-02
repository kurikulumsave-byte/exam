package com.example.security

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File

object ExamSecurityHelper {

    fun applyExamWindowProtections(activity: Activity) {
        val window = activity.window
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
        }

        setMaxScreenBrightness(activity)
    }

    fun setMaxScreenBrightness(activity: Activity) {
        val window = activity.window
        val lp = window.attributes
        if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL) {
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
            window.attributes = lp
        }
    }

    @Suppress("DEPRECATION")
    fun enableImmersiveFullscreen(activity: Activity) {
        val window = activity.window

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                )
        }
    }

    fun isKeyboardVisible(activity: Activity): Boolean {
        val insets = ViewCompat.getRootWindowInsets(activity.window.decorView) ?: return false
        return insets.isVisible(WindowInsetsCompat.Type.ime())
    }

    @Suppress("DEPRECATION")
    fun installSystemUiRelockListener(
        activity: Activity,
        shouldLockProvider: () -> Boolean,
        onSystemBarPullAttempt: () -> Unit = {}
    ) {
        val decorView = activity.window.decorView

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            decorView.setOnSystemUiVisibilityChangeListener { visibility ->
                if (shouldLockProvider() &&
                    !isKeyboardVisible(activity) &&
                    (visibility and View.SYSTEM_UI_FLAG_FULLSCREEN) == 0
                ) {
                    decorView.post {
                        if (shouldLockProvider() && !isKeyboardVisible(activity)) {
                            enableImmersiveFullscreen(activity)
                            collapseNotificationShadeLegacy(activity)
                            onSystemBarPullAttempt()
                        }
                    }
                }
            }
        } else {
            ViewCompat.setOnApplyWindowInsetsListener(decorView) { view, insets ->
                val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
                if (shouldLockProvider() && !imeVisible) {
                    val statusVisible = insets.isVisible(WindowInsetsCompat.Type.statusBars())
                    val navVisible = insets.isVisible(WindowInsetsCompat.Type.navigationBars())
                    if (statusVisible || navVisible) {
                        view.post {
                            if (shouldLockProvider() && !isKeyboardVisible(activity)) {
                                enableImmersiveFullscreen(activity)
                                if (statusVisible) {
                                    onSystemBarPullAttempt()
                                }
                            }
                        }
                    }
                }
                ViewCompat.onApplyWindowInsets(view, insets)
            }
        }
    }

    fun applyGestureExclusion(activity: Activity, rootView: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        applyGestureExclusionToView(activity.window.decorView)
        applyGestureExclusionToView(rootView)
    }

    private fun applyGestureExclusionToView(targetView: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        targetView.addOnLayoutChangeListener { view, left, top, right, bottom, _, _, _, _ ->
            val width = right - left
            val height = bottom - top
            if (width <= 0 || height <= 0) return@addOnLayoutChangeListener

            val density = view.resources.displayMetrics.density
            val edgeWidthPx = (56 * density).toInt()
            val zoneHeightPx = (96 * density).toInt()

            // Upper handle zone (12%..36% height) + Mid handle zone (44%..68% height)
            // Total vertical exclusion per edge = 192dp <= 200dp Android cap so neither zone is trimmed.
            val upperTop = (height * 0.12f).toInt().coerceAtLeast(0)
            val upperBottom = (upperTop + zoneHeightPx).coerceAtMost(height)
            val midTop = (height * 0.44f).toInt().coerceAtLeast(upperBottom)
            val midBottom = (midTop + zoneHeightPx).coerceAtMost(height)

            val rects = listOf(
                // Left edge: upper & middle zones (Smart Sidebar / Back gesture)
                Rect(0, upperTop, edgeWidthPx, upperBottom),
                Rect(0, midTop, edgeWidthPx, midBottom),
                // Right edge: upper & middle zones (Smart Sidebar / Edge Panel)
                Rect((width - edgeWidthPx).coerceAtLeast(0), upperTop, width, upperBottom),
                Rect((width - edgeWidthPx).coerceAtLeast(0), midTop, width, midBottom),
                // Top notification pull-down zone
                Rect(0, 0, width, edgeWidthPx),
                // Bottom home/recents swipe zone
                Rect(0, (height - edgeWidthPx).coerceAtLeast(0), width, height)
            )
            ViewCompat.setSystemGestureExclusionRects(view, rects)
        }
    }

    fun startLockTaskSafely(activity: Activity): Boolean {
        return try {
            if (!isLockTaskActive(activity)) {
                activity.startLockTask()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun stopLockTaskSafely(activity: Activity) {
        try {
            if (isLockTaskActive(activity)) {
                activity.stopLockTask()
            }
        } catch (_: Exception) {
        }
    }

    fun isLockTaskActive(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        } else {
            @Suppress("DEPRECATION")
            am.isInLockTaskMode
        }
    }

    fun isAppPinningExplicitlyDisabled(context: Context): Boolean {
        return try {
            val state = Settings.Secure.getInt(context.contentResolver, "lock_to_app_enabled", -1)
            state == 0
        } catch (_: Exception) {
            false
        }
    }

    @Suppress("DEPRECATION")
    fun collapseNotificationShadeLegacy(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            try {
                context.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
            } catch (_: Exception) {
            }
        }
    }

    fun isBlockedKeyOrShortcut(event: KeyEvent): Boolean {
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
            return true
        }

        val keyCode = event.keyCode
        if (keyCode == KeyEvent.KEYCODE_BACK ||
            keyCode == KeyEvent.KEYCODE_HOME ||
            keyCode == KeyEvent.KEYCODE_APP_SWITCH ||
            keyCode == KeyEvent.KEYCODE_MENU ||
            keyCode == KeyEvent.KEYCODE_SEARCH ||
            keyCode == KeyEvent.KEYCODE_NOTIFICATION ||
            keyCode == KeyEvent.KEYCODE_SETTINGS ||
            keyCode == KeyEvent.KEYCODE_EXPLORER
        ) {
            return true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && keyCode == KeyEvent.KEYCODE_ASSIST) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && keyCode == KeyEvent.KEYCODE_VOICE_ASSIST) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && keyCode == KeyEvent.KEYCODE_ALL_APPS) {
            return true
        }

        return false
    }

    fun isSingleWindowMode(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            if (activity.isInMultiWindowMode || activity.isInPictureInPictureMode) {
                return false
            }
        }
        return !isFreeformOrResizedWindow(activity)
    }

    private fun isFreeformOrResizedWindow(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return false
        }
        return try {
            val wm = activity.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
            val maxBounds = wm.maximumWindowMetrics.bounds
            val currentBounds = wm.currentWindowMetrics.bounds
            if (maxBounds.width() <= 0 || maxBounds.height() <= 0) return false
            currentBounds.width() < (maxBounds.width() * 0.85f) ||
                currentBounds.height() < (maxBounds.height() * 0.75f)
        } catch (_: Exception) {
            false
        }
    }

    fun isSmartSidebarEnabledInSystem(context: Context): Boolean {
        val resolver = context.contentResolver
        val secureKeys = listOf(
            "smart_sidebar_enabled",
            "smart_sidebar",
            "oplus_smart_sidebar",
            "edge_enable",
            "edge_panel_toggle",
            "edge_panel_switch"
        )
        for (key in secureKeys) {
            try {
                if (Settings.Secure.getInt(resolver, key, 0) == 1) return true
            } catch (_: Exception) {
            }
            try {
                if (Settings.Global.getInt(resolver, key, 0) == 1) return true
            } catch (_: Exception) {
            }
            try {
                if (Settings.System.getInt(resolver, key, 0) == 1) return true
            } catch (_: Exception) {
            }
        }
        return false
    }

    @Suppress("DEPRECATION")
    fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val network = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(network) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } else {
            val info = cm.activeNetworkInfo
            info != null && info.isConnected
        }
    }

    @Suppress("DEPRECATION")
    fun clearWebViewSessionData(context: Context, webView: WebView?) {
        webView?.apply {
            stopLoading()
            clearHistory()
            clearFormData()
            clearCache(true)
            clearSslPreferences()
            loadUrl("about:blank")
        }

        try {
            WebStorage.getInstance().deleteAllData()
        } catch (_: Exception) {
        }

        try {
            val cookieManager = CookieManager.getInstance()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                cookieManager.removeAllCookies(null)
                cookieManager.flush()
            } else {
                cookieManager.removeAllCookie()
            }
        } catch (_: Exception) {
        }

        try {
            context.deleteDatabase("webview.db")
            context.deleteDatabase("webviewCache.db")
        } catch (_: Exception) {
        }

        try {
            val webViewCacheDir = File(context.cacheDir, "WebView")
            if (webViewCacheDir.exists()) {
                webViewCacheDir.deleteRecursively()
            }
            val chromiumCacheDir = File(context.cacheDir, "org.chromium.android_webview")
            if (chromiumCacheDir.exists()) {
                chromiumCacheDir.deleteRecursively()
            }
            val appWebViewDir = context.getDir("webview", Context.MODE_PRIVATE)
            if (appWebViewDir.exists()) {
                appWebViewDir.deleteRecursively()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                File(context.codeCacheDir, "WebView").deleteRecursively()
            }
        } catch (_: Exception) {
        }
    }
}
