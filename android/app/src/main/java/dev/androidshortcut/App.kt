package dev.androidshortcut

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Bundle
import dev.androidshortcut.data.ShortcutRepository
import dev.androidshortcut.triggers.TriggerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class App : Application() {
    /** Long-lived scope for shortcut runs started outside a worker. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var repository: ShortcutRepository
        private set
    lateinit var env: dev.androidshortcut.data.EnvStore
        private set
    lateinit var access: dev.androidshortcut.data.AccessStore
        private set

    /** Import payload received via deep link / file, consumed by the UI. */
    val pendingImport = MutableStateFlow<String?>(null)

    @Volatile
    var startedActivities = 0
        private set

    val isInForeground get() = startedActivities > 0

    override fun onCreate() {
        super.onCreate()
        instance = this
        repository = ShortcutRepository(this)
        env = dev.androidshortcut.data.EnvStore(this)
        access = dev.androidshortcut.data.AccessStore(this)
        createChannels()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { startedActivities++ }
            override fun onActivityStopped(activity: Activity) { startedActivities-- }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        scope.launch(Dispatchers.IO) {
            repository.load()
            TriggerManager.sync(this@App)
        }
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_OUTPUT, "Kısayol bildirimleri", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "notify() ile gönderilen bildirimler"
                },
                NotificationChannel(CHANNEL_ERRORS, "Kısayol hataları", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Arka planda çalışan bir kısayol başarısız olduğunda"
                },
                NotificationChannel(CHANNEL_SERVICE, "Otomasyon dinleyicisi", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Tetikleyicileri dinleyen arka plan servisi"
                    setShowBadge(false)
                },
                NotificationChannel(CHANNEL_ACTIONS, "Açılacak bağlantılar", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Arka plandan açılamayan uygulama ve bağlantılar"
                },
            ),
        )
    }

    companion object {
        const val CHANNEL_OUTPUT = "output"
        const val CHANNEL_ERRORS = "errors"
        const val CHANNEL_SERVICE = "listener"
        const val CHANNEL_ACTIONS = "actions"

        lateinit var instance: App
            private set
    }
}
