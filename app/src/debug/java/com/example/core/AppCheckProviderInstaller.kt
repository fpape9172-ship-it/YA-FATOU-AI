package com.example.core

import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

internal fun installDebugAppCheckProvider(appCheck: FirebaseAppCheck) {
    appCheck.installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
}

internal fun installReleaseAppCheckProvider(appCheck: FirebaseAppCheck) {
    error("Release App Check provider is not used in Debug builds.")
}
