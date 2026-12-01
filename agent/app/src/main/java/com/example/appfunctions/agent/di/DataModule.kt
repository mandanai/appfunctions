/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.example.appfunctions.agent.di

import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import com.example.appfunctions.agent.BuildConfig
import com.example.appfunctions.agent.data.AndroidLiveAudioSession
import com.example.appfunctions.agent.data.AppInteractionSessionRepository
import com.example.appfunctions.agent.data.AssetBundledDataPolicySource
import com.example.appfunctions.agent.data.AssetBundledToolPolicySource
import com.example.appfunctions.agent.data.BundledDataPolicySource
import com.example.appfunctions.agent.data.BundledToolPolicySource
import com.example.appfunctions.agent.data.ChatRepository
import com.example.appfunctions.agent.data.ConversationRepository
import com.example.appfunctions.agent.data.DataStoreProviderProfileRepository
import com.example.appfunctions.agent.data.DataStoreSettingsRepository
import com.example.appfunctions.agent.data.FileDownloadHelper
import com.example.appfunctions.agent.data.FileDownloadHelperImpl
import com.example.appfunctions.agent.data.InMemoryAppInteractionSessionRepository
import com.example.appfunctions.agent.data.InMemoryPendingIntentRepository
import com.example.appfunctions.agent.data.LlmProviderFactoryImpl
import com.example.appfunctions.agent.data.PendingIntentRepository
import com.example.appfunctions.agent.data.ResultImageReader
import com.example.appfunctions.agent.data.ResultImageReaderImpl
import com.example.appfunctions.agent.data.RoomChatRepository
import com.example.appfunctions.agent.data.RoomConversationRepository
import com.example.appfunctions.agent.data.RoomDiagnosticsRecorder
import com.example.appfunctions.agent.data.RoomDiagnosticsRepository
import com.example.appfunctions.agent.data.RoomToolExecutionJournal
import com.example.appfunctions.agent.data.SettingsDataPolicySource
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.data.ToolExecutionJournal
import com.example.appfunctions.agent.data.db.AppDatabase
import com.example.appfunctions.agent.data.db.MIGRATION_4_5
import com.example.appfunctions.agent.data.db.MIGRATION_5_6
import com.example.appfunctions.agent.data.db.MIGRATION_6_7
import com.example.appfunctions.agent.data.db.MIGRATION_7_8
import com.example.appfunctions.agent.data.db.MIGRATION_8_9
import com.example.appfunctions.agent.data.db.MIGRATION_9_10
import com.example.appfunctions.agent.data.db.dao.ChatDao
import com.example.appfunctions.agent.data.db.dao.ConversationDao
import com.example.appfunctions.agent.data.db.dao.DiagnosticsDao
import com.example.appfunctions.agent.data.db.dao.ToolExecutionDao
import com.example.appfunctions.agent.data.security.CredentialsDataStore
import com.example.appfunctions.agent.data.security.KeystoreCredentialRepository
import com.example.appfunctions.agent.data.security.KeystoreSecretCipher
import com.example.appfunctions.agent.data.security.SecretCipher
import com.example.appfunctions.agent.domain.LiveAudioSessionFactory
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsEnvironment
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsRecorder
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsRepository
import com.example.appfunctions.agent.domain.execution.AgentLoopLimitsProvider
import com.example.appfunctions.agent.domain.execution.ChatConfirmationGate
import com.example.appfunctions.agent.domain.execution.ConfirmationGate
import com.example.appfunctions.agent.domain.execution.SettingsAgentLoopLimitsProvider
import com.example.appfunctions.agent.domain.policy.DataPolicySource
import com.example.appfunctions.agent.llm.configuration.BuiltInGeminiKey
import com.example.appfunctions.agent.llm.configuration.CredentialRepository
import com.example.appfunctions.agent.llm.configuration.DefaultProviderResolver
import com.example.appfunctions.agent.llm.configuration.ProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.security.TransportPolicy
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import javax.inject.Qualifier
import javax.inject.Singleton

