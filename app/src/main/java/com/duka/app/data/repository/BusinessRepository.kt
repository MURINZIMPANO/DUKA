package com.duka.app.data.repository

import com.duka.app.data.local.dao.BusinessDao
import com.duka.app.data.local.entity.Business
import com.duka.app.data.session.SessionManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BusinessRepository @Inject constructor(
    private val businessDao: BusinessDao,
    private val sessionManager: SessionManager
) {
    suspend fun createBusiness(business: Business): Long = businessDao.insert(business)
    fun getActiveBusiness(): Flow<Business?> = businessDao.getActiveBusiness()
    suspend fun getActiveBusinessOnce(): Business? = businessDao.getActiveBusinessOnce()

    fun observeById(id: Long): Flow<Business?> = businessDao.observeById(id)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun getSessionBusiness(): Flow<Business?> = sessionManager.currentBusinessId.flatMapLatest { bid ->
        if (bid > 0) businessDao.observeById(bid) else flowOf(null)
    }

    suspend fun getSessionBusinessOnce(): Business? {
        val bid = sessionManager.getBusinessId()
        return if (bid > 0) businessDao.getById(bid) else null
    }

    suspend fun getAllOnce(): List<Business> = businessDao.getAllOnce()
    fun getAllBusinesses(): Flow<List<Business>> = businessDao.getAll()

    suspend fun updateMotto(businessId: Long, motto: String) =
        businessDao.updateMotto(businessId, motto.trim())

    /** Phase 4: one-shot lookup by id (owner-side client-purchase import). */
    suspend fun getBusinessById(id: Long): Business? = businessDao.getById(id)
    suspend fun getById(id: Long): Business? = businessDao.getById(id)
}
