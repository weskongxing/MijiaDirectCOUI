package com.mijiadirect.coui.ui

/** Starts only the application process. No parameters, permissions, commands or data are exposed. */
class WakeActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
