package com.example

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.example.brain.configureAppCheck
import com.example.brain.resolveReleaseRecaptchaSiteKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppCheckHelperTest {

    @Test
    fun resolveReleaseRecaptchaSiteKeyLoadsNonBlankResourceDirectly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolved = resolveReleaseRecaptchaSiteKey(context)
        assertNotNull("Expected R.string.recaptcha_site_key to be present in resources", resolved)
        assertFalse("Expected R.string.recaptcha_site_key to be non-blank", resolved!!.isBlank())
    }

    @Test
    fun resolveReleaseRecaptchaSiteKeyRequestsExpectedResourceIdAndHandlesMissingOrBlank() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var requestedId = 0
        val missing = resolveReleaseRecaptchaSiteKey(context) { resId ->
            requestedId = resId
            throw Resources.NotFoundException("Simulated missing key")
        }
        assertEquals(R.string.recaptcha_site_key, requestedId)
        assertNull(missing)

        val blank = resolveReleaseRecaptchaSiteKey(context) { "   " }
        assertNull(blank)
    }

    @Test
    fun configureAppCheckDoesNotThrowInTestContext() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        configureAppCheck(context, null)
    }
}
