package dev.lily.app.tiles64

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import org.junit.Rule
import org.junit.Test

/** 64px/米 小镇的 JVM 预览图：不用模拟器就能看画面 */
class Town64ScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1080,
            screenHeight = 2400,
            density = Density.MEDIUM,
            softButtons = false,
        ),
        showSystemUi = false,
    )

    @Test
    fun town64() {
        paparazzi.snapshot { T64Screen(preview = true) }
    }
}
