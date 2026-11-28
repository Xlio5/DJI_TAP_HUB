package com.tunnathub.app.guard.runtime

import android.content.Context
import com.tunnathub.app.guard.core.NetworkController
import com.tunnathub.app.guard.core.PackageDjiUidResolver
import com.tunnathub.app.guard.core.RadioController
import com.tunnathub.app.guard.core.RootChannelTransport
import com.tunnathub.app.guard.core.SystemProcessTransport
import com.tunnathub.app.guard.settings.GuardPreferences

object GuardRuntimeFactory {
    fun create(context: Context): GuardController = GuardController(
        store = GuardPreferences(context.applicationContext),
        radio = RadioController(SystemProcessTransport()),
        network = NetworkController(RootChannelTransport()),
        uidResolver = PackageDjiUidResolver(context.applicationContext)
    )
}
