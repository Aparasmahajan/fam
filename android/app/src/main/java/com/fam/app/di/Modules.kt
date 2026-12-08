package com.fam.app.di

import android.content.Context
import androidx.room.Room
import com.fam.app.core.app.ApplicationScope
import com.fam.app.core.db.AvatarDao
import com.fam.app.core.db.EndpointDao
import com.fam.app.core.db.FamDatabase
import com.fam.app.core.db.GroupDao
import com.fam.app.core.db.PendingPointDao
import com.fam.app.core.db.StateDao
import com.fam.app.core.network.FamApi
import com.fam.app.core.util.Clock
import com.fam.app.core.util.Ids
import com.fam.app.core.util.RandomIds
import com.fam.app.core.util.SystemClock
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun json(): Json = Json {
        ignoreUnknownKeys = true // the server may add fields
        explicitNulls = false    // omit null `auth` instead of sending "auth": null
        encodeDefaults = true    // always send `data: {}`
    }

    @Provides
    @Singleton
    fun okHttp(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)    // required: Apps Script answers 302
        .followSslRedirects(true)
        // No body-logging interceptor: bodies will carry tokens and coordinates.
        .build()

    @Provides
    @Singleton
    fun retrofit(client: OkHttpClient, json: Json): Retrofit = Retrofit.Builder()
        .baseUrl("https://script.google.com/") // placeholder; every call passes its full endpoint via @Url
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

    @Provides
    @Singleton
    fun famApi(retrofit: Retrofit): FamApi = retrofit.create(FamApi::class.java)
}

@Module
@InstallIn(SingletonComponent::class)
object DbModule {

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): FamDatabase =
        Room.databaseBuilder(context, FamDatabase::class.java, "fam.db")
            .fallbackToDestructiveMigrationFrom(1) // v1 (Phase 0) never held data
            .build()

    @Provides
    fun endpointDao(db: FamDatabase): EndpointDao = db.endpointDao()

    @Provides
    fun groupDao(db: FamDatabase): GroupDao = db.groupDao()

    @Provides
    fun stateDao(db: FamDatabase): StateDao = db.stateDao()

    @Provides
    fun avatarDao(db: FamDatabase): AvatarDao = db.avatarDao()

    @Provides
    fun pendingPointDao(db: FamDatabase): PendingPointDao = db.pendingPointDao()
}

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun fusedLocation(@ApplicationContext context: Context): FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class UtilModule {

    @Binds
    abstract fun clock(impl: SystemClock): Clock

    @Binds
    abstract fun ids(impl: RandomIds): Ids
}
