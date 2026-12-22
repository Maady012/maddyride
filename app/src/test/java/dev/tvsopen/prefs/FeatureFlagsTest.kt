package dev.tvsopen.prefs

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeatureFlagsTest {

    private val ctx: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun defaultsComeFromTheFlagList() {
        assertFalse(FeatureFlags.isEnabled(ctx, FeatureFlags.FUEL_CALIBRATION_WIZARD))
        // Unknown keys are off, never accidentally on.
        assertFalse(FeatureFlags.isEnabled(ctx, "not_a_real_flag"))
    }

    @Test
    fun aFlagCanBeTurnedOnAndOffWithoutAnUpdate() {
        FeatureFlags.setEnabled(ctx, FeatureFlags.FUEL_CALIBRATION_WIZARD, true)
        assertTrue(FeatureFlags.isEnabled(ctx, FeatureFlags.FUEL_CALIBRATION_WIZARD))
        FeatureFlags.setEnabled(ctx, FeatureFlags.FUEL_CALIBRATION_WIZARD, false)
        assertFalse(FeatureFlags.isEnabled(ctx, FeatureFlags.FUEL_CALIBRATION_WIZARD))
    }
}
