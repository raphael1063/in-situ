package com.lrlr.digphotocheck

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.appCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

/**
 * Judge test build: App Check debug provider, seeded with a debug token that is registered for this project only
 * for the judging period (revoked afterwards). The provider reads its secret from this preference, so seeding it
 * before installation means a sideloaded APK works without anyone copying a token from logcat.
 */
object AppCheckSetup {
    const val PROVIDER = "debug (judge build)"
    fun install() {
        val token = BuildConfig.JUDGE_APPCHECK_TOKEN
        if (token.isNotBlank()) {
            val app = FirebaseApp.getInstance()
            app.applicationContext.getSharedPreferences("com.google.firebase.appcheck.debug.store.${app.persistenceKey}", Context.MODE_PRIVATE)
                .edit().putString("com.google.firebase.appcheck.debug.DEBUG_SECRET", token).apply()
        }
        Firebase.appCheck.installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
    }
}
