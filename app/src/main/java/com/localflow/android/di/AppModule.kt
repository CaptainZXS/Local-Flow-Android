package com.localflow.android.di

import com.localflow.android.AndroidAlertNotifier
import com.localflow.android.AndroidBackgroundScheduler
import com.localflow.android.data.platform.AlertNotifier
import com.localflow.android.data.platform.AppCatalog
import com.localflow.android.data.platform.BackgroundWorkScheduler
import com.localflow.android.data.platform.NetworkObservationSource
import com.localflow.android.data.platform.ProbeRunner
import com.localflow.android.data.platform.VpnControl
import com.localflow.android.network.AndroidAppCatalog
import com.localflow.android.network.AndroidNetworkDataSource
import com.localflow.android.network.AndroidProbeRunner
import com.localflow.android.network.vpn.EncryptedFileVpnProfileStore
import com.localflow.android.network.vpn.VpnProfileStorage
import com.localflow.android.network.vpn.WireGuardVpnController
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AppBindingsModule {
    @Binds
    @Singleton
    abstract fun bindNetworkObservationSource(impl: AndroidNetworkDataSource): NetworkObservationSource

    @Binds
    @Singleton
    abstract fun bindAppCatalog(impl: AndroidAppCatalog): AppCatalog

    @Binds
    @Singleton
    abstract fun bindProbeRunner(impl: AndroidProbeRunner): ProbeRunner

    @Binds
    @Singleton
    abstract fun bindBackgroundWorkScheduler(impl: AndroidBackgroundScheduler): BackgroundWorkScheduler

    @Binds
    @Singleton
    abstract fun bindAlertNotifier(impl: AndroidAlertNotifier): AlertNotifier

    @Binds
    @Singleton
    abstract fun bindVpnControl(impl: WireGuardVpnController): VpnControl

    @Binds
    @Singleton
    abstract fun bindVpnProfileStorage(impl: EncryptedFileVpnProfileStore): VpnProfileStorage
}
