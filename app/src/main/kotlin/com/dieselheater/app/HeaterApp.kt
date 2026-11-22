package com.dieselheater.app

import android.app.Application
import com.dieselheater.app.data.FileStores
import com.dieselheater.app.service.Notifications

/** Process-wide singletons: the app's JSON files, and the notification channels (created once, idempotent). */
class HeaterApp : Application() {
    val stores: FileStores by lazy { FileStores(filesDir) }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
    }
}
