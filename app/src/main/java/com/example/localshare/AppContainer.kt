package com.example.localshare

import android.content.Context
import androidx.room.Room
import com.example.localshare.data.db.AppDatabase
import com.example.localshare.data.network.LocalApiClient
import com.example.localshare.data.repo.HostServerManager
import com.example.localshare.data.repo.LocalShareRepository

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val db: AppDatabase = Room.databaseBuilder(
        appContext,
        AppDatabase::class.java,
        "local_share.db"
    ).fallbackToDestructiveMigration().build()

    val hostServerManager = HostServerManager(appContext, db)
    val apiClient = LocalApiClient(appContext)

    val repository = LocalShareRepository(
        context = appContext,
        db = db,
        hostManager = hostServerManager,
        apiClient = apiClient
    )
}
