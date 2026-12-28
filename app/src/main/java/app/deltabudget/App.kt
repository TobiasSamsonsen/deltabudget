package app.deltabudget

import android.app.Application
import android.content.Context

class App : Application() {
    val repo by lazy { Repo(this) }

    override fun onCreate() {
        super.onCreate()
        Surfaces.createChannel(this)
        TickReceiver.schedule(this)
    }
}

val Context.repo get() = (applicationContext as App).repo
