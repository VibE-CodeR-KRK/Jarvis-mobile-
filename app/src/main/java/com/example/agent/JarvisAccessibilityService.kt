package com.example.agent

/**
 * Package protection registry retained for security policy checks and tests.
 *
 * The Android AccessibilityService implementation, UI-tree scraping, and gesture
 * automation were removed in PALM V1; this object holds no service bindings or
 * live device-control hooks.
 */
object JarvisAccessibilityService {

    private val PROTECTED_PACKAGES = setOf(
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.miui.securitycenter",
        "com.miui.packageinstaller",
        "com.miui.guardprovider",
        "com.lbe.security.miui",
        "com.xiaomi.account",
        "com.google.android.gms",
    )

    fun isProtectedPackage(packageName: String): Boolean = packageName in PROTECTED_PACKAGES
}
