package com.duka.app.data.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.duka.app.data.local.dao.BusinessDao
import com.duka.app.data.local.dao.EmployeeDao
import com.duka.app.data.local.dao.UserDao
import com.duka.app.data.local.entity.User
import com.duka.phase3.sync.SupabaseRequestContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

data class SavedAccount(
    val userId: Long,
    val businessId: Long,
    val role: String,
    val userName: String,
    val phoneOrEmail: String = "",
    val employeeId: Long = 0L
)

/**
 * SessionManager — DataStore-backed session persistence.
 *
 * Single source of truth for which user is logged in, their role, and their business.
 * Read at app launch to decide the start destination.
 *
 * Pattern: optimistic UI updates + background persistence.
 * Navigation state is always derived from this session, never from transient local state.
 */
@Singleton
class SessionManager @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val userDao: UserDao,
    private val employeeDao: EmployeeDao,
    private val businessDao: BusinessDao
) {
    companion object {
        private val KEY_USER_ID = longPreferencesKey("user_id")
        private val KEY_BUSINESS_ID = longPreferencesKey("business_id")
        private val KEY_ROLE = stringPreferencesKey("role")
        private val KEY_USER_NAME = stringPreferencesKey("user_name")
        private val KEY_LANGUAGE = stringPreferencesKey("language")
        private val KEY_SAVED_ACCOUNTS = stringPreferencesKey("saved_accounts_json")
        private val accountJson = Json { ignoreUnknownKeys = true }

        // Settings keys — Client & Employee
        private val KEY_THEME = stringPreferencesKey("theme_mode")       // "system" | "light" | "dark"
        private val KEY_PUSH_NOTIFICATIONS = booleanPreferencesKey("push_notifications")
        private val KEY_SOUND = booleanPreferencesKey("sound_enabled")
        private val KEY_PROMOTIONS = booleanPreferencesKey("promotions_enabled")
        private val KEY_CHAT_NOTIFICATIONS = booleanPreferencesKey("chat_notifications")
        private val KEY_SMART_SUGGESTIONS = booleanPreferencesKey("smart_suggestions")
        private val KEY_ANONYMOUS_FEEDBACK = booleanPreferencesKey("anonymous_feedback_default")
        private val KEY_SALE_CONFIRMATION_SOUND = booleanPreferencesKey("sale_confirmation_sound")
        private val KEY_STOCK_ALERTS = booleanPreferencesKey("stock_alerts")
        private val KEY_SLOW_MOVER_ALERTS = booleanPreferencesKey("slow_mover_alerts")
        private val KEY_QUICK_START_HANDLED = booleanPreferencesKey("quick_start_handled")
    }

    // ── Session flows ────────────────────────────────────────────────

    /** Flow of the currently logged-in user ID (0 = no session). */
    val currentUserId: Flow<Long> = dataStore.data.map { prefs ->
        prefs[KEY_USER_ID] ?: 0L
    }

    /** Flow of the current business ID. */
    val currentBusinessId: Flow<Long> = dataStore.data.map { prefs ->
        prefs[KEY_BUSINESS_ID] ?: 0L
    }

    /** Flow of the current role ("owner" or "employee"). */
    val currentRole: Flow<String?> = dataStore.data.map { prefs ->
        prefs[KEY_ROLE]
    }

    /** Flow of the current user's display name. */
    val currentUserName: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_USER_NAME] ?: ""
    }

    /** Flow indicating whether a session exists. */
    val hasSession: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_USER_ID] != null && (prefs[KEY_ROLE] != null)
    }

    // ── Settings flows ───────────────────────────────────────────────

    /** Theme preference: "system" | "light" | "dark" */
    val themeMode: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_THEME] ?: "system"
    }

    /** Push notifications toggle (persisted, no real FCM in this phase). */
    val pushNotifications: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_PUSH_NOTIFICATIONS] ?: true
    }

    /** Sound toggle. */
    val soundEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SOUND] ?: true
    }

    /** Promotions & offers toggle. */
    val promotionsEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_PROMOTIONS] ?: true
    }

    /** Chat notifications toggle. */
    val chatNotifications: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_CHAT_NOTIFICATIONS] ?: true
    }

    /** Smart suggestions toggle (rule-based tips on Budget screen). */
    val smartSuggestions: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SMART_SUGGESTIONS] ?: true
    }

    /** Anonymous feedback default toggle. */
    val anonymousFeedbackDefault: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_ANONYMOUS_FEEDBACK] ?: false
    }

    /** Sale confirmation sound toggle (Employee side). */
    val saleConfirmationSound: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SALE_CONFIRMATION_SOUND] ?: true
    }

    /** Stock alerts toggle (Owner side). */
    val stockAlerts: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_STOCK_ALERTS] ?: true
    }

    /** Slow mover alerts toggle (Owner side). */
    val slowMoverAlerts: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_SLOW_MOVER_ALERTS] ?: true
    }

    // ── Session mutators ─────────────────────────────────────────────

    val savedAccounts: Flow<List<SavedAccount>> = dataStore.data.map { prefs ->
        parseSavedAccounts(prefs[KEY_SAVED_ACCOUNTS])
    }

    /** Save a session after login/signup and register it in the multi-account switcher. */
    suspend fun saveSession(
        userId: Long,
        businessId: Long,
        role: String,
        userName: String,
        phoneOrEmail: String = ""
    ) {
        val resolvedPhone = phoneOrEmail.ifBlank {
            runCatching { userDao.getById(userId)?.phoneOrEmail }.getOrNull() ?: ""
        }
        val employee = if (role == "employee" && businessId > 0) {
            runCatching { employeeDao.getByUserAndBusiness(userId, businessId) }.getOrNull()
        } else null
        val entry = SavedAccount(
            userId = userId,
            businessId = businessId,
            role = role,
            userName = userName,
            phoneOrEmail = resolvedPhone,
            employeeId = employee?.id ?: 0L
        )
        dataStore.edit { prefs ->
            prefs[KEY_USER_ID] = userId
            prefs[KEY_BUSINESS_ID] = businessId
            prefs[KEY_ROLE] = role
            prefs[KEY_USER_NAME] = userName
            val updated = upsertAccount(parseSavedAccounts(prefs[KEY_SAVED_ACCOUNTS]), entry)
            prefs[KEY_SAVED_ACCOUNTS] = serializeAccounts(updated)
        }
        refreshRequestContext()
    }

    /** Switch active session to a previously used account after validating it still exists and is active. */
    suspend fun switchToAccount(target: SavedAccount): String? {
        return try {
            val user = userDao.getById(target.userId)
            if (user == null || user.role != target.role) {
                return "This account no longer exists on this device. Please sign in again."
            }
            val employee = if (target.role == "employee") {
                employeeDao.getByUserAndBusiness(target.userId, target.businessId)
            } else null
            if (target.role == "employee" && (employee == null || !employee.isActive)) {
                return "This employee account is no longer active — contact your shop owner."
            }
            if (target.businessId > 0 && businessDao.getById(target.businessId) == null) {
                return "That shop could not be found on this device."
            }
            val entry = target.copy(
                userName = user.fullName,
                phoneOrEmail = target.phoneOrEmail.ifBlank { user.phoneOrEmail },
                employeeId = employee?.id ?: 0L
            )
            // Clear the old request/store context before writing the new identity
            // so no store_id or role header leaks across a switch.
            SupabaseRequestContext.clear()
            dataStore.edit { prefs ->
                prefs[KEY_USER_ID] = entry.userId
                prefs[KEY_BUSINESS_ID] = entry.businessId
                prefs[KEY_ROLE] = entry.role
                prefs[KEY_USER_NAME] = entry.userName
                prefs[KEY_SAVED_ACCOUNTS] = serializeAccounts(
                    upsertAccount(parseSavedAccounts(prefs[KEY_SAVED_ACCOUNTS]), entry)
                )
            }
            refreshRequestContext()
            null
        } catch (e: Exception) {
            "Could not switch account: ${e.message}"
        }
    }

    suspend fun removeSavedAccount(userId: Long, businessId: Long, role: String) {
        dataStore.edit { prefs ->
            val remaining = parseSavedAccounts(prefs[KEY_SAVED_ACCOUNTS])
                .filterNot { it.userId == userId && it.businessId == businessId && it.role == role }
            prefs[KEY_SAVED_ACCOUNTS] = serializeAccounts(remaining)
        }
    }

    /** Update just the business ID (e.g., after creating/joining a business). */
    suspend fun updateBusinessId(businessId: Long) {
        dataStore.edit { prefs ->
            prefs[KEY_BUSINESS_ID] = businessId
        }
        refreshRequestContext()
    }

    /**
     * Clear the active session (logout). Saved accounts remain in the switcher
     * so the user can switch back to another account or re-login to this one.
     */
    suspend fun clearSession() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_USER_ID)
            prefs.remove(KEY_BUSINESS_ID)
            prefs.remove(KEY_ROLE)
            prefs.remove(KEY_USER_NAME)
            // NOTE: Language preference is NOT cleared on logout.
        }
        SupabaseRequestContext.clear()
    }

    /** Clear all remembered accounts from DataStore (called on logout so the next launch starts clean). */
    suspend fun clearSavedAccounts() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_SAVED_ACCOUNTS)
        }
    }

    /** Recompute RLS context headers from the persisted session (also called at app start). */
    suspend fun refreshRequestContext() {
        try {
            val prefs = dataStore.data.first()
            val uid = prefs[KEY_USER_ID] ?: 0L
            val bid = prefs[KEY_BUSINESS_ID] ?: 0L
            val role = prefs[KEY_ROLE] ?: ""
            if (uid <= 0L || role.isBlank()) {
                SupabaseRequestContext.clear()
                return
            }
            val business = if (bid > 0L) businessDao.getById(bid) else null
            val shopUuid = business?.let { SupabaseRequestContext.shopUuidFor(it.id, it.createdAt) } ?: ""
            val employeeId = if (role == "employee" && bid > 0L) {
                employeeDao.getByUserAndBusiness(uid, bid)?.id ?: 0L
            } else 0L
            SupabaseRequestContext.update(
                shopUuid = shopUuid,
                storeLocalId = bid,
                userId = uid,
                role = role,
                employeeId = employeeId
            )
        } catch (_: Exception) {
        }
    }

    private fun upsertAccount(list: List<SavedAccount>, entry: SavedAccount): List<SavedAccount> {
        val filtered = list.filterNot {
            it.userId == entry.userId && it.businessId == entry.businessId && it.role == entry.role
        }
        return filtered + entry
    }

    private fun parseSavedAccounts(raw: String?): List<SavedAccount> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = accountJson.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
            arr.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val uid = (o["userId"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@mapNotNull null
                SavedAccount(
                    userId = uid,
                    businessId = (o["businessId"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
                    role = (o["role"] as? JsonPrimitive)?.content ?: "",
                    userName = (o["userName"] as? JsonPrimitive)?.content ?: "",
                    phoneOrEmail = (o["phoneOrEmail"] as? JsonPrimitive)?.content ?: "",
                    employeeId = (o["employeeId"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeAccounts(list: List<SavedAccount>): String {
        val arr = buildJsonArray {
            list.forEach { a ->
                add(
                    buildJsonObject {
                        put("userId", a.userId)
                        put("businessId", a.businessId)
                        put("role", a.role)
                        put("userName", a.userName)
                        put("phoneOrEmail", a.phoneOrEmail)
                        put("employeeId", a.employeeId)
                    }
                )
            }
        }
        return arr.toString()
    }

    // ── Language ─────────────────────────────────────────────────────

    /** Flow of the selected language code. */
    val languageCode: Flow<String> = dataStore.data.map { prefs ->
        prefs[KEY_LANGUAGE] ?: "en"
    }

    /** Save the user's language preference. */
    suspend fun saveLanguage(code: String) {
        dataStore.edit { prefs ->
            prefs[KEY_LANGUAGE] = code
        }
    }

    /** Get the current language code as a one-shot value. */
    suspend fun getLanguageCode(): String {
        return dataStore.data.first()[KEY_LANGUAGE] ?: "en"
    }

    // ── Settings mutators ────────────────────────────────────────────

    suspend fun saveThemeMode(mode: String) {
        dataStore.edit { prefs -> prefs[KEY_THEME] = mode }
    }

    suspend fun savePushNotifications(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_PUSH_NOTIFICATIONS] = enabled }
    }

    suspend fun saveSoundEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_SOUND] = enabled }
    }

    suspend fun savePromotionsEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_PROMOTIONS] = enabled }
    }

    suspend fun saveChatNotifications(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_CHAT_NOTIFICATIONS] = enabled }
    }

    suspend fun saveSmartSuggestions(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_SMART_SUGGESTIONS] = enabled }
    }

    suspend fun saveAnonymousFeedbackDefault(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_ANONYMOUS_FEEDBACK] = enabled }
    }

    suspend fun saveSaleConfirmationSound(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_SALE_CONFIRMATION_SOUND] = enabled }
    }

    suspend fun saveStockAlerts(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_STOCK_ALERTS] = enabled }
    }

    suspend fun saveSlowMoverAlerts(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_SLOW_MOVER_ALERTS] = enabled }
    }

    // ── One-shot getters ─────────────────────────────────────────────

    /** Get the full User object for the current session. */
    suspend fun getCurrentUser(): User? {
        val uid = dataStore.data.first()[KEY_USER_ID] ?: 0L
        return if (uid > 0) userDao.getById(uid) else null
    }

    /** Get the current business ID as a one-shot value. */
    suspend fun getBusinessId(): Long {
        return dataStore.data.first()[KEY_BUSINESS_ID] ?: 0L
    }

    /** Get the current role as a one-shot value. */
    suspend fun getRole(): String? {
        return dataStore.data.first()[KEY_ROLE]
    }

    suspend fun getThemeMode(): String {
        return dataStore.data.first()[KEY_THEME] ?: "system"
    }

    suspend fun getSmartSuggestions(): Boolean {
        return dataStore.data.first()[KEY_SMART_SUGGESTIONS] ?: true
    }

    suspend fun getAnonymousFeedbackDefault(): Boolean {
        return dataStore.data.first()[KEY_ANONYMOUS_FEEDBACK] ?: false
    }

    suspend fun getPromotionsEnabled(): Boolean {
        return dataStore.data.first()[KEY_PROMOTIONS] ?: true
    }

    suspend fun getChatNotifications(): Boolean {
        return dataStore.data.first()[KEY_CHAT_NOTIFICATIONS] ?: true
    }

    suspend fun getStockAlerts(): Boolean {
        return dataStore.data.first()[KEY_STOCK_ALERTS] ?: true
    }

    suspend fun getSlowMoverAlerts(): Boolean {
        return dataStore.data.first()[KEY_SLOW_MOVER_ALERTS] ?: true
    }

    suspend fun getSaleConfirmationSound(): Boolean {
        return dataStore.data.first()[KEY_SALE_CONFIRMATION_SOUND] ?: true
    }

    /** Mark that the quick-start default products decision has been made. */
    suspend fun markQuickStartHandled() {
        dataStore.edit { prefs ->
            prefs[KEY_QUICK_START_HANDLED] = true
        }
    }

    /** Flow indicating whether the quick-start default products decision was already made. */
    val hasHandledQuickStart: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_QUICK_START_HANDLED] ?: false
    }
}
