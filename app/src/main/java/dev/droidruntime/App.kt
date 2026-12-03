package dev.droidruntime

import android.app.Application
import dev.droidruntime.data.Store
import dev.droidruntime.termux.RunCommandBridge
import dev.droidruntime.termux.TermuxBridge

class App : Application() {
    val bridge: TermuxBridge by lazy { RunCommandBridge(this) }
    val store by lazy { Store(this) }
    val helperScript: String by lazy { assets.open("drt.sh").bufferedReader().readText() }
}
