package com.kaori.learnhelper.data

import android.content.Context
import com.kaori.learnhelper.network.QwenApi

object AppGraph {
    @Volatile
    private var repository: AppRepository? = null

    @Volatile
    private var qwenApi: QwenApi? = null

    fun repository(context: Context): AppRepository {
        return repository ?: synchronized(this) {
            repository ?: AppRepository(context.applicationContext).also { repository = it }
        }
    }

    fun aiBatchManager(context: Context): AiBatchManager = repository(context).aiTaskManager

    fun qwenApi(): QwenApi {
        return qwenApi ?: synchronized(this) {
            qwenApi ?: QwenApi().also { qwenApi = it }
        }
    }
}
