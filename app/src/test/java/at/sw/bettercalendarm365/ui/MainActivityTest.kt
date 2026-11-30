package at.sw.bettercalendarm365.ui

import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityTest {
    @Test fun startsSyncOnlyOnColdCreate() {
        WorkManagerTestInitHelper.initializeTestWorkManager(RuntimeEnvironment.getApplication())
        for (saved in listOf(null, Bundle())) {
            val controller = Robolectric.buildActivity(MainActivity::class.java).create(saved)
            try {
                val actions = ViewModelProvider(controller.get())[AccountActions::class.java]
                assertEquals(saved == null, actions.busy)
            } finally {
                controller.destroy()
            }
        }
    }
}
