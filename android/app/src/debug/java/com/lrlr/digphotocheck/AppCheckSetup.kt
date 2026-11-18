package com.lrlr.digphotocheck

import com.google.firebase.Firebase
import com.google.firebase.appcheck.appCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

/**
 * Debug builds: App Check debug provider. On first run it logs
 * "Enter this debug secret into the allow list ..." (tag DebugAppCheckProvider); that secret must be registered
 * for the Android app (console or App Check REST debugTokens). Never commit the secret.
 */
object AppCheckSetup {
    const val PROVIDER = "debug"
    fun install() = Firebase.appCheck.installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
}
