package com.duka.phase4.sync

import com.duka.app.data.local.dao.UserDao
import com.duka.app.data.local.entity.AppNotification
import com.duka.app.data.local.entity.Business
import com.duka.app.data.local.entity.Sale
import com.duka.app.data.local.entity.StockAdjustment
import com.duka.app.data.repository.AppNotificationRepository
import com.duka.app.data.repository.BusinessRepository
import com.duka.app.data.repository.ProductRepository
import com.duka.app.data.repository.PurchaseRepository
import com.duka.app.data.repository.SaleRepository
import com.duka.app.data.repository.StockAdjustmentRepository
import com.duka.app.data.session.SessionManager
import com.duka.phase3.sync.RealtimeChannels
import com.duka.phase3.sync.SupabaseConfig
import com.duka.phase3.sync.SupabaseRealtimeClient
import com.duka.phase3.sync.SupabaseRestClient
import com.duka.phase3.sync.dbl
import com.duka.phase3.sync.longOrNull
import com.duka.phase3.sync.str
import com.duka.phase4.data.ClientPurchase
import com.duka.phase4.data.ClientPurchaseDao
import com.duka.app.data.local.dao.ClientChatMessageDao
import com.duka.app.data.local.entity.ClientChatMessage
import com.duka.app.data.local.entity.Purchase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ClientPurchaseSyncService @Inject constructor(
    private val dao: ClientPurchaseDao,
    private val client: SupabaseRestClient,
    private val saleRepository: SaleRepository,
    private val productRepository: ProductRepository,
    private val businessRepository: BusinessRepository,
    private val clientChatMessageDao: ClientChatMessageDao,
    private val purchaseRepository: PurchaseRepository,
    private val stockAdjustmentRepository: StockAdjustmentRepository,
    private val appNotificationRepository: AppNotificationRepository,
    private val userDao: UserDao,
    private val sessionManager: SessionManager,
    private val realtime: SupabaseRealtimeClient
) {
    data class SyncState(
        val inProgress: Boolean = false,
        val lastError: String? = null,
        val configured: Boolean = SupabaseConfig.IS_CONFIGURED,
        val importedCount: Int = 0
    )

    private val _syncState = MutableStateFlow(SyncState())
    val syncState: StateFlow<SyncState> = _syncState

    private val json = Json { ignoreUnknownKeys = true }

    fun observePurchase(remoteId: String): Flow<ClientPurchase?> = dao.observeByRemoteId(remoteId)

    fun observeClientPurchases(clientUserId: Long): Flow<List<ClientPurchase>> = dao.observeByClient(clientUserId)

    suspend fun getPurchase(remoteId: String): ClientPurchase? = dao.getByRemoteId(remoteId)

    suspend fun saveReceiptNumber(remoteId: String, receiptNumber: String) {
        if (receiptNumber.isBlank()) return
        dao.updateReceiptNumber(remoteId, receiptNumber)
        purchaseRepository.updateReceiptNumberByRemoteId(remoteId, receiptNumber)
        val updated = dao.getByRemoteId(remoteId) ?: return
        if (SupabaseConfig.IS_CONFIGURED) {
            pushOne(updated)
            val confirmed = dao.getByRemoteId(remoteId)
            if (confirmed != null && !confirmed.pendingPush) {
                runCatching {
                    client.patch(
                        table = "client_sales",
                        filters = mapOf("id" to "eq.${confirmed.remoteId}"),
                        bodyJson = buildJsonObject { put("receipt_number", receiptNumber) }.toString()
                    )
                }
            }
        }
    }

    suspend fun recordPurchase(
        shopRemoteId: String,
        shopName: String,
        productName: String,
        unitPrice: Double,
        quantity: Int,
        clientUserId: Long,
        category: String = ""
    ): ClientPurchase {
        require(quantity > 0) { "Quantity must be positive" }
        val timestamp = System.currentTimeMillis()
        val purchase = ClientPurchase(
            remoteId = purchaseUuid(shopRemoteId, clientUserId, timestamp),
            shopRemoteId = shopRemoteId,
            shopName = shopName,
            productName = productName,
            unitPrice = unitPrice,
            quantity = quantity,
            total = unitPrice * quantity,
            receiptNumber = "",
            clientUserId = clientUserId,
            timestamp = timestamp,
            pendingPush = true,
            importedSaleId = 0,
            category = category
        )
        // Local row starts as pending. It is only marked paid (and mirrored to
        // the customer's spending dashboard) after the server confirms payment.
        dao.upsert(purchase)
        pushOne(purchase)
        return dao.getByRemoteId(purchase.remoteId) ?: purchase
    }

    /** Re-run server confirmation for one purchase (used by the Retry button). */
    suspend fun retryPurchase(remoteId: String): ClientPurchase? {
        val purchase = dao.getByRemoteId(remoteId) ?: return null
        if (SupabaseConfig.IS_CONFIGURED) pushOne(purchase)
        return dao.getByRemoteId(remoteId)
    }

    suspend fun retryPending() {
        if (!SupabaseConfig.IS_CONFIGURED) return
        dao.pendingAll().forEach { pushOne(it) }
    }

    private suspend fun mirrorToClientBudget(purchase: ClientPurchase) {
        if (purchaseRepository.getByRemoteId(purchase.remoteId) != null) return
        val localBusinessId = resolveLocalBusinessId(purchase.shopRemoteId, purchase.shopName)
        val localProduct = runCatching {
            productRepository.getAllActiveByBusiness(localBusinessId)
                .firstOrNull { it.name.equals(purchase.productName, ignoreCase = true) }
        }.getOrNull()
        purchaseRepository.createPurchase(
            Purchase(
                clientUserId = purchase.clientUserId,
                businessId = localBusinessId,
                productId = localProduct?.id ?: 0L,
                amount = purchase.total,
                timestamp = purchase.timestamp,
                receiptNumber = purchase.receiptNumber,
                category = purchase.category,
                shopName = purchase.shopName,
                remoteId = purchase.remoteId
            )
        )
    }

    private suspend fun resolveLocalBusinessId(shopRemoteId: String, shopName: String): Long {
        val all = businessRepository.getAllOnce()
        all.firstOrNull { stableShopUuid(it.id, it.createdAt) == shopRemoteId }?.let { return it.id }
        all.firstOrNull { it.name.equals(shopName, ignoreCase = true) }?.let { return it.id }
        return businessRepository.createBusiness(
            Business(
                name = shopName.ifBlank { "Shop" },
                type = "Other",
                employeeCount = 0,
                language = "en",
                district = ""
            )
        )
    }

    suspend fun pullAndImportForOwner(localBusinessId: Long) {
        val role = sessionManager.getRole()
        val sessionBid = sessionManager.getBusinessId()
        if (role != "owner" || sessionBid <= 0L || sessionBid != localBusinessId) return
        if (!SupabaseConfig.IS_CONFIGURED) return
        val business = businessRepository.getBusinessById(sessionBid) ?: return
        val shopRemoteId = stableShopUuid(business.id, business.createdAt)

        _syncState.value = _syncState.value.copy(inProgress = true)

        var res = client.get(
            table = "client_sales",
            filters = mapOf("shop_id" to "eq.$shopRemoteId", "payment_status" to "eq.paid"),
            order = "timestamp_millis.asc",
            limit = 200
        )
        if (res is SupabaseRestClient.Result.Failure && SupabaseRestClient.isMissingColumnError(res.message)) {
            res = client.get(
                table = "client_sales",
                filters = mapOf("shop_id" to "eq.$shopRemoteId"),
                order = "timestamp_millis.asc",
                limit = 200
            )
        }
        if (res is SupabaseRestClient.Result.Failure) {
            _syncState.value = _syncState.value.copy(
                inProgress = false,
                lastError = "Client purchases not updated: ${res.message}"
            )
            return
        }
        if (res !is SupabaseRestClient.Result.Success) {
            _syncState.value = _syncState.value.copy(inProgress = false)
            return
        }

        var imported = 0
        val failures = mutableListOf<String>()

        client.parseArray(res.body).forEach { el ->
            val o = try { el.jsonObject } catch (_: Exception) { return@forEach }
            val remoteId = o.str("id")
            if (remoteId.isBlank()) return@forEach
            val paymentStatus = o.str("payment_status")
            if (paymentStatus.isNotBlank() && paymentStatus != "paid") return@forEach
            try {
                val existing = dao.getByRemoteId(remoteId)
                val purchase = ClientPurchase(
                    remoteId = remoteId,
                    shopRemoteId = shopRemoteId,
                    shopName = o.str("shop_name"),
                    productName = o.str("product_name"),
                    unitPrice = o.dbl("unit_price"),
                    quantity = o.longOrNull("quantity").toInt().coerceAtLeast(1),
                    total = o.dbl("total"),
                    receiptNumber = o.str("receipt_number"),
                    clientUserId = o.longOrNull("client_user_id"),
                    timestamp = o.longOrNull("timestamp_millis"),
                    pendingPush = false,
                    importedSaleId = existing?.importedSaleId ?: 0L,
                    category = o.str("category")
                )
                dao.upsert(purchase)
                if (purchase.importedSaleId == 0L) {
                    if (importAsOwnerSale(purchase, localBusinessId)) imported++
                }
            } catch (e: Exception) {
                failures.add(e.message ?: "import failed")
            }
        }

        dao.getUnimportedForShop(shopRemoteId).forEach { queued ->
            try {
                if (queued.importedSaleId == 0L && importAsOwnerSale(queued, localBusinessId)) imported++
            } catch (e: Exception) {
                failures.add(e.message ?: "import failed")
            }
        }

        _syncState.value = SyncState(
            inProgress = false,
            lastError = failures.firstOrNull(),
            configured = true,
            importedCount = imported
        )
    }

    private suspend fun importAsOwnerSale(purchase: ClientPurchase, businessId: Long): Boolean {
        val fresh = dao.getByRemoteId(purchase.remoteId)
        if (fresh != null && fresh.importedSaleId != 0L) return false

        val product = productRepository.getAllActiveByBusiness(businessId)
            .firstOrNull { it.name.equals(purchase.productName, ignoreCase = true) }

        var saleId = 0L
        if (product != null) {
            productRepository.decrementStockBy(product.id, purchase.quantity)
            stockAdjustmentRepository.create(
                StockAdjustment(
                    productId = product.id,
                    businessId = businessId,
                    delta = -purchase.quantity,
                    reason = "client_sale",
                    timestamp = purchase.timestamp
                )
            )
            repeat(purchase.quantity) {
                saleId = saleRepository.createSale(
                    Sale(
                        productId = product.id,
                        businessId = businessId,
                        amount = purchase.unitPrice,
                        timestamp = purchase.timestamp,
                        source = "client",
                        employeeId = 0L
                    )
                )
            }
        } else {
            saleId = saleRepository.createSale(
                Sale(
                    productId = 0L,
                    businessId = businessId,
                    amount = purchase.total,
                    timestamp = purchase.timestamp,
                    source = "client",
                    employeeId = 0L
                )
            )
        }

        dao.markImported(purchase.remoteId, saleId)

        val ownerUserId = userDao.getOwnerByBusiness(businessId)?.id ?: sessionManager.getCurrentUser()?.id ?: 0L
        if (ownerUserId > 0L) {
            appNotificationRepository.createDeduplicated(
                AppNotification(
                    userId = ownerUserId,
                    businessId = businessId,
                    type = "client_sale",
                    title = if (product != null) "Client order: ${purchase.productName}" else "Client order (product not in catalog): ${purchase.productName}",
                    body = "${purchase.quantity} × ${purchase.productName} · ₣%,.0f".format(purchase.total) +
                        " from ${purchase.shopName}" +
                        if (product == null) " — stock not adjusted (no matching product)" else "",
                    actionRoute = if (product != null) "edit_product/${product.id}" else "",
                    createdAt = System.currentTimeMillis()
                ),
                windowMillis = 0L
            )
        }

        try {
            val conversationId = MessageDigest.getInstance("MD5")
                .digest("duka-conv-${purchase.shopRemoteId}-${purchase.clientUserId}".toByteArray())
                .joinToString("") { "%02x".format(it) }
            systemChatNotice(
                conversationId = conversationId,
                shopRemoteId = purchase.shopRemoteId,
                clientUserId = purchase.clientUserId,
                text = "Order recorded: ${purchase.quantity} × ${purchase.productName} " +
                        "(₣%,.0f".format(purchase.total) + ") — receipt ${purchase.receiptNumber.ifBlank { "pending" }}"
            )
        } catch (_: Exception) {
        }
        return true
    }

    private suspend fun systemChatNotice(
        conversationId: String,
        shopRemoteId: String,
        clientUserId: Long,
        text: String
    ) {
        val existingLast = clientChatMessageDao.lastMessage(conversationId)
        if (existingLast != null && existingLast.text == text && existingLast.senderRole == "system") return
        clientChatMessageDao.upsert(
            ClientChatMessage(
                remoteId = "system-" + MessageDigest.getInstance("MD5")
                    .digest("$conversationId|$text".toByteArray())
                    .joinToString("") { "%02x".format(it) },
                conversationId = conversationId,
                shopId = shopRemoteId,
                clientUserId = clientUserId,
                senderRole = "system",
                participantType = "client",
                senderLabel = "Duka",
                text = text,
                timestamp = System.currentTimeMillis(),
                pendingPush = true
            )
        )
    }

    private suspend fun pushOne(purchase: ClientPurchase) {
        if (!SupabaseConfig.IS_CONFIGURED) {
            _syncState.value = SyncState(
                lastError = "Backend not configured — payment cannot be confirmed yet",
                configured = false
            )
            return
        }
        _syncState.value = _syncState.value.copy(inProgress = true, lastError = null)

        // Already paid on the server (e.g. retry after a lost response)?
        val existingRes = client.get(
            table = "client_sales",
            filters = mapOf("id" to "eq.${purchase.remoteId}"),
            limit = 1
        )
        if (existingRes is SupabaseRestClient.Result.Success &&
            existingRes.body.isNotBlank() && existingRes.body != "[]"
        ) {
            val row = client.parseArray(existingRes.body).firstOrNull()
                ?.let { runCatching { it.jsonObject }.getOrNull() }
            val status = row?.str("payment_status").orEmpty()
            if (status.isBlank() || status == "paid") {
                dao.confirmPush(purchase.remoteId)
                mirrorToClientBudget(purchase)
                _syncState.value = SyncState(configured = true)
                realtime.sendBroadcast(RealtimeChannels.shopOrders(purchase.shopRemoteId), "order")
                return
            }
        }

        ensureShopRow(purchase.shopRemoteId, purchase.shopName)

        // 1. Create a server-side payment intent (status pending; total computed by DB).
        val intentPayload = buildJsonObject {
            put("id", purchase.remoteId)
            put("shop_id", purchase.shopRemoteId)
            put("client_user_id", purchase.clientUserId)
            put("product_name", purchase.productName)
            put("category", purchase.category)
            put("unit_price", purchase.unitPrice)
            put("quantity", purchase.quantity)
            put("provider", "mobile_money")
        }
        val intentRes = client.post(
            table = "payment_intents",
            bodyJson = intentPayload.toString(),
            preferReturn = "minimal",
            mergeDuplicates = false
        )
        if (intentRes is SupabaseRestClient.Result.Failure) {
            val duplicate = intentRes.code == 409 ||
                intentRes.message.contains("23505") ||
                intentRes.message.contains("duplicate key")
            if (!duplicate) {
                _syncState.value = SyncState(
                    lastError = "Payment could not start: ${intentRes.message}",
                    configured = true
                )
                return
            }
        }

        // 2. Server-verified confirmation: only this RPC creates the paid order row.
        val confirmPayload = buildJsonObject {
            put("p_intent_id", purchase.remoteId)
            put("p_order_id", purchase.remoteId)
            put("p_provider", "mobile_money")
            put("p_provider_ref", "PAY-" + purchase.remoteId.take(8).uppercase())
        }
        val confirmRes = client.rpc(
            function = "duka_confirm_payment",
            bodyJson = confirmPayload.toString()
        )
        when (confirmRes) {
            is SupabaseRestClient.Result.Success -> {
                val confirmed = client.parseArray(confirmRes.body).firstOrNull()
                if (confirmed != null) {
                    dao.confirmPush(purchase.remoteId)
                    mirrorToClientBudget(purchase)
                    _syncState.value = SyncState(configured = true)
                    realtime.sendBroadcast(RealtimeChannels.shopOrders(purchase.shopRemoteId), "order")
                } else {
                    _syncState.value = SyncState(
                        lastError = "Payment confirmation returned no order — tap Retry",
                        configured = true
                    )
                }
            }
            is SupabaseRestClient.Result.Failure -> {
                _syncState.value = SyncState(
                    lastError = "Payment not confirmed: ${confirmRes.message}",
                    configured = true
                )
            }
        }
    }

    private suspend fun ensureShopRow(shopRemoteId: String, shopName: String) {
        if (shopRemoteId.isBlank()) return
        val existing = client.get("shops", filters = mapOf("id" to "eq.$shopRemoteId"), limit = 1)
        if (existing is SupabaseRestClient.Result.Success && existing.body.isNotBlank() && existing.body != "[]") return
        val payload = buildJsonObject {
            put("id", shopRemoteId)
            put("name", shopName.ifBlank { "Shop" })
            put("category", "Other")
            put("district", "")
        }
        client.post("shops", payload.toString(), preferReturn = "minimal", mergeDuplicates = true)
    }

    private fun purchaseUuid(shopRemoteId: String, clientUserId: Long, timestamp: Long): String {
        val bytes = MessageDigest.getInstance("MD5")
            .digest("duka-purchase-$shopRemoteId-$clientUserId-$timestamp".toByteArray())
        val s = bytes.joinToString("") { "%02x".format(it) }
        return "${s.substring(0, 8)}-${s.substring(8, 12)}-${s.substring(12, 16)}-${s.substring(16, 20)}-${s.substring(20, 32)}"
    }

    private fun stableShopUuid(localBusinessId: Long, createdAt: Long): String =
        com.duka.phase3.sync.SupabaseRequestContext.shopUuidFor(localBusinessId, createdAt)
}
