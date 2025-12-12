package com.nouzen.siaprak.utils

import android.app.Activity
import android.view.WindowManager

/**
 * Utility class untuk mengontrol brightness layar.
 * Digunakan saat FaceRegistration dan FaceRecognition untuk memaksimalkan kualitas gambar.
 */
object BrightnessHelper {
    
    private var originalBrightness: Float = -1f
    
    /**
     * Set brightness layar ke maksimum dan simpan nilai asli
     */
    fun setMaxBrightness(activity: Activity) {
        val layoutParams = activity.window.attributes
        originalBrightness = layoutParams.screenBrightness
        layoutParams.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
        activity.window.attributes = layoutParams
    }
    
    /**
     * Kembalikan brightness ke nilai semula
     */
    fun restoreBrightness(activity: Activity) {
        val layoutParams = activity.window.attributes
        layoutParams.screenBrightness = if (originalBrightness >= 0) {
            originalBrightness
        } else {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        activity.window.attributes = layoutParams
        originalBrightness = -1f
    }
}
