package dev.pclink.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.pclink.core.data.db.PcLinkDatabase
import dev.pclink.core.data.repo.AuthRepository
import dev.pclink.core.data.repo.CommandsRepository
import dev.pclink.core.data.repo.DataStoreSettingsRepository
import dev.pclink.core.data.repo.DefaultAuthRepository
import dev.pclink.core.data.repo.DefaultCommandsRepository
import dev.pclink.core.data.repo.DefaultDevicesRepository
import dev.pclink.core.data.repo.DefaultNotificationsRepository
import dev.pclink.core.data.repo.DefaultProfileRepository
import dev.pclink.core.data.repo.DefaultRemoteSessionsRepository
import dev.pclink.core.data.repo.DefaultTelemetryRepository
import dev.pclink.core.data.repo.DefaultTransfersRepository
import dev.pclink.core.data.repo.DefaultUpdatesRepository
import dev.pclink.core.data.repo.DevicesRepository
import dev.pclink.core.data.repo.NotificationsRepository
import dev.pclink.core.data.repo.PairingRepository
import dev.pclink.core.data.repo.ProfileRepository
import dev.pclink.core.data.repo.RemoteSessionsRepository
import dev.pclink.core.data.repo.SettingsRepository
import dev.pclink.core.data.repo.TelemetryRepository
import dev.pclink.core.data.repo.TransfersRepository
import dev.pclink.core.data.repo.UpdatesRepository
import javax.inject.Singleton

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "pclink_settings")

@Module
@InstallIn(SingletonComponent::class)
object DataProvidersModule {
    @Provides @Singleton
    fun provideDatabase(@ApplicationContext context: Context): PcLinkDatabase =
        Room.databaseBuilder(context, PcLinkDatabase::class.java, "pclink.db")
            .fallbackToDestructiveMigration(dropAllTables = true) // cache only; nothing irreplaceable is stored
            .build()

    @Provides @Singleton
    fun provideSettings(@ApplicationContext context: Context): SettingsRepository =
        DataStoreSettingsRepository(context.settingsStore)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DataBindingsModule {
    @Binds abstract fun auth(impl: DefaultAuthRepository): AuthRepository
    @Binds abstract fun devices(impl: DefaultDevicesRepository): DevicesRepository
    @Binds abstract fun pairing(impl: DefaultDevicesRepository): PairingRepository
    @Binds abstract fun telemetry(impl: DefaultTelemetryRepository): TelemetryRepository
    @Binds abstract fun commands(impl: DefaultCommandsRepository): CommandsRepository
    @Binds abstract fun profile(impl: DefaultProfileRepository): ProfileRepository
    @Binds abstract fun notifications(impl: DefaultNotificationsRepository): NotificationsRepository
    @Binds abstract fun sessions(impl: DefaultRemoteSessionsRepository): RemoteSessionsRepository
    @Binds abstract fun updates(impl: DefaultUpdatesRepository): UpdatesRepository
    @Binds abstract fun transfers(impl: DefaultTransfersRepository): TransfersRepository
}
