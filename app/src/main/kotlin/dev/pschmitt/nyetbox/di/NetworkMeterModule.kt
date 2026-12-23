package dev.pschmitt.nyetbox.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.pschmitt.nyetbox.sync.ActiveNetworkMeter
import dev.pschmitt.nyetbox.sync.NetworkMeter

@Module
@InstallIn(SingletonComponent::class)
abstract class NetworkMeterModule {
    @Binds abstract fun bindNetworkMeter(meter: ActiveNetworkMeter): NetworkMeter
}
