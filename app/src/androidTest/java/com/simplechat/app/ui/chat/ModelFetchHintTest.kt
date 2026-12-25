package com.simplechat.app.ui.chat

import android.content.res.Configuration
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.R
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelFetchHintTest {
    @Test fun partialRefreshFormatsBothCountsAndFailureDetailsInChineseAndEnglish() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val failures = listOf("Relay A · offline", "Relay B · HTTP 403")
        val hint = partialModelFetchHint(requestCount = 3, failures = failures)
        for (locale in listOf(Locale.SIMPLIFIED_CHINESE, Locale.ENGLISH)) {
            val config = Configuration(context.resources.configuration).apply { setLocale(locale) }
            val localized = context.createConfigurationContext(config)
            assertEquals(locale.language == "zh", localized.resources.getBoolean(R.bool.ui_is_cjk))
            val message = localized.getString(hint.resId, *hint.args.toTypedArray())
            assertEquals(localized.getString(R.string.models_fetch_partial, 1, 2, failures.joinToString("\n")), message)
            assertEquals(failures, message.lines().drop(1))
        }
    }
}
