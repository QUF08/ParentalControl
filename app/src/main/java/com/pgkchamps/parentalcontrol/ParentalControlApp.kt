package com.pgkchamps.parentalcontrol

import android.app.Application
import android.util.Log
import com.google.firebase.database.DatabaseException
import com.google.firebase.database.FirebaseDatabase

class ParentalControlApp : Application() {

    override fun onCreate() {
        super.onCreate()
        try {
            FirebaseDatabase.getInstance().setPersistenceEnabled(true)
        } catch (e: DatabaseException) {
            Log.w("ParentalControlApp", "Persistence already enabled or DB initialized", e)
        } catch (e: IllegalStateException) {
            Log.w("ParentalControlApp", "Firebase not yet configured (missing google-services.json)", e)
        }
    }
}