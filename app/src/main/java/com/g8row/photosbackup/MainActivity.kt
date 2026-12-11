package com.g8row.photosbackup

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.g8row.photosbackup.ui.AppRoot
import com.g8row.photosbackup.ui.theme.PhotosBackupTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PhotosBackupTheme { AppRoot() }
        }
    }
}
