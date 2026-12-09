package com.g8row.photosbackup.data

import android.content.Context

/**
 * The private API has no known album lookup, so the app keeps its own
 * folder name -> Google album key record (port of GoogleAlbumRegistry).
 */
class AlbumRegistry(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("google_albums", Context.MODE_PRIVATE)

    fun key(name: String): String? = prefs.getString(name, null)

    fun put(name: String, key: String) {
        prefs.edit().putString(name, key).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}
