package com.example.data

import android.content.Context
import android.widget.ImageView
import com.example.R

class ExamConfigManager(private val context: Context) {

    fun getConfig(): ExamConfig {
        return ExamConfig(
            schoolName = context.getString(R.string.default_school_name),
            activityTitle = context.getString(R.string.default_activity_title),
            examUrl = context.getString(R.string.default_exam_url),
            exitPin = DEFAULT_EXIT_PIN
        )
    }

    fun verifyExitPin(inputPin: String): Boolean {
        return inputPin.trim() == DEFAULT_EXIT_PIN
    }

    fun loadLogoInto(imageView: ImageView) {
        imageView.setImageResource(R.drawable.logo)
    }

    companion object {
        const val DEFAULT_EXIT_PIN = "123456"
    }
}
