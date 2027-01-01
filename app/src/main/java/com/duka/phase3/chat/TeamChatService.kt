package com.duka.phase3.chat

import com.duka.app.data.local.dao.BusinessDao
import com.duka.app.data.local.dao.ChatMessageDao
import com.duka.app.data.local.dao.EmployeeDao
import com.duka.app.data.local.dao.UserDao
import com.duka.app.data.local.entity.AppNotification
import com.duka.app.data.local.entity.ChatMessage
import com.duka.app.data.media.MediaStorage
import com.duka.app.data.repository.AppNotificationRepository
import com.duka.app.data.session.SessionManager
import com.duka.phase3.sync.SupabaseConfig
import com.duka.phase3.sync.SupabaseRequestContext
import com.duka.phase3.sync.SupabaseRealtimeClient
import com.duka.phase3.sync.SupabaseRestClient
import com.duka.phase3.sync.RealtimeChannels
import com.duka.phase3.sync.longOrNull
import com.duka.phase3.sync.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Internal shop team chat (owner + active employees of one shop).
 * Local-first in Room chat_messages; cross-device via Supabase team_messages.
 * Scoped by shop and by participant (team room, owner broadcast, or 1:1 DM thread).
 */
@Singleton
class TeamChatService @Inject constructor(
    private val chatMessageDao: ChatMessageDao,
    private val employeeDao: EmployeeDao,
    private val userDao: UserDao,
    private val businessDao: BusinessDao,
    private val sessionManager: SessionManager,
    private val client: SupabaseRestClient,
    private val mediaStorage: MediaStorage,
    private val notificationRepository: AppNotificationRepository,
    private val realtime: SupabaseRealtimeClient
) {
    data class TeamMember(
        val userId: Long,
        val employeeId: Long,
        val name: String,
        val role: String,
        val isOwner: Boolean
    ) {
        val memberKey: String get() = "u:$userId"
    }

    data class SyncState(
        val inProgress: Boolean = false,
        val lastError: String? = null,
        val lastSyncAt: Long = 0L
    )

    private val _syncState = MutableStateFlow(SyncState())
    val syncState: StateFlow<SyncState> = _syncState

    private val json = Json { ignoreUnknownKeys = true }
    private val uploadedUrls = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var lastMembershipSyncAt = 0L

    fun memberKey(userId: Long): String = "u:$userId"

    fun dmThreadKey(a: Long, b: Long): String = "dm:${minOf(a, b)}:${maxOf(a, b)}"

    fun shopUuidForLocal(businessId: Long, createdAt: Long): String =
        SupabaseRequestContext.shopUuidFor(businessId, createdAt)

    suspend fun sessionShopUuid(): String? {
        val bid = sessionManager.getBusinessId()
        if (bid <= 0L) return null
        val b = businessDao.getById(bid) ?: return null
        return shopUuidForLocal(b.id, b.createdAt)
    }

    fun observeThread(businessId: Long, threadKey: String, memberKey: String): Flow<List<ChatMessage>> =
        chatMessageDao.getMessagesForThread(businessId, threadKey, memberKey)

    suspend fun teamMembers(businessId: Long): List<TeamMember> {
        val result = mutableListOf<TeamMember>()
        val owner = userDao.getOwnerByBusiness(businessId)
        if (owner != null && !owner.isDeleted) {
            result.add(TeamMember(owner.id, 0L, owner.fullName, "owner", isOwner = true))
        }
        val employees = employeeDao.getEmployeesByBusinessOnce(businessId).filter { it.isActive }
        for (emp in employees) {
            val u = if (emp.userId > 0) userDao.getById(emp.userId) else null
            if (u != null && !u.isDeleted) {
                result.add(TeamMember(u.id, emp.id, u.fullName.ifBlank { emp.name }, emp.role, isOwner = false))
            } else if (emp.userId <= 0) {
                // Legacy employee row without User link: still list for reference, userId = 0 cannot DM
                result.add(TeamMember(0L, emp.id, emp.name, emp.role, isOwner = false))
            }
        }
        return result.distinctBy { if (it.userId > 0) "u${it.userId}" else "e${it.employeeId}" }
    }

    suspend fun currentMemberKey(): String? {
        val uid = sessionManager.getCurrentUser()?.id ?: 0L
        return if (uid > 0) memberKey(uid) else null
    }

    suspend fun sendMessage(
        businessId: Long,
        text: String,
        threadKey: String = "team",
        recipientUserId: Long = 0L,
        recipientKey: String = "",
        isBroadcast: Boolean = false,
        attachmentLocalPath: String = "",
        attachmentName: String = "",
        attachmentType: String = ""
    ): String? {
        val sessionBid = sessionManager.getBusinessId()
        val role = sessionManager.getRole().orEmpty()
        val user = sessionManager.getCurrentUser()
        if (user == null || businessId <= 0L || sessionBid != businessId || role !in setOf("owner", "employee")) {
            return "You can only post in your own shop's team chat."
        }
        if (isBroadcast && role != "owner") {
            return "Only the shop owner can send team announcements."
        }
        val cleanText = text.trim()
        if (cleanText.isBlank() && attachmentLocalPath.isBlank()) return null

        val myKey = memberKey(user.id)
        val resolvedThread = when {
            threadKey.isNotBlank() && threadKey.startsWith("dm:") && recipientUserId > 0 -> dmThreadKey(user.id, recipientUserId)
            isBroadcast -> "team"
            else -> "team"
        }
        val msg = ChatMessage(
            businessId = businessId,
            senderRole = role,
            senderLabel = user.fullName,
            text = cleanText,
            timestamp = System.currentTimeMillis(),
            threadKey = resolvedThread,
            senderUserId = user.id,
            recipientUserId = recipientUserId,
            senderKey = myKey,
            recipientKey = if (recipientUserId > 0) memberKey(recipientUserId) else recipientKey,
            isBroadcast = isBroadcast,
            attachmentUrl = attachmentLocalPath,
            attachmentName = attachmentName,
            attachmentType = attachmentType,
            remoteId = UUID.randomUUID().toString(),
            pendingPush = true,
            readAt = null
        )
        chatMessageDao.insert(msg)

        if (!SupabaseConfig.IS_CONFIGURED) {
            _syncState.value = _syncState.value.copy(
                lastError = "Offline / backend not configured — message saved on this device"
            )
            return null
        }
        val shopUuid = sessionShopUuid()
        if (shopUuid != null) pushOne(msg, shopUuid)
        return null
    }

    suspend fun publishTyping(businessId: Long, threadKey: String) {
        if (!SupabaseConfig.IS_CONFIGURED) return
        val user = sessionManager.getCurrentUser() ?: return
        if (sessionManager.getBusinessId() != businessId) return
        val shopUuid = sessionShopUuid() ?: return
        runCatching {
            client.post(
                table = "chat_typing",
                bodyJson = buildJsonObject {
                    put("shop_id", shopUuid)
                    put("thread_key", threadKey)
                    put("user_id", user.id)
                    put("display_name", user.fullName.ifBlank { if (sessionManager.getRole() == "owner") "Owner" else "Employee" })
                    put("expires_at", System.currentTimeMillis() + 6_000L)
                }.toString(),
                preferReturn = "minimal",
                onConflict = "shop_id,thread_key,user_id",
                mergeDuplicates = true
            )
        }
    }

    suspend fun typingNames(businessId: Long, threadKey: String): List<String> {
        if (!SupabaseConfig.IS_CONFIGURED) return emptyList()
        val me = sessionManager.getCurrentUser()?.id ?: 0L
        if (sessionManager.getBusinessId() != businessId) return emptyList()
        val shopUuid = sessionShopUuid() ?: return emptyList()
        return runCatching {
            val res = client.get(
                table = "chat_typing",
                filters = mapOf(
                    "shop_id" to "eq.$shopUuid",
                    "thread_key" to "eq.$threadKey",
                    "expires_at" to "gt.${System.currentTimeMillis()}"
                ),
                limit = 20
            ) as? SupabaseRestClient.Result.Success ?: return@runCatching emptyList()
            client.parseArray(res.body).mapNotNull { el ->
                val o = try { el.jsonObject } catch (_: Exception) { return@mapNotNull null }
                if (o.longOrNull("user_id") == me) return@mapNotNull null
                o.str("display_name").ifBlank { null }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun markThreadRead(businessId: Long, threadKey: String) {
        val myKey = currentMemberKey() ?: return
        val now = System.currentTimeMillis()
        chatMessageDao.markThreadIncomingRead(businessId, threadKey, myKey, now)
        if (!SupabaseConfig.IS_CONFIGURED) return
        val myUid = myKey.removePrefix("u:").toLongOrNull() ?: return
        val shopUuid = sessionShopUuid() ?: return
        runCatching {
            client.patch(
                table = "team_messages",
                filters = mapOf(
                    "shop_id" to "eq.$shopUuid",
                    "recipient_user_id" to "eq.$myUid"
                ),
                bodyJson = buildJsonObject { put("read_at", now) }.toString()
            )
        }
    }

    suspend fun startSyncing(scope: CoroutineScope, businessId: Long, intervalMs: Long = 10_000L): Job {
        val shopUuid = sessionShopUuid().orEmpty()
        return realtime.observeChannelTicks(
            scope = scope,
            channel = if (shopUuid.isBlank()) "" else RealtimeChannels.teamChat(shopUuid),
            pollFallbackMillis = intervalMs,
            onTick = { syncNow(businessId) }
        )
    }

    suspend fun syncNow(businessId: Long) {
        if (!SupabaseConfig.IS_CONFIGURED) return
        if (sessionManager.getBusinessId() != businessId) return
        _syncState.value = _syncState.value.copy(inProgress = true)
        try {
            val shopUuid = sessionShopUuid() ?: return
            if (System.currentTimeMillis() - lastMembershipSyncAt > 60_000L) {
                syncStoreMembers(businessId, shopUuid)
                lastMembershipSyncAt = System.currentTimeMillis()
            }
            pushPending(businessId, shopUuid)
            pullMessages(businessId, shopUuid)
            _syncState.value = SyncState(inProgress = false, lastError = null, lastSyncAt = System.currentTimeMillis())
        } catch (e: Exception) {
            _syncState.value = SyncState(inProgress = false, lastError = "Team sync error: ${e.message}")
        }
    }

    suspend fun syncStoreMembers(businessId: Long) {
        val shopUuid = sessionShopUuid() ?: return
        syncStoreMembers(businessId, shopUuid)
    }

    suspend fun syncStoreMembers(businessId: Long, shopUuid: String) {
        if (businessId != sessionManager.getBusinessId()) return
        val isOwner = sessionManager.getRole() == "owner"
        if (!isOwner) {
            val me = sessionManager.getCurrentUser() ?: return
            val emp = employeeDao.getByUserAndBusiness(me.id, businessId) ?: return
            if (!emp.isActive) return
            val row = buildJsonObject {
                put("shop_id", shopUuid)
                put("user_id", me.id)
                put("employee_id", emp.id)
                put("member_role", "employee")
                put("role_label", emp.role)
                put("member_key", memberKey(me.id))
                put("display_name", me.fullName.ifBlank { emp.name })
                put("is_active", true)
                put("employee_code", emp.code)
            }
            client.post(
                table = "store_members",
                bodyJson = row.toString(),
                preferReturn = "minimal",
                onConflict = "shop_id,user_id",
                mergeDuplicates = true
            )
            return
        }

        val members = teamMembers(businessId).filter { it.userId > 0L }
        if (members.isNotEmpty()) {
            val rows = members.map { m ->
                // Look up employee code for this member (employees have a code; owner doesn't)
                val empCode = if (!m.isOwner && m.employeeId > 0L) {
                    employeeDao.getById(m.employeeId)?.code ?: ""
                } else ""
                buildJsonObject {
                    put("shop_id", shopUuid)
                    put("user_id", m.userId)
                    put("employee_id", m.employeeId)
                    put("member_role", if (m.isOwner) "owner" else "employee")
                    put("role_label", m.role)
                    put("member_key", m.memberKey)
                    put("display_name", m.name)
                    put("is_active", true)
                    put("employee_code", empCode)
                }
            }
            val arr = kotlinx.serialization.json.JsonArray(rows)
            client.post(
                table = "store_members",
                bodyJson = arr.toString(),
                preferReturn = "minimal",
                onConflict = "shop_id,user_id",
                mergeDuplicates = true
            )
        }
        val inactive = employeeDao.getEmployeesByBusinessOnce(businessId).filter { !it.isActive && it.userId > 0L }
        for (emp in inactive) {
            runCatching {
                client.patch(
                    table = "store_members",
                    filters = mapOf("shop_id" to "eq.$shopUuid", "user_id" to "eq.${emp.userId}"),
                    bodyJson = buildJsonObject { put("is_active", false) }.toString()
                )
            }
        }
    }

    private suspend fun pushPending(businessId: Long, shopUuid: String) {
        for (msg in chatMessageDao.getPendingPush(businessId)) {
            pushOne(msg, shopUuid)
        }
    }

    private suspend fun pushOne(msg: ChatMessage, shopUuid: String) {
        var attachmentUrl = msg.attachmentUrl
        if (attachmentUrl.isNotBlank() && !attachmentUrl.startsWith("http")) {
            uploadedUrls[attachmentUrl]?.let { attachmentUrl = it }
            if (!attachmentUrl.startsWith("http")) {
                val localFile = java.io.File(attachmentUrl)
                val uploaded = if (localFile.exists()) mediaStorage.uploadShopMedia(msg.attachmentUrl, "chat") else null
                if (uploaded != null) {
                    attachmentUrl = uploaded
                    uploadedUrls[msg.attachmentUrl] = uploaded
                } else {
                    _syncState.value = _syncState.value.copy(
                        inProgress = false,
                        lastError = if (localFile.exists()) "Attachment not yet uploaded — will retry shortly" else null
                    )
                    return
                }
            }
        }

        val threadKey = msg.threadKey.ifBlank { "team" }
        val body = buildJsonObject {
            put("id", msg.remoteId)
            put("shop_id", shopUuid)
            put("thread_key", threadKey)
            put("sender_key", msg.senderKey)
            put("sender_user_id", msg.senderUserId)
            put("sender_label", msg.senderLabel)
            put("sender_role", msg.senderRole)
            put("recipient_key", msg.recipientKey)
            put("recipient_user_id", msg.recipientUserId)
            put("is_broadcast", msg.isBroadcast)
            put("text", msg.text.ifBlank { msg.attachmentName })
            put("attachment_url", attachmentUrl)
            put("attachment_name", msg.attachmentName)
            put("attachment_type", msg.attachmentType)
            put("timestamp_millis", msg.timestamp)
            if (msg.readAt != null) put("read_at", msg.readAt!!)
        }
        val res = client.post(
            table = "team_messages",
            bodyJson = json.encodeToString(JsonObject.serializer(), body),
            preferReturn = "minimal",
            mergeDuplicates = true
        )
        if (res is SupabaseRestClient.Result.Success) {
            chatMessageDao.confirmPush(msg.id, msg.remoteId)
            realtime.sendBroadcast(RealtimeChannels.teamChat(shopUuid), "message")
        } else {
            val failure = res as SupabaseRestClient.Result.Failure
            val tableMissing = failure.message.contains("PGRST205") ||
                failure.message.contains("team_messages", ignoreCase = true) && failure.message.contains("not find", ignoreCase = true) ||
                failure.message.contains("relation \"public.team_messages\" does not exist", ignoreCase = true)
            _syncState.value = _syncState.value.copy(
                inProgress = false,
                lastError = if (tableMissing) {
                    "Team sync not enabled on backend yet — run supabase/migration-phase5.sql (messages saved locally)"
                } else {
                    "Team message not yet delivered: ${failure.message}"
                }
            )
        }
    }

    private suspend fun pullMessages(businessId: Long, shopUuid: String) {
        val myKey = currentMemberKey() ?: return
        val myUid = myKey.removePrefix("u:").toLongOrNull() ?: return
        val res = client.get(
            table = "team_messages",
            filters = mapOf("shop_id" to "eq.$shopUuid"),
            order = "timestamp_millis.desc",
            limit = 500
        )
        if (res is SupabaseRestClient.Result.Failure) {
            _syncState.value = _syncState.value.copy(lastError = "Team inbox not updated: ${res.message}")
            return
        }
        if (res !is SupabaseRestClient.Result.Success) return
        val parsed = client.parseArray(res.body).mapNotNull { el ->
            val o = try { el.jsonObject } catch (_: Exception) { return@mapNotNull null }
            val threadKey = o.str("thread_key").ifBlank { "team" }
            val senderKey = o.str("sender_key")
            val recipientKey = o.str("recipient_key")
            val isBroadcast = o.str("is_broadcast").toBooleanStrictOrNull() ?: false
            // Defense-in-depth participant check (server RLS also enforces this)
            val visible = threadKey == "team" || isBroadcast || senderKey == myKey || recipientKey == myKey
            if (!visible) return@mapNotNull null

            val remoteId = o.str("id")
            if (remoteId.isBlank()) return@mapNotNull null
            val localExisting = chatMessageDao.getByRemoteId(remoteId)
            if (localExisting != null && localExisting.pendingPush) return@mapNotNull null

            val remoteReadAt = (o["read_at"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
            val mergedReadAt = when {
                localExisting?.readAt != null && remoteReadAt != null -> maxOf(localExisting.readAt, remoteReadAt)
                localExisting?.readAt != null -> localExisting.readAt
                else -> remoteReadAt
            }
            ChatMessage(
                id = localExisting?.id ?: 0L,
                businessId = businessId,
                senderRole = o.str("sender_role").ifBlank { "employee" },
                senderLabel = o.str("sender_label"),
                text = o.str("text"),
                timestamp = o.longOrNull("timestamp_millis"),
                threadKey = threadKey,
                senderUserId = o.longOrNull("sender_user_id"),
                recipientUserId = o.longOrNull("recipient_user_id"),
                senderKey = senderKey,
                recipientKey = recipientKey,
                isBroadcast = isBroadcast,
                attachmentUrl = o.str("attachment_url").ifBlank { localExisting?.attachmentUrl.orEmpty() },
                attachmentName = o.str("attachment_name").ifBlank { localExisting?.attachmentName.orEmpty() },
                attachmentType = o.str("attachment_type").ifBlank { localExisting?.attachmentType.orEmpty() },
                remoteId = remoteId,
                pendingPush = false,
                readAt = mergedReadAt
            )
        }
        val newlyInserted = mutableSetOf<String>()
        for (m in parsed) {
            val alreadyLocal = chatMessageDao.getByRemoteId(m.remoteId) != null
            if (m.id > 0L) chatMessageDao.update(m) else chatMessageDao.insert(m)
            if (!alreadyLocal) newlyInserted.add(m.remoteId)
            val addressedToMe = m.recipientUserId == myUid || m.threadKey.startsWith("dm:") && m.senderUserId != myUid
            if (m.remoteId in newlyInserted && m.readAt == null && m.senderUserId != myUid &&
                m.timestamp > System.currentTimeMillis() - 5 * 60_000L &&
                (addressedToMe || m.isBroadcast)
            ) {
                val title = if (m.isBroadcast) "Team announcement from ${m.senderLabel}" else "Team message from ${m.senderLabel}"
                notificationRepository.createDeduplicated(
                    AppNotification(
                        userId = myUid,
                        businessId = businessId,
                        type = "chat_message",
                        title = title,
                        body = m.text.take(120),
                        actionRoute = "chat",
                        createdAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }
}
