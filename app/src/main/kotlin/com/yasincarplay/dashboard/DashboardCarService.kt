package com.yasincarplay.dashboard

import com.google.android.apps.auto.sdk.CarActivity
import com.google.android.apps.auto.sdk.CarActivityService

class DashboardCarService : CarActivityService() {
    override fun getCarActivity(): Class<out CarActivity> = TestCarActivity::class.java
}
