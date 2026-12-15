package dev.lily.app.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HealthConnectManifestTest {

    @Test
    fun permissionUsageIntentResolvesToRationaleActivity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent("android.intent.action.VIEW_PERMISSION_USAGE")
            .addCategory(Intent.CATEGORY_DEFAULT)
            .addCategory("android.intent.category.HEALTH_PERMISSIONS")
            .setPackage(context.packageName)
        val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        assertNotNull(resolved)
        assertEquals(
            HealthPermissionRationaleActivity::class.java.name,
            resolved?.activityInfo?.name,
        )
    }
}
