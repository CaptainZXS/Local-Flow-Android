package com.localflow.android.domain.di

import com.localflow.android.domain.DefaultLocalFlowEngine
import com.localflow.android.domain.LocalFlowEngine
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DomainModule {
    @Binds
    @Singleton
    abstract fun bindLocalFlowEngine(impl: DefaultLocalFlowEngine): LocalFlowEngine
}
