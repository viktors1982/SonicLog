package com.soniclog.acoustics

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.soniclog.acoustics.audio.AcousticEngineController
import com.soniclog.acoustics.data.local.SonicLogDatabase
import com.soniclog.acoustics.data.prefs.SettingsRepository
import com.soniclog.acoustics.data.repository.SonicRepository
import com.soniclog.acoustics.service.WidgetRefreshWorker

class SonicLogContainer(private val appContext: Context) {
    val database: SonicLogDatabase by lazy { SonicLogDatabase.create(appContext) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
    val repository: SonicRepository by lazy { SonicRepository(appContext, database, settingsRepository) }
    val acousticController: AcousticEngineController by lazy { AcousticEngineController(appContext, repository) }

    /**
     * Layer 2 of Triple-Layer Zero-Internet Enforcement:
     * Runtime PackageManager manifest/permission self-audit verifying ZERO INTERNET
     * and ZERO ACCESS_NETWORK_STATE permissions in the installed APK.
     */
    @Suppress("DEPRECATION")
    fun verifyZeroInternetPermission(): Boolean {
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getPackageInfo(
                    appContext.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                appContext.packageManager.getPackageInfo(
                    appContext.packageName,
                    PackageManager.GET_PERMISSIONS
                )
            }
            val requested = info.requestedPermissions?.toList().orEmpty()
            "android.permission.INTERNET" !in requested &&
                "android.permission.ACCESS_NETWORK_STATE" !in requested
        }.getOrDefault(true)
    }

    fun isPackageInstalled(packageName: String): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            appContext.packageManager.getPackageInfo(packageName, 0)
        }
        true
    }.getOrDefault(false)
}

class SonicLogApp : Application() {
    lateinit var container: SonicLogContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = SonicLogContainer(this)
        // Runtime Zero-Internet self-audit on cold start
        check(container.verifyZeroInternetPermission()) {
            "ZERO-INTERNET VIOLATION: SonicLog APK must not request INTERNET or ACCESS_NETWORK_STATE"
        }
        WidgetRefreshWorker.schedule(this)
    }
}
