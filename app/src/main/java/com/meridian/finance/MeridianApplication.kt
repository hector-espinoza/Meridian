package com.meridian.finance

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.meridian.finance.data.local.PreferencesRepository
import com.meridian.finance.data.remote.MarketApiClient
import com.meridian.finance.data.repository.LiveMarketMemoryStore
import com.meridian.finance.data.repository.PortfolioRepository
import com.meridian.finance.data.worker.MarketCloseSyncWorker
import com.meridian.finance.notifications.MeridianNotificationManager
import com.meridian.finance.security.BiometricKeystoreManager
import com.meridian.finance.security.DeviceSecurityInspector
import com.meridian.finance.security.HardwarePepperManager
import com.meridian.finance.security.VaultMetadataStore
import com.meridian.finance.security.VaultSessionManager

class MeridianApplication : Application() {

    lateinit var preferencesRepository: PreferencesRepository
        private set
    lateinit var liveMarketMemoryStore: LiveMarketMemoryStore
        private set
    lateinit var marketApiClient: MarketApiClient
        private set
    lateinit var notificationManager: MeridianNotificationManager
        private set
    lateinit var vaultMetadataStore: VaultMetadataStore
        private set
    lateinit var biometricKeystoreManager: BiometricKeystoreManager
        private set
    lateinit var hardwarePepperManager: HardwarePepperManager
        private set
    lateinit var deviceSecurityInspector: DeviceSecurityInspector
        private set
    lateinit var vaultSessionManager: VaultSessionManager
        private set
    lateinit var portfolioRepository: PortfolioRepository
        private set

    override fun onCreate() {
        super.onCreate()
        preferencesRepository = PreferencesRepository(this)
        liveMarketMemoryStore = LiveMarketMemoryStore()
        marketApiClient = MarketApiClient()
        notificationManager = MeridianNotificationManager(this)
        notificationManager.ensureChannelsCreated()
        vaultMetadataStore = VaultMetadataStore(this)
        biometricKeystoreManager = BiometricKeystoreManager(this)
        hardwarePepperManager = HardwarePepperManager()
        deviceSecurityInspector = DeviceSecurityInspector(this)
        vaultSessionManager = VaultSessionManager(
            context = this,
            metadataStore = vaultMetadataStore,
            biometricManager = biometricKeystoreManager,
            hardwarePepperManager = hardwarePepperManager,
            liveMemoryStore = liveMarketMemoryStore
        )
        portfolioRepository = PortfolioRepository(
            activeDatabase = vaultSessionManager.activeDatabase,
            preferencesRepository = preferencesRepository,
            apiClient = marketApiClient,
            liveStore = liveMarketMemoryStore
        )

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                vaultSessionManager.onAppForegrounded()
            }

            override fun onStop(owner: LifecycleOwner) {
                vaultSessionManager.onAppBackgrounded()
            }
        })

        MarketCloseSyncWorker.scheduleDailyAfterMarketClose(this)
    }
}
