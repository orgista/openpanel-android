package com.orgista.openpanel

import android.app.Activity
import android.os.Bundle
import android.widget.Button

/** A separate package/task without account setup or vendor overlays. */
class AppLaunchFixtureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(Button(this).apply {
            text = "Return to panel"
            setOnClickListener { finish() }
        })
    }
}
