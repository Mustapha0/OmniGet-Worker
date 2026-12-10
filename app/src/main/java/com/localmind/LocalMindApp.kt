package com.localmind

import android.app.Application
import android.content.Context
import com.localmind.data.ChatStore
import com.localmind.data.ModelRepository
import com.localmind.data.SettingsStore
import com.localmind.device.DeviceProfiler
import com.localmind.llm.LlamaEngine

class LocalMindApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Manual dependency container; app-scoped so a loaded model survives rotation. */
class AppContainer(context: Context) {
    val deviceProfiler = DeviceProfiler(context)
    val engine = LlamaEngine()
    val modelRepository = ModelRepository(context)
    val chatStore = ChatStore(context)
    val settingsStore = SettingsStore(context, deviceProfiler)
}
