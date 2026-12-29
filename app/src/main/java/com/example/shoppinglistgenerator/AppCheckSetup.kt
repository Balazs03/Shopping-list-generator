package com.example.shoppinglistgenerator

import com.google.firebase.Firebase
import com.google.firebase.appcheck.appCheck

/**
 * Firebase App Check: a Firebase csak a valódi appból érkező kéréseket fogadja el
 * (az AI Logic-nál ez kötelező).
 *
 * A szolgáltatót az [appCheckProviderFactory] adja: debug buildben a debug provider
 * (emulátorhoz, a tokent a Logcat "DebugAppCheckProvider" sorából kell felvenni a konzolban),
 * release buildben a Play Integrity. Lásd: src/debug és src/release.
 */
object AppCheckSetup {
    private var installed = false

    fun install() {
        if (installed) return
        Firebase.appCheck.installAppCheckProviderFactory(appCheckProviderFactory())
        installed = true
    }
}
