package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ExamConfigManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Ruang Ujian", appName)
    }

    @Test
    fun `verify default config and exit pin validation`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = ExamConfigManager(context)
        val config = manager.getConfig()

        assertEquals("Pintar itu penting, tapi jujur jauh lebih mulia", config.schoolName)
        assertEquals("jangan lupa berdoa sebelum mengerjakan ujian", config.activityTitle)
        assertEquals("123456", config.exitPin)
        assertTrue(manager.verifyExitPin("123456"))
        assertFalse(manager.verifyExitPin("000000"))
    }
}