/** The HTTP client for OpenAI-compatible servers, as opposed to the shared one. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class OpenAiHttpClient

val Context.settingsDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "settings")

val Context.credentialsDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "credentials")

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds
    @Singleton
    abstract fun bindSettingsRepository(impl: DataStoreSettingsRepository): SettingsRepository

    @Binds
    @Singleton
    abstract fun bindChatRepository(impl: RoomChatRepository): ChatRepository

    @Binds
    @Singleton
    abstract fun bindConversationRepository(impl: RoomConversationRepository): ConversationRepository

    @Binds
    abstract fun bindAgentLoopLimitsProvider(impl: SettingsAgentLoopLimitsProvider): AgentLoopLimitsProvider

    @Binds
    abstract fun bindConfirmationGate(impl: ChatConfirmationGate): ConfirmationGate

    @Binds
    @Singleton
    abstract fun bindBundledToolPolicySource(impl: AssetBundledToolPolicySource): BundledToolPolicySource

    @Binds
    @Singleton
    abstract fun bindBundledDataPolicySource(impl: AssetBundledDataPolicySource): BundledDataPolicySource

    @Binds
    @Singleton
    abstract fun bindDataPolicySource(impl: SettingsDataPolicySource): DataPolicySource

    @Binds
    @Singleton
    abstract fun bindToolExecutionJournal(impl: RoomToolExecutionJournal): ToolExecutionJournal

    @Binds
    @Singleton
    abstract fun bindDiagnosticsRecorder(impl: RoomDiagnosticsRecorder): DiagnosticsRecorder

    @Binds
    @Singleton
    abstract fun bindDiagnosticsRepository(impl: RoomDiagnosticsRepository): DiagnosticsRepository

    @Binds
    @Singleton
    abstract fun bindProviderResolver(impl: DefaultProviderResolver): ProviderResolver

    @Binds
    @Singleton
    abstract fun bindProviderProfileRepository(impl: DataStoreProviderProfileRepository): ProviderProfileRepository

    @Binds
    @Singleton
    abstract fun bindCredentialRepository(impl: KeystoreCredentialRepository): CredentialRepository

    @Binds
    @Singleton
    abstract fun bindSecretCipher(impl: KeystoreSecretCipher): SecretCipher

    @Binds
    @Singleton
    abstract fun bindPendingIntentRepository(impl: InMemoryPendingIntentRepository): PendingIntentRepository

    @Binds
    @Singleton
    abstract fun bindAppInteractionSessionRepository(impl: InMemoryAppInteractionSessionRepository): AppInteractionSessionRepository

    @Binds
    @Singleton
    abstract fun bindLlmProviderFactory(impl: LlmProviderFactoryImpl): LlmProviderFactory

    @Binds
    @Singleton
    abstract fun bindFileDownloadHelper(impl: FileDownloadHelperImpl): FileDownloadHelper

    @Binds
    @Singleton
    abstract fun bindResultImageReader(impl: ResultImageReaderImpl): ResultImageReader

    companion object {
        @Provides
        @Singleton
        fun provideDataStore(
            @ApplicationContext context: Context,
        ): DataStore<Preferences> {
            return context.settingsDataStore
        }

        @Provides
        @Singleton
        fun provideBuiltInGeminiKey(): BuiltInGeminiKey = BuiltInGeminiKey.fromBuildConfig()

        @Provides
        @Singleton
        @CredentialsDataStore
        fun provideCredentialsDataStore(
            @ApplicationContext context: Context,
        ): DataStore<Preferences> {
            return context.credentialsDataStore
        }

        @Provides
        @Singleton
        fun provideAppDatabase(
            @ApplicationContext context: Context,
        ): AppDatabase {
            return Room.databaseBuilder(
                context,
                AppDatabase::class.java,
                "app_database",
            )
                .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                .fallbackToDestructiveMigration()
                .build()
        }

        @Provides
        @Singleton
        fun provideChatDao(db: AppDatabase): ChatDao {
            return db.chatDao()
        }

        @Provides
        @Singleton
        fun provideConversationDao(db: AppDatabase): ConversationDao {
            return db.conversationDao()
        }

        @Provides
        @Singleton
        fun provideToolExecutionDao(db: AppDatabase): ToolExecutionDao {
            return db.toolExecutionDao()
        }

        @Provides
        @Singleton
        fun provideDiagnosticsDao(db: AppDatabase): DiagnosticsDao {
            return db.diagnosticsDao()
        }

        @Provides
        @Singleton
        fun provideDiagnosticsEnvironment(): DiagnosticsEnvironment =
            DiagnosticsEnvironment(BuildConfig.VERSION_NAME, BuildConfig.BUILD_TYPE, BuildConfig.DEBUG, Build.VERSION.SDK_INT)

        /**
         * The client for Gemini, REST and Live. Redirects are never followed: Gemini's key travels in a
         * header that OkHttp would not strip when a redirect leaves the host.
         */
        @Provides
        @Singleton
        fun provideHttpClient(): HttpClient {
            return HttpClient(OkHttp) {
                followRedirects = false
                engine {
                    config {
                        followRedirects(false)
                        followSslRedirects(false)
                    }
                }
                install(ContentNegotiation) {
                    json(
                        Json {
                            ignoreUnknownKeys = true
                            prettyPrint = true
                            isLenient = true
                        },
                    )
                }
                install(HttpTimeout) { socketTimeoutMillis = SOCKET_TIMEOUT_MS }
                install(WebSockets) { pingIntervalMillis = WEBSOCKET_PING_INTERVAL_MS }
            }
        }

        /**
         * The client for OpenAI-compatible servers. Redirects are never followed (a server could send
         * the request, and its credential, somewhere else) and OkHttp's own connection retry is off, so
         * the provider's bounded retry is the only one.
         */
        @Provides
        @Singleton
        @OpenAiHttpClient
        fun provideOpenAiHttpClient(): HttpClient {
            return HttpClient(OkHttp) {
                followRedirects = false
                expectSuccess = false
                install(HttpTimeout)
                engine {
                    config {
                        followRedirects(false)
                        followSslRedirects(false)
                        retryOnConnectionFailure(false)
                    }
                }
            }
        }

        @Provides
        @Singleton
        fun provideTransportPolicy(): TransportPolicy = TransportPolicy(cleartextAvailable = BuildConfig.DEBUG)

        @Provides
        @Singleton
        fun provideLiveAudioSessionFactory(
            @ApplicationContext context: Context,
        ): LiveAudioSessionFactory {
            return LiveAudioSessionFactory { config ->
                AndroidLiveAudioSession(
                    config = config,
                    audioManager = context.getSystemService(AudioManager::class.java),
                )
            }
        }

        private const val SOCKET_TIMEOUT_MS = 30_000L
        private const val WEBSOCKET_PING_INTERVAL_MS = 20_000L
    }
}
