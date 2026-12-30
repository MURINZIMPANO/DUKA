package com.duka.app.data.repository

import com.duka.app.data.local.dao.EmployeeDao
import com.duka.app.data.local.entity.Employee
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EmployeeRepository @Inject constructor(
    private val employeeDao: EmployeeDao
) {
    suspend fun addEmployee(employee: Employee): Long = employeeDao.insert(employee)
    fun getEmployeesByBusiness(businessId: Long): Flow<List<Employee>> =
        employeeDao.getEmployeesByBusiness(businessId)
    suspend fun getEmployeesByBusinessOnce(businessId: Long): List<Employee> =
        employeeDao.getEmployeesByBusinessOnce(businessId)
    suspend fun getByCode(businessId: Long, code: String): Employee? =
        employeeDao.getByCode(businessId, code)
    suspend fun getActiveByCode(code: String): Employee? =
        employeeDao.getActiveByCode(code)
    suspend fun getByCodeAny(code: String): Employee? =
        employeeDao.getByCodeAny(code)
    suspend fun getById(id: Long): Employee? =
        employeeDao.getById(id)
    suspend fun updateRole(employeeId: Long, role: String) =
        employeeDao.updateRole(employeeId, role)
    suspend fun updateActive(employeeId: Long, isActive: Boolean) =
        employeeDao.updateActive(employeeId, isActive)
    suspend fun updateLastSeenAt(employeeId: Long, timestamp: Long) =
        employeeDao.updateLastSeenAt(employeeId, timestamp)
    fun getActiveEmployeeCount(businessId: Long): Flow<Int> =
        employeeDao.getActiveEmployeeCount(businessId)
    suspend fun deleteById(employeeId: Long) =
        employeeDao.deleteById(employeeId)

    suspend fun getByUserId(userId: Long): Employee? = employeeDao.getByUserId(userId)

    suspend fun getByUserAndBusiness(userId: Long, businessId: Long): Employee? =
        employeeDao.getByUserAndBusiness(userId, businessId)

    suspend fun linkUser(employeeId: Long, businessId: Long, userId: Long): Boolean =
        employeeDao.linkUserScoped(employeeId, businessId, userId) > 0

    suspend fun updateContact(employeeId: Long, businessId: Long, phone: String, email: String): Boolean =
        employeeDao.updateContactScoped(employeeId, businessId, phone, email) > 0

    suspend fun updateRole(employeeId: Long, businessId: Long, role: String): Boolean =
        employeeDao.updateRoleScoped(employeeId, businessId, role) > 0

    suspend fun updateActive(employeeId: Long, businessId: Long, isActive: Boolean): Boolean =
        employeeDao.updateActiveScoped(employeeId, businessId, isActive) > 0

    suspend fun deleteById(employeeId: Long, businessId: Long): Boolean =
        employeeDao.deleteByIdScoped(employeeId, businessId) > 0

    suspend fun updateRoleAndContact(
        employeeId: Long,
        businessId: Long,
        role: String,
        phone: String,
        email: String
    ): Boolean = employeeDao.updateRoleAndContactScoped(employeeId, businessId, role, phone, email) > 0
}
