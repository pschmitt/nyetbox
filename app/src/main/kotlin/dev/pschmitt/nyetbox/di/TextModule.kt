package dev.pschmitt.nyetbox.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.pschmitt.nyetbox.ui.common.TextResolver
import dev.pschmitt.nyetbox.ui.common.textResolver

/** Gives data-layer classes a [TextResolver] so user-visible messages come from resources. */
@Module
@InstallIn(SingletonComponent::class)
object TextModule {
    @Provides
    fun provideTextResolver(@ApplicationContext context: Context): TextResolver =
        context.textResolver()
}
