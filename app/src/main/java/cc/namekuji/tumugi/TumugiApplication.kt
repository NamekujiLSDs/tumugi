package cc.namekuji.tumugi

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import cc.namekuji.tumugi.di.appModule
import cc.namekuji.tumugi.sync.ProgressSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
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

        // 通信が使えるようになったら読書進捗を同期する（オフラインで読んだ分を送り、ほかの端末の分を取る）。
        // 登録した時点で通信できれば onAvailable がすぐ呼ばれるので、起動直後の同期もこれで行われる。
        // https://developer.android.com/reference/android/net/ConnectivityManager#registerDefaultNetworkCallback(android.net.ConnectivityManager.NetworkCallback)
        val sync: ProgressSync = get()
        val scope: CoroutineScope = get()
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch { sync.syncAll() }
                }
            }
        )
    }
}
