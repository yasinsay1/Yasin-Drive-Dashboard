package com.yasincarplay.dashboard

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

class InfoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            setText(R.string.phone_info)
            textSize = 18f
            gravity = Gravity.CENTER
        })
    }
}
