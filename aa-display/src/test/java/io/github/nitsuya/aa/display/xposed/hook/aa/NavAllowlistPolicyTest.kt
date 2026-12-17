package io.github.nitsuya.aa.display.xposed.hook.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavAllowlistPolicyTest {

    private val aa18Allowlist =
        "com.google.android.apps.gmm.dev,com.google.android.apps.gmm.car," +
            "com.google.android.apps.gmm.fishfood,com.google.android.apps.gmm," +
            "com.google.android.apps.gmm.qp,com.google.android.apps.maps," +
            "com.waze,com.waze.alpha," +
            "com.google.android.apps.auto.sdk.samples.chargingstations," +
            "com.google.android.apps.auto.sdk.samples.navigation," +
            "com.locnall.KimGiSa:21000"

    @Test
    fun appendsPackageToAa18Allowlist() {
        val updated = NavAllowlistPolicy.appendPackageIfAllowlist(aa18Allowlist, "com.aadisplayplus.app")
        assertEquals("$aa18Allowlist,com.aadisplayplus.app", updated)
    }

    @Test
    fun returnsNullWhenPackageAlreadyPresentWithOrWithoutVersion() {
        assertNull(
            NavAllowlistPolicy.appendPackageIfAllowlist(
                "$aa18Allowlist,com.aadisplayplus.app",
                "com.aadisplayplus.app",
            )
        )
        assertNull(
            NavAllowlistPolicy.appendPackageIfAllowlist(
                "$aa18Allowlist,com.aadisplayplus.app:100",
                "com.aadisplayplus.app",
            )
        )
    }

    @Test
    fun returnsNullForEmptyOrBlankDenylistDefault() {
        assertNull(NavAllowlistPolicy.appendPackageIfAllowlist("", "com.aadisplayplus.app"))
        assertNull(NavAllowlistPolicy.appendPackageIfAllowlist("   ", "com.aadisplayplus.app"))
        assertNull(NavAllowlistPolicy.appendPackageIfAllowlist(null, "com.aadisplayplus.app"))
    }

    @Test
    fun returnsNullForNonAnchorDenylistString() {
        assertNull(
            NavAllowlistPolicy.appendPackageIfAllowlist(
                "com.some.blocked.app,com.another.blocked.app",
                "com.aadisplayplus.app",
            )
        )
    }
}
