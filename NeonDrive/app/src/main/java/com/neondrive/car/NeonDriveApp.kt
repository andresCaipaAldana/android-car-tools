package com.neondrive.car

import android.app.Application
import com.neondrive.car.data.Prefs
import com.neondrive.car.voice.VoiceNavigator

class NeonDriveApp : Application() {

    lateinit var prefs: Prefs
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        prefs.ensurePreprogrammedDefaults()
        VoiceNavigator.init(this)
    }

    companion object {
        lateinit var instance: NeonDriveApp
            private set

        @Volatile
        var isMainUiVisible: Boolean = false
    }
}
