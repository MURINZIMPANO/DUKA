package com.duka.phase3.chat

import com.duka.app.data.local.dao.BusinessDao
import com.duka.app.data.local.dao.ClientChatMessageDao
import com.duka.app.data.local.dao.EmployeeDao
import com.duka.app.data.local.dao.UserDao
import com.duka.app.data.local.entity.AppNotification
import com.duka.app.data.local.entity.ClientChatMessage
import com.duka.app.data.media.MediaStorage
import com.duka.app.data.repository.AppNotificationRepository
import com.duka.app.data.session.SessionManager
import com.duka.phase3.sync.SupabaseConfig
import com.duka.phase3.sync.SupabaseRequestContext
import com.duka.phase3.sync.SupabaseRealtimeClient
import com.duka.phase3.sync.SupabaseRestClient
import com.duka.phase3.sync.RealtimeChannels
import com.duka.phase3.sync.intOrNull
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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest
import java.util.UUID

class ClientChatService(
    private val dao: ClientChatMessageDao,
    private val client: SupabaseRestClient = SupabaseRestClient(),
    private val sessionManager: SessionManager,
    private val mediaStorage: MediaStorage,
    private val notificationRepository: AppNotificationRepository,
    private val userDao: UserDao,
    private val employeeDao: EmployeeDao,
    private val businessDao: BusinessDao,
    private val realtime: SupabaseRealtimeClient
) {
    data class SendState(
        val inProgress: Boolean = false,
        val lastError: String? = null,
        val configured: Boolean = SupabaseConfig.IS_CONFIGURED
    )

    private val _sendState = MutableStateFlow(SendState())
    val sendState: StateFlow<SendState> = _sendState

    private val json = Json { ignoreUnknownKeys = true }
    private var pollJob: Job? = null
    private var inboxJob: Job? = null

    fun conversationId(shopRemoteId: String, clientUserId: Long): String {
        val raw = "duka-conv-$shopRemoteId-$clientUserId"
        val bytes = MessageDigest.getInstance("MD5").digest(raw.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun observeConversation(conversationId: String): Flow<List<ClientChatMessage>> =
        dao.observeConversation(conversationId)

    fun observeConversationInShop(conversationId: String, shopRemoteId: String): Flow<List<ClientChatMessage>> =
        dao.observeConversationInShop(conversationId, shopRemoteId)

    fun observeShopMessages(shopRemoteId: String): Flow<List<ClientChatMessage>> =
        dao.observeByShop(shopRemoteId)

    suspend fun sendMessage(
        conversationId: String,
        shopRemoteId: String,
        clientUserId: Long,
        senderRole: String,          // "client" or "owner"/"employee" (staff)
        senderLabel: String,
        text: String,
        timestamp: Long = System.currentTimeMillis(),
        attachmentUrl: String = "",
        attachmentName: String = "",
        attachmentType: String = "",
        productRef: String = "",
        productName: String = ""
    ) {
        val sessionUid = sessionManager.getCurrentUser()?.id ?: 0L
        val isStaff = senderRole != "client"
        val senderUserId = if (isStaff) sessionUid.takeIf { it > 0 } ?: 0L else clientUserId
        var assignedEmployeeId = 0L
        if (isStaff) {
            val emp = sessionManager.getBusinessId().takeIf { it > 0 }?.let { bid ->
                employeeDao.getByUserAndBusiness(senderUserId, bid)
            }
            assignedEmployeeId = emp?.id ?: 0L
            if (assignedEmployeeId > 0L) {
                val existingAssigned = dao.lastMessage(conversationId)?.assignedEmployeeId ?: 0L
                if (existingAssigned == 0L) {
                    dao.assignConversation(conversationId, shopRemoteId, assignedEmployeeId)
                }
            }
        }

        val local = ClientChatMessage(
            remoteId = UUID.randomUUID().toString(),   // immutable UUID PK from birth — never re-keyed
            conversationId = conversationId,
            shopId = shopRemoteId,
            clientUserId = clientUserId,
            senderRole = if (isStaff) "owner" else "client",
            participantType = if (isStaff) "employee" else "client",
            senderLabel = senderLabel,
            text = text,
            timestamp = timestamp,
            pendingPush = true,
            senderUserId = senderUserId,
            assignedEmployeeId = if (assignedEmployeeId > 0L) assignedEmployeeId else (dao.lastMessage(conversationId)?.assignedEmployeeId ?: 0L),
            resolvedAt = 0L,
            readAt = 0L,
            attachmentUrl = attachmentUrl,
            attachmentName = attachmentName,
            attachmentType = attachmentType,
            productRef = productRef,
            productName = productName
        )
        dao.upsert(local)

        if (!SupabaseConfig.IS_CONFIGURED) {
            _sendState.value = SendState(
                lastError = "Backend not configured — message saved on this device only",
                configured = false
            )
            return
        }
        pushOne(local)
    }

    fun startPolling(
        scope: CoroutineScope,
        conversationId: String,
        shopRemoteId: String,
        clientUserId: Long
    ): Job {
        pollJob?.cancel()
        pollJob = realtime.observeChannelTicks(
            scope = scope,
            channel = RealtimeChannels.clientChat(shopRemoteId, conversationId),
            pollFallbackMillis = 8_000L,
            onTick = {
                pullMessages(conversationId, shopRemoteId)
                retryPending(conversationId, shopRemoteId)
            }
        )
        return pollJob!!
    }

    fun startShopInboxPolling(scope: CoroutineScope, shopRemoteId: String): Job {
        inboxJob?.cancel()
        inboxJob = realtime.observeChannelTicks(
            scope = scope,
            channel = RealtimeChannels.shopChatInbox(shopRemoteId),
            pollFallbackMillis = 8_000L,
            onTick = {
                pullShopInbox(shopRemoteId)
                retryPendingForShop(shopRemoteId)
            }
        )
        return inboxJob!!
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
        inboxJob?.cancel()
        inboxJob = null
    }

    suspend fun pullMessages(conversationId: String, shopRemoteId: String) {
        if (!SupabaseConfig.IS_CONFIGURED || shopRemoteId.isBlank()) return
        val res = client.get(
            table = "messages",
            filters = mapOf(
                "conversation_id" to "eq.$conversationId",
                "shop_id" to "eq.$shopRemoteId"
            ),
            order = "timestamp_millis.asc",
            limit = 500
        )
        if (res is SupabaseRestClient.Result.Success) {
            mergeServerRows(res.body, shopRemoteId, isStaffViewer())
        }
    }

    suspend fun pullShopInbox(shopRemoteId: String) {
        if (!SupabaseConfig.IS_CONFIGURED || shopRemoteId.isBlank()) return
        if (!isStaffForShop(shopRemoteId)) return
        val res = client.get(
            table = "messages",
            filters = mapOf("shop_id" to "eq.$shopRemoteId"),
            order = "timestamp_millis.desc",
            limit = 500
        )
        if (res is SupabaseRestClient.Result.Success) {
            mergeServerRows(res.body, shopRemoteId, isStaffViewer = true)
        }
    }

    suspend fun retryPending() {
        if (!SupabaseConfig.IS_CONFIGURED) return
        dao.pendingAll().forEach { pushOne(it) }
    }

    suspend fun retryPending(conversationId: String, shopRemoteId: String) {
        dao.pendingFor(conversationId).forEach { pushOne(it) }
    }

    private suspend fun retryPendingForShop(shopRemoteId: String) {
        dao.pendingForShop(shopRemoteId).forEach { pushOne(it) }
    }

    suspend fun publishTyping(conversationId: String, shopRemoteId: String, displayName: String) {
        if (!SupabaseConfig.IS_CONFIGURED || shopRemoteId.isBlank()) return
        val uid = sessionManager.getCurrentUser()?.id ?: 0L
        if (uid <= 0L) return
        runCatching {
            client.post(
                table = "chat_typing",
                bodyJson = buildJsonObject {
                    put("shop_id", shopRemoteId)
                    put("thread_key", conversationId)
                    put("user_id", uid)
                    put("display_name", displayName.ifBlank { "Someone" })
                    put("expires_at", System.currentTimeMillis() + 6_000L)
                }.toString(),
                preferReturn = "minimal",
                onConflict = "shop_id,thread_key,user_id",
                mergeDuplicates = true
            )
        }
    }

    suspend fun typingNames(conversationId: String, shopRemoteId: String): List<String> {
        if (!SupabaseConfig.IS_CONFIGURED || shopRemoteId.isBlank()) return emptyList()
        val me = sessionManager.getCurrentUser()?.id ?: 0L
        return runCatching {
            val res = client.get(
                table = "chat_typing",
                filters = mapOf(
                    "shop_id" to "eq.$shopRemoteId",
                    "thread_key" to "eq.$conversationId",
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

    suspend fun markConversationRead(conversationId: String, shopRemoteId: String, viewerIsStaff: Boolean) {
        val now = System.currentTimeMillis()
        val readerRole = if (viewerIsStaff) "owner" else "client"
        dao.markPeerMessagesRead(conversationId, readerRole, now)
        if (!SupabaseConfig.IS_CONFIGURED) return
        val peerRoleFilter = if (viewerIsStaff) "in.(client)" else "in.(owner,system)"
        val filters = mutableMapOf(
            "conversation_id" to "eq.$conversationId",
            "shop_id" to "eq.$shopRemoteId",
            "sender_role" to peerRoleFilter
        )
        runCatching {
            client.patch("messages", filters, buildJsonObject { put("read_at", now) }.toString())
        }
    }

    suspend fun assignConversation(conversationId: String, shopRemoteId: String, employeeId: Long) {
        dao.assignConversation(conversationId, shopRemoteId, employeeId)
        if (!SupabaseConfig.IS_CONFIGURED) return
        val res = client.patch(
            table = "messages",
            filters = mapOf("conversation_id" to "eq.$conversationId", "shop_id" to "eq.$shopRemoteId"),
            bodyJson = buildJsonObject { put("assigned_employee_id", employeeId) }.toString()
        )
        if (res is SupabaseRestClient.Result.Failure) {
            _sendState.value = SendState(
                lastError = "Assignment saved locally, not yet synced: ${res.message}",
                configured = true
            )
        }
    }

    suspend fun setConversationResolved(conversationId: String, shopRemoteId: String, resolved: Boolean) {
        val resolvedAt = if (resolved) System.currentTimeMillis() else 0L
        dao.setConversationResolved(conversationId, shopRemoteId, resolvedAt)
        if (!SupabaseConfig.IS_CONFIGURED) return
        val res = client.patch(
            table = "messages",
            filters = mapOf("conversation_id" to "eq.$conversationId", "shop_id" to "eq.$shopRemoteId"),
            bodyJson = buildJsonObject { put("resolved_at", resolvedAt) }.toString()
        )
        if (res is SupabaseRestClient.Result.Failure) {
            _sendState.value = SendState(
                lastError = "Resolution status saved locally, not yet synced: ${res.message}",
                configured = true
            )
        }
    }

    suspend fun ensureStaffShopSynced(): String? {
        val bid = sessionManager.getBusinessId()
        if (bid <= 0L) return null
        val b = businessDao.getById(bid) ?: return null
        val shopUuid = SupabaseRequestContext.shopUuidFor(b.id, b.createdAt)
        SupabaseRequestContext.shopUuid = shopUuid
        SupabaseRequestContext.storeLocalId = b.id
        ensureShopExists(shopUuid, b.name, b.type, b.district)
        return shopUuid
    }

    private suspend fun mergeServerRows(body: String, expectedShopId: String, isStaffViewer: Boolean) {
        val rows = client.parseArray(body).mapNotNull { el ->
            val o = try { el.jsonObject } catch (_: Exception) { return@mapNotNull null }
            try {
                val shopId = o.str("shop_id").ifBlank { expectedShopId }
                if (shopId != expectedShopId) return@mapNotNull null
                val rawRole = o.str("sender_role")
                val pType = o.str("participant_type").ifBlank {
                    if (rawRole == "client") "client" else "owner"
                }
                val localSenderRole = when {
                    rawRole == "system" -> "system"
                    pType == "client" || rawRole == "client" -> "client"
                    else -> "owner"
                }
                ClientChatMessage(
                    remoteId = o.str("id"),
                    conversationId = o.str("conversation_id"),
                    shopId = shopId,
                    clientUserId = o.longOrNull("client_user_id"),
                    senderRole = localSenderRole,
                    participantType = if (localSenderRole == "system") "client" else pType,
                    senderLabel = o.str("sender_label"),
                    text = o.str("text"),
                    timestamp = o.longOrNull("timestamp_millis"),
                    pendingPush = false,
                    senderUserId = o.longOrNull("sender_user_id"),
                    assignedEmployeeId = o.longOrNull("assigned_employee_id"),
                    resolvedAt = o.longOrNull("resolved_at"),
                    readAt = o.longOrNull("read_at"),
                    attachmentUrl = o.str("attachment_url"),
                    attachmentName = o.str("attachment_name"),
                    attachmentType = o.str("attachment_type"),
                    productRef = o.str("product_ref"),
                    productName = o.str("product_name")
                )
            } catch (_: Exception) {
                null
            }
        }
        if (rows.isNotEmpty()) {
            val localByRemote = rows.associate { it.remoteId to dao.getByRemoteId(it.remoteId) }
            val merged = rows.map { incoming ->
                val local = localByRemote[incoming.remoteId]
                when {
                    local == null -> incoming
                    local.pendingPush -> local
                    else -> incoming.copy(
                        readAt = maxOf(incoming.readAt, local.readAt),
                        resolvedAt = if (incoming.resolvedAt == 0L) local.resolvedAt else incoming.resolvedAt,
                        assignedEmployeeId = if (incoming.assignedEmployeeId == 0L) local.assignedEmployeeId else incoming.assignedEmployeeId
                    )
                }
            }
            dao.upsertAll(merged)

            // Local notification only for rows genuinely new to this device and unread.
            val viewerUid = sessionManager.getCurrentUser()?.id ?: return
            for (m in merged) {
                if (localByRemote[m.remoteId] != null || m.readAt > 0L || m.senderRole == "system") continue
                val forMe = if (isStaffViewer) {
                    m.senderRole == "client" && isStaffForShop(m.shopId)
                } else {
                    m.senderRole != "client" && m.clientUserId == viewerUid
                }
                if (forMe) {
                    notificationRepository.createDeduplicated(
                        AppNotification(
                            userId = viewerUid,
                            businessId = sessionManager.getBusinessId(),
                            type = "chat_message",
                            title = "New message from ${m.senderLabel.ifBlank { if (m.senderRole == "client") "a client" else "shop" }}",
                            body = m.text.ifBlank { m.attachmentName.ifBlank { "Sent an attachment" } }.take(120),
                            actionRoute = if (isStaffViewer) "owner_client_chats" else "client_chat/${m.shopId}/${m.clientUserId}/client",
                            createdAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }
    }

    private suspend fun pushOne(msg: ClientChatMessage) {
        _sendState.value = _sendState.value.copy(inProgress = true, configured = true)
        ensureShopExists(msg.shopId, "Shop", "Other", "")

        // Upload attachment to Storage first if local-only file; never send a device-local path to peers.
        var remoteAttachmentUrl = msg.attachmentUrl
        if (msg.attachmentUrl.isNotBlank() && !msg.attachmentUrl.startsWith("http")) {
            val localFile = java.io.File(msg.attachmentUrl)
            val uploaded = if (localFile.exists()) mediaStorage.uploadShopMediaTo(msg.shopId, msg.attachmentUrl, "chat") else null
            when {
                uploaded != null -> remoteAttachmentUrl = uploaded
                localFile.exists() -> {
                    _sendState.value = SendState(
                        inProgress = false,
                        lastError = "Attachment not yet uploaded — will retry when connection improves",
                        configured = true
                    )
                    return
                }
                else -> remoteAttachmentUrl = ""
            }
        }

        val wireSenderRole = when (msg.senderRole) {
            "client" -> "client"
            "system" -> "system"
            else -> "owner"
        }
        val textToSend = if (msg.text.isBlank() && msg.attachmentName.isNotBlank()) msg.attachmentName else msg.text

        val fullPayload = buildJsonObject {
            put("id", msg.remoteId)
            put("conversation_id", msg.conversationId)
            put("shop_id", msg.shopId)
            put("client_user_id", msg.clientUserId)
            put("sender_role", wireSenderRole)
            put("sender_label", msg.senderLabel)
            put("text", textToSend)
            put("timestamp_millis", msg.timestamp)
            put("participant_type", if (wireSenderRole == "client") "client" else if (wireSenderRole == "system") "client" else msg.participantType.ifBlank { "owner" })
            put("sender_user_id", msg.senderUserId)
            put("assigned_employee_id", msg.assignedEmployeeId)
            put("resolved_at", msg.resolvedAt)
            put("read_at", msg.readAt)
            put("attachment_url", remoteAttachmentUrl)
            put("attachment_name", msg.attachmentName)
            put("attachment_type", msg.attachmentType)
            put("product_ref", msg.productRef)
            put("product_name", msg.productName)
        }
        val res = client.post(
            table = "messages",
            bodyJson = json.encodeToString(JsonObject.serializer(), fullPayload),
            preferReturn = "minimal",
            mergeDuplicates = true
        )
        when (res) {
            is SupabaseRestClient.Result.Success -> {
                dao.confirmPushByRemoteId(msg.remoteId)
                _sendState.value = SendState(configured = true)
                // Content-free ticks: peers pull the new row immediately via RLS REST.
                realtime.sendBroadcast(RealtimeChannels.clientChat(msg.shopId, msg.conversationId), "message")
                realtime.sendBroadcast(RealtimeChannels.shopChatInbox(msg.shopId), "message")
            }
            is SupabaseRestClient.Result.Failure -> {
                if (SupabaseRestClient.isMissingColumnError(res.message) || res.message.contains("PGRST204")) {
                    val minimal = buildJsonObject {
                        put("id", msg.remoteId)
                        put("conversation_id", msg.conversationId)
                        put("shop_id", msg.shopId)
                        put("client_user_id", msg.clientUserId)
                        put("sender_role", wireSenderRole)
                        put("sender_label", msg.senderLabel)
                        put("text", textToSend)
                        put("timestamp_millis", msg.timestamp)
                    }
                    val retry = client.post(
                        table = "messages",
                        bodyJson = json.encodeToString(JsonObject.serializer(), minimal),
                        preferReturn = "minimal",
                        mergeDuplicates = true
                    )
                    if (retry is SupabaseRestClient.Result.Success) {
                        dao.confirmPushByRemoteId(msg.remoteId)
                        _sendState.value = SendState(configured = true)
                        realtime.sendBroadcast(RealtimeChannels.clientChat(msg.shopId, msg.conversationId), "message")
                        realtime.sendBroadcast(RealtimeChannels.shopChatInbox(msg.shopId), "message")
                        return
                    }
                    _sendState.value = SendState(
                        lastError = "Message not yet delivered: ${(retry as SupabaseRestClient.Result.Failure).message}",
                        configured = true
                    )
                } else {
                    _sendState.value = SendState(
                        lastError = "Message not yet delivered: ${res.message}",
                        configured = true
                    )
                }
            }
        }
    }

    private suspend fun ensureShopExists(shopUuid: String, name: String, category: String, district: String) {
        if (shopUuid.isBlank()) return
        val existing = client.get("shops", filters = mapOf("id" to "eq.$shopUuid"), limit = 1)
        if (existing is SupabaseRestClient.Result.Success && existing.body.isNotBlank() && existing.body != "[]") return
        val payload = buildJsonObject {
            put("id", shopUuid)
            put("name", name)
            put("category", category)
            put("district", district)
        }
        client.post("shops", payload.toString(), preferReturn = "minimal", mergeDuplicates = true)
    }

    private fun isStaffViewer(): Boolean {
        val ctxRole = SupabaseRequestContext.role
        return ctxRole == "owner" || ctxRole == "employee"
    }

    private suspend fun isStaffForShop(shopRemoteId: String): Boolean {
        val role = sessionManager.getRole() ?: return false
        if (role != "owner" && role != "employee") return false
        val bid = sessionManager.getBusinessId()
        if (bid <= 0L) return false
        val b = businessDao.getById(bid) ?: return false
        return SupabaseRequestContext.shopUuidFor(b.id, b.createdAt) == shopRemoteId
    }
}
