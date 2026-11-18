package com.lrlr.digphotocheck

import android.app.Application
import com.google.firebase.Firebase
import com.google.firebase.initialize

/** Initializes Firebase and installs the App Check provider before any Firebase AI Logic call. */
class DigApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Firebase.initialize(context = this)
        AppCheckSetup.install() // per build type: src/debug (debug provider) or src/release (Play Integrity)
    }
}
