package com.duka.phase3.di

import com.duka.app.data.local.dao.ClientChatMessageDao
import com.duka.app.data.local.dao.ExploreShopDao
import com.duka.app.data.local.DukaDatabase
import com.duka.phase3.chat.ClientChatService
import com.duka.phase3.data.Phase3Repository
import com.duka.phase3.data.RemoteShopProductDao
import com.duka.phase3.sync.ExploreSyncService
import com.duka.phase3.sync.SupabaseRestClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Phase 3 — Hilt bindings.
 *
 * SCOPE-GUARD: adds new providers only. The existing DatabaseModule, SessionModule,
 * WorkManagerModule, and DomainModule in com.duka.app.di are untouched.
 */
@Module
@InstallIn(SingletonComponent::class)
object Phase3Module {

    @Provides
    @Singleton
    fun provideSupabaseRestClient(): SupabaseRestClient = SupabaseRestClient()

    @Provides
    @Singleton
    fun provideExploreShopDao(db: DukaDatabase): ExploreShopDao = db.exploreShopDao()

    @Provides
    @Singleton
    fun provideClientChatMessageDao(db: DukaDatabase): ClientChatMessageDao = db.clientChatMessageDao()

    @Provides
    @Singleton
    fun provideRemoteShopProductDao(db: DukaDatabase): RemoteShopProductDao = db.remoteShopProductDao()

    @Provides
    @Singleton
    fun provideExploreSyncService(
        businessRepository: com.duka.app.data.repository.BusinessRepository,
        productRepository: com.duka.app.data.repository.ProductRepository,
        saleRepository: com.duka.app.data.repository.SaleRepository,
        exploreShopDao: ExploreShopDao,
        client: SupabaseRestClient,
        productCatalogSync: com.duka.phase3.sync.ProductCatalogSync
    ): ExploreSyncService = ExploreSyncService(
        businessRepository = businessRepository,
        productRepository = productRepository,
        saleRepository = saleRepository,
        exploreShopDao = exploreShopDao,
        client = client,
        productCatalogSync = productCatalogSync
    )

    @Provides
    @Singleton
    fun provideClientChatService(
        dao: ClientChatMessageDao,
        client: SupabaseRestClient,
        sessionManager: com.duka.app.data.session.SessionManager,
        mediaStorage: com.duka.app.data.media.MediaStorage,
        notificationRepository: com.duka.app.data.repository.AppNotificationRepository,
        userDao: com.duka.app.data.local.dao.UserDao,
        employeeDao: com.duka.app.data.local.dao.EmployeeDao,
        businessDao: com.duka.app.data.local.dao.BusinessDao,
        realtime: com.duka.phase3.sync.SupabaseRealtimeClient
    ): ClientChatService = ClientChatService(
        dao = dao,
        client = client,
        sessionManager = sessionManager,
        mediaStorage = mediaStorage,
        notificationRepository = notificationRepository,
        userDao = userDao,
        employeeDao = employeeDao,
        businessDao = businessDao,
        realtime = realtime
    )

    @Provides
    @Singleton
    fun provideSupabaseRealtimeClient(): com.duka.phase3.sync.SupabaseRealtimeClient =
        com.duka.phase3.sync.SupabaseRealtimeClient()

    @Provides
    @Singleton
    fun providePhase3Repository(
        exploreShopDao: ExploreShopDao,
        remoteProductDao: RemoteShopProductDao,
        clientChatMessageDao: ClientChatMessageDao,
        syncService: ExploreSyncService,
        client: SupabaseRestClient
    ): Phase3Repository = Phase3Repository(
        exploreShopDao,
        remoteProductDao,
        clientChatMessageDao,
        syncService,
        client
    )
}
