package com.activetour.wbbotcontroller

import android.app.Application
import com.activetour.wbbotcontroller.utils.AppLog
import com.activetour.wbbotcontroller.utils.PreferencesManager
import com.activetour.wbbotcontroller.utils.SystemJournal

class BotControllerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PreferencesManager(this).removeRetiredSettings()
        SystemJournal.initialize(this)
        AppLog.i("Приложение", "Приложение запущено.")
    }
}
