package dev.pclink.core.network

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.pclink.core.model.PcLinkJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier @Retention(AnnotationRetention.BINARY) annotation class ApplicationScope
@Qualifier @Retention(AnnotationRetention.BINARY) annotation class BaseClient
@Qualifier @Retention(AnnotationRetention.BINARY) annotation class AuthedClient

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    private val jsonMedia = "application/json".toMediaType()

    @Provides @Singleton @ApplicationScope
    fun provideAppScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @Singleton @BaseClient
    fun provideBaseClient(config: NetworkConfig): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(ServerUrlInterceptor())
        .addInterceptor(ClientHeaderInterceptor(config.clientVersion))
        .apply { if (config.debugLogging) addInterceptor(SafeLoggingInterceptor()) }
        .build()

    @Provides @Singleton
    fun provideRefreshApi(@BaseClient client: OkHttpClient, config: NetworkConfig): AuthRefreshApi =
        Retrofit.Builder().baseUrl(config.apiBaseUrl).client(client)
            .addConverterFactory(PcLinkJson.asConverterFactory(jsonMedia)).build()
            .create(AuthRefreshApi::class.java)

    @Provides @Singleton @AuthedClient
    fun provideAuthedClient(@BaseClient base: OkHttpClient, session: SessionManager): OkHttpClient =
        base.newBuilder()
            .addInterceptor(AuthInterceptor(session))
            .authenticator(TokenAuthenticator(session))
            .pingInterval(0, TimeUnit.SECONDS) // server pings every 25 s; OkHttp answers pongs automatically
            .build()

    @Provides @Singleton
    fun provideApi(@AuthedClient client: OkHttpClient, config: NetworkConfig): PcLinkApi =
        Retrofit.Builder().baseUrl(config.apiBaseUrl).client(client)
            .addConverterFactory(PcLinkJson.asConverterFactory(jsonMedia)).build()
            .create(PcLinkApi::class.java)

    @Provides @Singleton
    fun provideGitHubApi(@BaseClient base: OkHttpClient): GitHubApi =
        Retrofit.Builder().baseUrl("https://api.github.com/").client(base)
            .addConverterFactory(PcLinkJson.asConverterFactory(jsonMedia)).build()
            .create(GitHubApi::class.java)

    @Provides @Singleton
    fun provideConnectivity(@ApplicationContext context: Context): ConnectivityObserver =
        AndroidConnectivityObserver(context)

    @Provides @Singleton
    fun provideRealtime(
        @BaseClient client: OkHttpClient,
        api: PcLinkApi,
        config: NetworkConfig,
        session: SessionManager,
        connectivity: ConnectivityObserver,
        @ApplicationScope scope: CoroutineScope,
    ): RealtimeChannel = RealtimeClient(client, api, config, session, connectivity, scope)
}
