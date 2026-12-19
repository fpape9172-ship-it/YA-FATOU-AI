package com.example.core

import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

internal fun installDebugAppCheckProvider(appCheck: FirebaseAppCheck) {
    error("DebugAppCheckProviderFactory is disabled and physically excluded from Release builds.")
}

internal fun installReleaseAppCheckProvider(appCheck: FirebaseAppCheck) {
    appCheck.installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
}
