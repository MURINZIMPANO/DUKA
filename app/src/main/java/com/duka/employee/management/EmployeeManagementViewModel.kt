package com.duka.employee.management

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.duka.app.data.local.dao.ClientChatMessageDao
import com.duka.app.data.local.entity.Employee
import com.duka.app.data.local.entity.User
import com.duka.app.data.repository.BusinessRepository
import com.duka.app.data.repository.EmployeeRepository
import com.duka.app.data.repository.SaleRepository
import com.duka.app.data.repository.UserRepository
import com.duka.app.data.session.SessionManager
import com.duka.phase3.chat.TeamChatService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject


@HiltViewModel
class EmployeeManagementViewModel @Inject constructor(
    private val employeeRepository: EmployeeRepository,
    private val userRepository: UserRepository,
    private val businessRepository: BusinessRepository,
    private val sessionManager: SessionManager,
    private val saleRepository: SaleRepository,
    private val clientChatMessageDao: ClientChatMessageDao,
    private val teamChatService: TeamChatService
) : ViewModel() {

    data class EmployeeListState(
        val employees: List<Employee> = emptyList(),
        val activeCount: Int = 0,
        val businessId: Long = 0L,
        val isLoading: Boolean = true
    )

    data class AddEmployeeState(
        val name: String = "",
        val role: String = "cashier",
        val customRole: String = "",
        val phone: String = "",
        val email: String = "",
        val generatedCode: String = "",
        val isSubmitting: Boolean = false,
        val showSuccess: Boolean = false,
        val successCode: String = "",
        val error: String? = null
    )

    data class EmployeePerformance(
        val salesTodayCount: Int = 0,
        val revenueToday: Double = 0.0,
        val salesWeekCount: Int = 0,
        val revenueWeek: Double = 0.0,
        val chatsAssigned: Int = 0,
        val chatsResolved: Int = 0,
        val lastSeenText: String = "Never logged in",
        val memberSinceText: String = ""
    )

    private val _listState = MutableStateFlow(EmployeeListState())
    val listState: StateFlow<EmployeeListState> = _listState.asStateFlow()

    private val _addState = MutableStateFlow(AddEmployeeState())
    val addState: StateFlow<AddEmployeeState> = _addState.asStateFlow()

    init {
        observeSessionBusinessEmployees()
        viewModelScope.launch {
            _addState.update { it.copy(generatedCode = generateUniqueCode()) }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeSessionBusinessEmployees() {
        viewModelScope.launch {
            sessionManager.currentBusinessId
                .flatMapLatest { bid ->
                    _listState.update { it.copy(businessId = bid, isLoading = bid > 0L) }
                    if (bid > 0L) {
                        employeeRepository.getEmployeesByBusiness(bid)
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collect { employees ->
                    val bid = sessionManager.getBusinessId()
                    _listState.update {
                        it.copy(
                            employees = if (bid > 0L) employees else emptyList(),
                            activeCount = employees.count { e -> e.isActive },
                            businessId = bid,
                            isLoading = false
                        )
                    }
                }
        }
    }

    private fun generateCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..6).map { chars.random() }.joinToString("")
    }

    private suspend fun generateUniqueCode(): String {
        repeat(40) {
            val candidate = generateCode()
            if (employeeRepository.getByCodeAny(candidate) == null) return candidate
        }
        return generateCode()
    }

    fun regenerateCode() {
        viewModelScope.launch {
            _addState.update { it.copy(generatedCode = generateUniqueCode(), error = null) }
        }
    }

    fun updateName(name: String) {
        _addState.update { it.copy(name = name) }
    }

    fun updateRole(role: String) {
        _addState.update { it.copy(role = role, customRole = if (role in listOf("cashier", "stockist", "manager")) "" else it.customRole) }
    }

    fun updateCustomRole(customRole: String) {
        _addState.update {
            it.copy(
                customRole = customRole,
                role = if (customRole.isNotBlank()) customRole.trim().lowercase() else "cashier"
            )
        }
    }

    fun updatePhone(phone: String) {
        _addState.update { it.copy(phone = phone) }
    }

    fun updateEmail(email: String) {
        _addState.update { it.copy(email = email) }
    }

    fun addEmployee() {
        viewModelScope.launch {
            val state = _addState.value
            if (state.name.isBlank()) {
                _addState.update { it.copy(error = "Please enter a name", isSubmitting = false) }
                return@launch
            }
            if (_addState.value.isSubmitting) return@launch

            val businessId = sessionManager.getBusinessId()
            val sessionRole = sessionManager.getRole()
            if (businessId <= 0L || sessionRole != "owner") {
                _addState.update { it.copy(error = "Only a shop owner can add team members", isSubmitting = false) }
                return@launch
            }

            val effectiveRole = (state.customRole.trim().ifBlank { state.role }).lowercase()
            _addState.update { it.copy(isSubmitting = true, error = null) }

            try {
                var code = state.generatedCode.trim().uppercase()
                if (code.length != 6 || employeeRepository.getByCodeAny(code) != null) {
                    code = generateUniqueCode()
                }
                if (code.isBlank() || employeeRepository.getByCodeAny(code) != null) {
                    _addState.update {
                        it.copy(
                            isSubmitting = false,
                            generatedCode = generateUniqueCode(),
                            error = "Could not reserve a unique code — tap refresh and try again"
                        )
                    }
                    return@launch
                }

                val email = state.email.trim().lowercase()
                val phone = state.phone.trim()
                val loginKey = email.ifBlank { phone }.ifBlank { "${code.lowercase()}@staff.duka.local" }
                val existingUser = userRepository.getByPhoneOrEmail(loginKey)
                val userId = if (existingUser != null && existingUser.role == "employee" && !existingUser.isDeleted) {
                    existingUser.id
                } else {
                    userRepository.createUser(
                        User(
                            businessId = businessId,
                            fullName = state.name.trim(),
                            phoneOrEmail = if (existingUser != null) "$loginKey+$code" else loginKey,
                            passwordHash = "",
                            role = "employee"
                        )
                    )
                }

                employeeRepository.addEmployee(
                    Employee(
                        businessId = businessId,
                        userId = userId,
                        code = code,
                        name = state.name.trim(),
                        role = effectiveRole,
                        isActive = true,
                        joinedAt = System.currentTimeMillis(),
                        lastSeenAt = null,
                        phone = phone,
                        email = email
                    )
                )

                // IMMEDIATE sync: push membership to Supabase right away so employee can login from any device
                teamChatService.syncStoreMembers(businessId)

                _addState.update {
                    it.copy(
                        isSubmitting = false,
                        showSuccess = true,
                        successCode = code,
                        generatedCode = code
                    )
                }
                syncMembershipBestEffort(businessId)
            } catch (e: Exception) {
                _addState.update {
                    it.copy(isSubmitting = false, error = "Failed to add employee: ${e.message}")
                }
            }
        }
    }

    fun dismissAddSuccess() {
        _addState.update { AddEmployeeState() }
        viewModelScope.launch {
            _addState.update { it.copy(generatedCode = generateUniqueCode()) }
        }
    }

    fun editEmployeeRole(employeeId: Long, newRole: String) {
        viewModelScope.launch {
            val bid = sessionManager.getBusinessId()
            if (bid <= 0L) return@launch
            employeeRepository.updateRole(employeeId, bid, newRole.trim().lowercase())
            syncMembershipBestEffort(bid)
        }
    }

    fun updateRoleAndContact(employeeId: Long, role: String, phone: String, email: String) {
        viewModelScope.launch {
            val bid = sessionManager.getBusinessId()
            if (bid <= 0L) return@launch
            employeeRepository.updateRoleAndContact(
                employeeId = employeeId,
                businessId = bid,
                role = role.trim().lowercase(),
                phone = phone.trim(),
                email = email.trim().lowercase()
            )
            syncMembershipBestEffort(bid)
        }
    }

    fun toggleActive(employeeId: Long, isActive: Boolean) {
        viewModelScope.launch {
            val bid = sessionManager.getBusinessId()
            if (bid <= 0L) return@launch
            employeeRepository.updateActive(employeeId, bid, isActive)
            syncMembershipBestEffort(bid)
        }
    }

    fun removeEmployee(employeeId: Long) {
        viewModelScope.launch {
            val bid = sessionManager.getBusinessId()
            if (bid <= 0L) return@launch
            employeeRepository.deleteById(employeeId, bid)
            syncMembershipBestEffort(bid)
        }
    }

    suspend fun loadPerformance(employee: Employee): EmployeePerformance {
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfToday = cal.timeInMillis
        val weekAgo = now - 7L * 24 * 60 * 60 * 1000

        val salesToday = runCatching {
            saleRepository.getSalesInRangeOnce(employee.businessId, startOfToday, now).filter { it.employeeId == employee.id }
        }.getOrDefault(emptyList())
        val salesWeek = runCatching {
            saleRepository.getSalesInRangeOnce(employee.businessId, weekAgo, now).filter { it.employeeId == employee.id }
        }.getOrDefault(emptyList())

        val shopUuid = businessRepository.getBusinessById(employee.businessId)?.let {
            com.duka.phase3.sync.SupabaseRequestContext.shopUuidFor(it.id, it.createdAt)
        } ?: ""
        val shopMessages = if (shopUuid.isNotBlank()) {
            runCatching { clientChatMessageDao.observeByShop(shopUuid).first() }.getOrDefault(emptyList())
        } else emptyList()

        val assignedConversations = shopMessages
            .filter { it.assignedEmployeeId == employee.id }
            .groupBy { it.conversationId }
        val assignedCount = assignedConversations.size
        val resolvedCount = assignedConversations.values.count { msgs ->
            (msgs.maxOfOrNull { it.resolvedAt } ?: 0L) > 0L
        }

        val sdf = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
        val lastSeen = employee.lastSeenAt?.let {
            SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(it))
        } ?: "Never logged in"

        return EmployeePerformance(
            salesTodayCount = salesToday.size,
            revenueToday = salesToday.sumOf { it.amount },
            salesWeekCount = salesWeek.size,
            revenueWeek = salesWeek.sumOf { it.amount },
            chatsAssigned = assignedCount,
            chatsResolved = resolvedCount,
            lastSeenText = lastSeen,
            memberSinceText = "Joined ${sdf.format(Date(employee.joinedAt))}"
        )
    }

    private suspend fun syncMembershipBestEffort(businessId: Long) {
        runCatching {
            if (sessionManager.getBusinessId() == businessId) {
                teamChatService.syncStoreMembers(businessId)
            }
        }
    }
}