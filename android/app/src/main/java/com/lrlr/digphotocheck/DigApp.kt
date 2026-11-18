package com.lrlr.digphotocheck

import android.app.Application
import com.google.firebase.Firebase
import com.google.firebase.initialize
import com.lrlr.digphotocheck.data.ConsentStore
import com.lrlr.digphotocheck.data.GuideStore
import com.lrlr.digphotocheck.data.PhotoRepository

/** Initializes Firebase and installs the App Check provider before any Firebase AI Logic call; holds the app stores. */
class DigApp : Application() {
    val guides by lazy { GuideStore(this) }
    val consent by lazy { ConsentStore(this) }
    val photos by lazy { PhotoRepository(this, guides) }

    override fun onCreate() {
        super.onCreate()
        Firebase.initialize(context = this)
        AppCheckSetup.install() // per build type: src/debug (debug provider) or src/release (Play Integrity)
    }
}
