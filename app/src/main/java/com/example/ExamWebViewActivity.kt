package com.example

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.data.ExamConfigManager
import com.example.databinding.ActivityExamWebviewBinding
import com.example.databinding.DialogPinInputBinding
import com.example.security.ExamSecurityHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class ExamWebViewActivity : AppCompatActivity() {

    private lateinit var binding: ActivityExamWebviewBinding
    private lateinit var configManager: ExamConfigManager

    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastHonestyNotifyTimestampMs = 0L
    private var isInternalDialogShowing = false
    private var isExitingExam = false
    private var isOpeningSecuritySettings = false
    private var hasShownPinningSettingsHint = false
    private var isRequestingLockTask = false
    private var wasLockTaskPinned = false
    private var pendingHonestyNotify = false
    private var isOverlayOrFocusBlocked = false
    private var hasEverGainedFocus = false

    private val hideHonestyBannerRunnable = Runnable {
        if (!isFinishing && !isDestroyed) {
            binding.layoutHonestyBanner.visibility = View.GONE
        }
    }

    private val clearLockTaskRequestFlag = Runnable {
        isRequestingLockTask = false
        if (ExamSecurityHelper.isLockTaskActive(this)) {
            wasLockTaskPinned = true
        }
    }

    private val lockEnforceTicker = object : Runnable {
        override fun run() {
            if (isExitingExam || isFinishing || isDestroyed) return

            val currentlyPinned = ExamSecurityHelper.isLockTaskActive(this@ExamWebViewActivity)
            if (currentlyPinned) {
                wasLockTaskPinned = true
                isRequestingLockTask = false
            } else if (wasLockTaskPinned && !isRequestingLockTask) {
                handleCombinedNavigationUnpinExit()
                return
            }

            if (!isInternalDialogShowing) {
                if (!ExamSecurityHelper.isKeyboardVisible(this@ExamWebViewActivity)) {
                    ExamSecurityHelper.enableImmersiveFullscreen(this@ExamWebViewActivity)
                }
                ExamSecurityHelper.setMaxScreenBrightness(this@ExamWebViewActivity)
            }
            updateSecurityBlockerOverlay()
            mainHandler.postDelayed(this, LOCK_CHECK_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ExamSecurityHelper.applyExamWindowProtections(this)
        super.onCreate(savedInstanceState)

        binding = ActivityExamWebviewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        configManager = ExamConfigManager(this)
        ExamSecurityHelper.enableImmersiveFullscreen(this)
        ExamSecurityHelper.installSystemUiRelockListener(
            activity = this,
            shouldLockProvider = { !isExitingExam && !isInternalDialogShowing },
            onSystemBarPullAttempt = { notifyKeepHonesty(showBannerNow = true) }
        )
        ExamSecurityHelper.applyGestureExclusion(this, binding.examRoot)

        setupCutoutSafeTopBarInsets()
        setupBackNavigationLock()
        setupWebView()
        setupListeners()
        updateSecurityBlockerOverlay()

        loadExamPage()
    }

    override fun onStart() {
        super.onStart()
        mainHandler.removeCallbacks(lockEnforceTicker)
        mainHandler.postDelayed(lockEnforceTicker, LOCK_CHECK_INTERVAL_MS)
    }

    override fun onResume() {
        super.onResume()
        isOpeningSecuritySettings = false
        if (!ExamSecurityHelper.isKeyboardVisible(this)) {
            ExamSecurityHelper.enableImmersiveFullscreen(this)
        }
        ExamSecurityHelper.setMaxScreenBrightness(this)
        updateSecurityBlockerOverlay()

        if (wasLockTaskPinned && !ExamSecurityHelper.isLockTaskActive(this) &&
            !isRequestingLockTask && !isExitingExam
        ) {
            handleCombinedNavigationUnpinExit()
            return
        }

        if (!isExitingExam && !isInternalDialogShowing) {
            ensureExamLockMode()
        }

        if (pendingHonestyNotify && !isExitingExam && !isInternalDialogShowing && !isOverlayOrFocusBlocked) {
            pendingHonestyNotify = false
            showHonestyNotification()
        }
    }

    override fun onStop() {
        super.onStop()
        mainHandler.removeCallbacks(lockEnforceTicker)
        if (!isExitingExam && !isInternalDialogShowing && !isOpeningSecuritySettings &&
            !isRequestingLockTask && !isChangingConfigurations && !isFinishing
        ) {
            ExamSecurityHelper.collapseNotificationShadeLegacy(this)
            notifyKeepHonesty(showBannerNow = false)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hasEverGainedFocus = true
            if (ExamSecurityHelper.isLockTaskActive(this)) {
                wasLockTaskPinned = true
                isRequestingLockTask = false
            } else if (wasLockTaskPinned && !isRequestingLockTask && !isExitingExam) {
                handleCombinedNavigationUnpinExit()
                return
            }
            if (!ExamSecurityHelper.isKeyboardVisible(this)) {
                ExamSecurityHelper.enableImmersiveFullscreen(this)
            }
            ExamSecurityHelper.setMaxScreenBrightness(this)
            updateSecurityBlockerOverlay()
            if (pendingHonestyNotify && !isExitingExam && !isInternalDialogShowing && !isOverlayOrFocusBlocked) {
                pendingHonestyNotify = false
                showHonestyNotification()
            }
        } else if (hasEverGainedFocus &&
            !ExamSecurityHelper.isKeyboardVisible(this) &&
            !isExitingExam &&
            !isInternalDialogShowing &&
            !isOpeningSecuritySettings &&
            !isRequestingLockTask &&
            !isFinishing
        ) {
            ExamSecurityHelper.collapseNotificationShadeLegacy(this)
            updateSecurityBlockerOverlay()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isExitingExam && !isInternalDialogShowing && !isOpeningSecuritySettings &&
            !isRequestingLockTask && !isChangingConfigurations
        ) {
            ExamSecurityHelper.collapseNotificationShadeLegacy(this)
            notifyKeepHonesty(showBannerNow = false)
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        updateSecurityBlockerOverlay()
        if (isInMultiWindowMode && !isExitingExam) {
            notifyKeepHonesty(showBannerNow = true)
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        updateSecurityBlockerOverlay()
        if (isInPictureInPictureMode && !isExitingExam) {
            notifyKeepHonesty(showBannerNow = true)
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val isObscured = (ev.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED) != 0
        if (isObscured &&
            !ExamSecurityHelper.isKeyboardVisible(this) &&
            !isExitingExam &&
            !isInternalDialogShowing
        ) {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                activateOverlayOrFocusBlocker()
                notifyKeepHonesty(showBannerNow = false)
            }
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (ExamSecurityHelper.isBlockedKeyOrShortcut(event)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                notifyKeepHonesty(showBannerNow = true)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null && ExamSecurityHelper.isBlockedKeyOrShortcut(event)) {
            notifyKeepHonesty(showBannerNow = true)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        if (!isChangingConfigurations) {
            ExamSecurityHelper.stopLockTaskSafely(this)
            ExamSecurityHelper.clearWebViewSessionData(this, binding.examWebView)
            binding.examWebView.destroy()
        }
        super.onDestroy()
    }

    private fun ensureExamLockMode() {
        if (ExamSecurityHelper.isLockTaskActive(this)) {
            wasLockTaskPinned = true
            return
        }

        if (ExamSecurityHelper.isAppPinningExplicitlyDisabled(this)) {
            if (!hasShownPinningSettingsHint) {
                hasShownPinningSettingsHint = true
                showEnableAppPinningDialog()
            }
        } else {
            requestLockTaskMode()
        }
    }

    private fun requestLockTaskMode() {
        isRequestingLockTask = true
        mainHandler.removeCallbacks(clearLockTaskRequestFlag)
        ExamSecurityHelper.startLockTaskSafely(this)
        mainHandler.postDelayed(clearLockTaskRequestFlag, LOCK_TASK_PROMPT_GRACE_MS)
    }

    private fun activateOverlayOrFocusBlocker() {
        if (isExitingExam || isInternalDialogShowing || isOpeningSecuritySettings || isRequestingLockTask) {
            return
        }
        isOverlayOrFocusBlocked = true
        updateSecurityBlockerOverlay()
    }

    private fun updateSecurityBlockerOverlay() {
        val isSingleWindow = ExamSecurityHelper.isSingleWindowMode(this)
        val sidebarEnabled = ExamSecurityHelper.isSmartSidebarEnabledInSystem(this)

        when {
            !isSingleWindow -> {
                binding.examWebView.visibility = View.INVISIBLE
                binding.layoutSplitScreenBlocker.visibility = View.VISIBLE
                binding.tvBlockerTitle.setText(R.string.split_screen_blocked_title)
                binding.tvBlockerDesc.setText(R.string.split_screen_blocked_desc)
                binding.btnResumeFromBlocker.visibility = View.GONE
            }
            isOverlayOrFocusBlocked || sidebarEnabled -> {
                binding.examWebView.visibility = View.INVISIBLE
                binding.layoutSplitScreenBlocker.visibility = View.VISIBLE
                binding.tvBlockerTitle.setText(R.string.overlay_blocked_title)
                binding.tvBlockerDesc.setText(
                    if (sidebarEnabled) R.string.check_sidebar_enabled_error
                    else R.string.overlay_blocked_desc
                )
                binding.btnResumeFromBlocker.visibility =
                    if (hasWindowFocus() && !sidebarEnabled) View.VISIBLE else View.GONE
            }
            else -> {
                binding.examWebView.visibility = View.VISIBLE
                binding.layoutSplitScreenBlocker.visibility = View.GONE
            }
        }
    }

    private fun setupCutoutSafeTopBarInsets() {
        val baseMarginPx = (12 * resources.displayMetrics.density).toInt()
        val bannerBaseTopPx = (14 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.examRoot) { _, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val exitLp = binding.btnExitExam.layoutParams as ViewGroup.MarginLayoutParams
            exitLp.bottomMargin = baseMarginPx + maxOf(cutout.bottom, navBars.bottom)
            exitLp.marginStart = baseMarginPx + maxOf(cutout.left, navBars.left)
            binding.btnExitExam.layoutParams = exitLp

            val bannerLp = binding.layoutHonestyBanner.layoutParams as ViewGroup.MarginLayoutParams
            bannerLp.topMargin = bannerBaseTopPx + cutout.top
            binding.layoutHonestyBanner.layoutParams = bannerLp
            insets
        }
    }

    private fun setupBackNavigationLock() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                notifyKeepHonesty(showBannerNow = true)
            }
        })
    }

    private fun notifyKeepHonesty(showBannerNow: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastHonestyNotifyTimestampMs < HONESTY_DEBOUNCE_MS) {
            return
        }
        lastHonestyNotifyTimestampMs = now

        Toast.makeText(this, R.string.msg_keep_honesty, Toast.LENGTH_SHORT).show()

        if (showBannerNow && hasWindowFocus()) {
            showHonestyNotification()
        } else {
            pendingHonestyNotify = true
        }
    }

    private fun showHonestyNotification() {
        if (isExitingExam || isFinishing || isDestroyed) return
        mainHandler.removeCallbacks(hideHonestyBannerRunnable)
        binding.layoutHonestyBanner.visibility = View.VISIBLE
        mainHandler.postDelayed(hideHonestyBannerRunnable, HONESTY_BANNER_DURATION_MS)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val webView = binding.examWebView
        webView.clearCache(true)
        webView.clearHistory()

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cookieManager.setAcceptThirdPartyCookies(webView, true)
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress in 1..99) {
                    binding.webProgressBar.visibility = View.VISIBLE
                    binding.webProgressBar.progress = newProgress
                } else {
                    binding.webProgressBar.visibility = View.GONE
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return handleUrlNavigation(url)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                return handleUrlNavigation(request?.url?.toString())
            }

            @Deprecated("Deprecated in Java")
            override fun onReceivedError(
                view: WebView?,
                errorCode: Int,
                description: String?,
                failingUrl: String?
            ) {
                super.onReceivedError(view, errorCode, description, failingUrl)
                binding.layoutWebError.visibility = View.VISIBLE
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request?.isForMainFrame == true) {
                    binding.layoutWebError.visibility = View.VISIBLE
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                binding.webProgressBar.visibility = View.GONE
            }
        }
    }

    private fun handleUrlNavigation(url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        val scheme = Uri.parse(url).scheme?.lowercase()
        return scheme != "http" && scheme != "https"
    }

    private fun setupListeners() {
        binding.btnExitExam.setOnClickListener {
            showExitPinDialog()
        }

        binding.btnRetryWeb.setOnClickListener {
            binding.layoutWebError.visibility = View.GONE
            loadExamPage()
        }

        binding.btnResumeFromBlocker.setOnClickListener {
            ExamSecurityHelper.enableImmersiveFullscreen(this)
            if (hasWindowFocus() &&
                ExamSecurityHelper.isSingleWindowMode(this) &&
                !ExamSecurityHelper.isSmartSidebarEnabledInSystem(this)
            ) {
                isOverlayOrFocusBlocked = false
                updateSecurityBlockerOverlay()
                if (pendingHonestyNotify && !isExitingExam && !isInternalDialogShowing) {
                    pendingHonestyNotify = false
                    showHonestyNotification()
                }
            } else {
                updateSecurityBlockerOverlay()
            }
        }
    }

    private fun loadExamPage() {
        binding.layoutWebError.visibility = View.GONE
        val examUrl = configManager.getConfig().examUrl
        binding.examWebView.loadUrl(examUrl)
    }

    private fun showEnableAppPinningDialog() {
        if (isExitingExam || isInternalDialogShowing || isFinishing || isDestroyed) return
        isInternalDialogShowing = true

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pinning_dialog_title)
            .setMessage(R.string.pinning_dialog_message)
            .setCancelable(false)
            .setNegativeButton(R.string.btn_continue_standard_lock, null)
            .setPositiveButton(R.string.btn_open_security_settings) { _, _ ->
                isOpeningSecuritySettings = true
                try {
                    startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
            .create()

        dialog.setOnDismissListener {
            isInternalDialogShowing = false
            ExamSecurityHelper.enableImmersiveFullscreen(this)
        }

        dialog.show()
    }

    private fun showExitPinDialog() {
        if (isExitingExam || isInternalDialogShowing) return
        isInternalDialogShowing = true

        val dialogBinding = DialogPinInputBinding.inflate(LayoutInflater.from(this))
        dialogBinding.tvDialogSubtitle.text = getString(R.string.dialog_exit_pin_subtitle)
        dialogBinding.tilPinInput.hint = getString(R.string.hint_exit_pin)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_exit_pin_title)
            .setView(dialogBinding.root)
            .setCancelable(true)
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.btn_exit_confirm, null)
            .create()

        dialog.setOnShowListener {
            val confirmButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val attemptExit = {
                val inputPin = dialogBinding.etPinInput.text?.toString().orEmpty()
                when {
                    inputPin.isBlank() -> {
                        dialogBinding.tilPinInput.error = getString(R.string.error_pin_empty)
                    }
                    configManager.verifyExitPin(inputPin) -> {
                        dialogBinding.tilPinInput.error = null
                        isExitingExam = true
                        dialog.dismiss()
                        finishExamAndClearCache()
                    }
                    else -> {
                        dialogBinding.tilPinInput.error = getString(R.string.error_exit_pin_wrong)
                        dialogBinding.etPinInput.text?.clear()
                    }
                }
            }

            confirmButton.setOnClickListener { attemptExit() }
            dialogBinding.etPinInput.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    attemptExit()
                    true
                } else {
                    false
                }
            }
        }

        dialog.setOnDismissListener {
            isInternalDialogShowing = false
            if (!isExitingExam) {
                ExamSecurityHelper.enableImmersiveFullscreen(this)
            }
        }

        dialog.show()
    }

    private fun handleCombinedNavigationUnpinExit() {
        if (isExitingExam || isFinishing || isDestroyed) return
        isExitingExam = true
        wasLockTaskPinned = false
        finishExamAndClearCache()
    }

    private fun finishExamAndClearCache() {
        mainHandler.removeCallbacksAndMessages(null)
        ExamSecurityHelper.stopLockTaskSafely(this)
        ExamSecurityHelper.clearWebViewSessionData(this, binding.examWebView)

        val completedIntent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_EXAM_COMPLETED, true)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(completedIntent)
        finish()
    }

    companion object {
        private const val HONESTY_DEBOUNCE_MS = 1000L
        private const val HONESTY_BANNER_DURATION_MS = 2500L
        private const val LOCK_CHECK_INTERVAL_MS = 250L
        private const val LOCK_TASK_PROMPT_GRACE_MS = 3000L
    }
}
