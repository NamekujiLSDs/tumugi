package cc.namekuji.tumugi

import android.app.Application
import cc.namekuji.tumugi.di.appModule
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.koin.core.logger.Level

class TumugiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidLogger(Level.ERROR)
            androidContext(this@TumugiApplication)
            modules(appModule)
        }
    }
}
