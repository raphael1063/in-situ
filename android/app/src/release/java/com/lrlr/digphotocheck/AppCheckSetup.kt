package com.lrlr.digphotocheck

import com.google.firebase.Firebase
import com.google.firebase.appcheck.appCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

/** Release builds: App Check with Play Integrity (needs the app linked in Play Console and its signing SHA-256 registered). */
object AppCheckSetup {
    const val PROVIDER = "playintegrity"
    fun install() = Firebase.appCheck.installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
}
