package dev.pschmitt.nyetbox.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.CacheDatabaseManager
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ActiveServerGuardModule {
    @Binds
    @Singleton
    abstract fun bindActiveServerGuard(manager: CacheDatabaseManager): ActiveServerGuard
}
