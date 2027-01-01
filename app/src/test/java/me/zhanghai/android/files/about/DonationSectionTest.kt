/*
 * Copyright (c) 2026 OpenManager Mod
 * All Rights Reserved.
 */

package me.zhanghai.android.files.about

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The customized About screen must not expose upstream author contact, donation, or social
 * channel controls. The views stay in the layout for stable view binding, but are hidden at runtime.
 */
class DonationSectionTest {

    private val main: File =
        File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")

    @Test
    fun authorDonationAndChannelSurfacesStayHidden() {
        val source = File(main, "java/me/zhanghai/android/files/about/AboutFragment.kt").readText()
        assertTrue(source.contains("binding.telegramLayout.visibility = View.GONE"))
        assertTrue(source.contains("binding.cardAuthor.visibility = View.GONE"))
        assertTrue(source.contains("binding.cardDonate.visibility = View.GONE"))
        assertFalse(source.contains("DONATE_BINANCE_URL"))
        assertFalse(source.contains("DONATE_PAYPAL_URL"))
        assertFalse(source.contains("CryptoDonateDialogFragment.WALLETS"))
    }

    @Test
    fun hiddenViewsRemainAvailableForViewBinding() {
        val layout = File(main, "res/layout/about_fragment.xml").readText()
        assertTrue(layout.contains("android:id=\"@+id/telegramLayout\""))
        assertTrue(layout.contains("android:id=\"@+id/cardAuthor\""))
        assertTrue(layout.contains("android:id=\"@+id/cardDonate\""))
    }
}
