package com.koda.dev.core.data

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    private val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `sessions` (
                    `id` TEXT NOT NULL,
                    `projectId` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `messages` (
                    `id` TEXT NOT NULL,
                    `sessionId` TEXT NOT NULL,
                    `role` TEXT NOT NULL,
                    `content` TEXT NOT NULL,
                    `toolCallsJson` TEXT,
                    `toolCallId` TEXT,
                    `timestamp` INTEGER NOT NULL,
                    PRIMARY KEY(`id`),
                    FOREIGN KEY(`sessionId`) REFERENCES `sessions`(`id`) ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_sessionId` ON `messages`(`sessionId`)")
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `pending_changes` (
                    `id` TEXT NOT NULL,
                    `sessionId` TEXT NOT NULL,
                    `filePath` TEXT NOT NULL,
                    `changeType` TEXT NOT NULL,
                    `originalContent` TEXT,
                    `proposedContent` TEXT,
                    `createdAt` INTEGER NOT NULL,
                    `status` TEXT NOT NULL,
                    PRIMARY KEY(`id`),
                    FOREIGN KEY(`sessionId`) REFERENCES `sessions`(`id`) ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_changes_sessionId` ON `pending_changes`(`sessionId`)")
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `provider_configs` (
                    `id` TEXT NOT NULL,
                    `providerType` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `model` TEXT NOT NULL,
                    `baseUrl` TEXT NOT NULL,
                    `temperature` REAL NOT NULL,
                    `maxTokens` INTEGER NOT NULL,
                    `systemPrompt` TEXT,
                    `isDefault` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
            """.trimIndent())
        }
    }

    private val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `thinking` TEXT")
        }
    }

    private val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `attachmentsJson` TEXT")
        }
    }

    private val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `pending_changes` ADD COLUMN `originalHash` TEXT")
            db.execSQL("ALTER TABLE `pending_changes` ADD COLUMN `proposedHash` TEXT")
        }
    }

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "kodadev.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .build()

    @Provides
    fun provideProjectDao(db: AppDatabase): ProjectDao = db.projectDao()

    @Provides
    fun provideSessionDao(db: AppDatabase): SessionDao = db.sessionDao()

    @Provides
    fun provideMessageDao(db: AppDatabase): MessageDao = db.messageDao()

    @Provides
    fun providePendingChangeDao(db: AppDatabase): PendingChangeDao = db.pendingChangeDao()

    @Provides
    fun provideProviderConfigDao(db: AppDatabase): ProviderConfigDao = db.providerConfigDao()

    @Provides
    @Singleton
    fun provideApiKeyStorage(store: SecureKeyStore): ApiKeyStorage = store

    @Provides
    @Singleton
    fun provideGitConfigPreferencesRepository(
        impl: DefaultGitConfigPreferencesRepository
    ): GitConfigPreferencesRepository = impl

    @Provides
    @Singleton
    fun provideSttPreferencesRepository(
        impl: DefaultSttPreferencesRepository
    ): SttPreferencesRepository = impl

    @Provides
    @Singleton
    fun provideCloudSyncManager(
        settingsRepository: SettingsRepository,
        gitHubGistSyncClient: com.koda.dev.core.data.sync.GitHubGistSyncClient,
        syncAccountStorage: com.koda.dev.core.data.sync.SyncAccountStorage,
        gitConfigRepository: GitConfigPreferencesRepository
    ): com.koda.dev.core.data.sync.CloudSyncManager =
        com.koda.dev.core.data.sync.DefaultCloudSyncManager(
            settingsRepository,
            gitHubGistSyncClient,
            syncAccountStorage,
            gitConfigRepository
        )

    @Provides
    @Singleton
    fun provideTerminalPreferencesRepository(impl: DefaultTerminalPreferencesRepository): TerminalPreferencesRepository = impl

    @Provides
    @Singleton
    fun provideWebSearchPreferencesRepository(impl: com.koda.dev.core.data.web.DefaultWebSearchPreferencesRepository): com.koda.dev.core.data.web.WebSearchPreferencesRepository = impl

    @Provides
    @Singleton
    fun provideWebSearchClient(preferencesRepository: com.koda.dev.core.data.web.WebSearchPreferencesRepository): com.koda.dev.core.data.web.WebSearchClient =
        com.koda.dev.core.data.web.DefaultWebSearchClient(preferencesRepository)

    @Provides
    @Singleton
    fun provideWebPageFetcher(): com.koda.dev.core.data.web.WebPageFetcher =
        com.koda.dev.core.data.web.DefaultWebPageFetcher()
}
