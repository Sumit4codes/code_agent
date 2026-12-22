package com.koda.dev.core.agent

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AgentModule {

    @Provides
    @Singleton
    fun provideToolRegistry(): ToolRegistry = ToolRegistry

    @Provides
    @Singleton
    fun provideAgentImageStore(
        @ApplicationContext context: Context
    ): AgentImageStore = FileAgentImageStore(context)
}
