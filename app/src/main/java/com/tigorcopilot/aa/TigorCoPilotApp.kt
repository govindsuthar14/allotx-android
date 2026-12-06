package com.tigorcopilot.aa

import android.app.Application
import com.tigorcopilot.aa.data.AppDatabase
import com.tigorcopilot.aa.data.CoPilotPrefs

class TigorCoPilotApp : Application() {
    lateinit var database: AppDatabase
        private set
    lateinit var prefs: CoPilotPrefs
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        database = AppDatabase.getInstance(this)
        prefs = CoPilotPrefs(this)
    }

    companion object {
        lateinit var instance: TigorCoPilotApp
            private set
    }
}
