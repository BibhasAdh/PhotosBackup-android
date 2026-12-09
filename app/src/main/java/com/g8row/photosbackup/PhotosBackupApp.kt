package com.g8row.photosbackup

import android.app.Application
import com.g8row.photosbackup.backup.Notifications
import com.g8row.photosbackup.data.EventLog

class PhotosBackupApp : Application() {
    override fun onCreate() {
        super.onCreate()
        EventLog.init(this)
        Notifications.createChannels(this)
    }
}
