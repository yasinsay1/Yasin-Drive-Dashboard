package com.yasincarplay.dashboard

import android.os.Bundle
import com.google.android.apps.auto.sdk.CarActivity

class TestCarActivity : CarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Hide the SDK's own header and menu button so the screen is entirely ours.
        carUiController.statusBarController.hideAppHeader()
        carUiController.menuController.hideMenuButton()
        setContentView(TestScreenView(this))
    }
}
