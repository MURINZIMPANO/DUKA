package com.duka.phase3.sync

import android.content.Context
import com.duka.app.data.local.dao.BusinessDao
import com.duka.app.data.local.dao.ProductDao
import com.duka.app.data.local.dao.UserDao
import com.duka.app.data.local.entity.Business
import com.duka.app.data.local.entity.Product
import com.duka.app.data.session.SessionManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pushes public shop profile + catalog changes (name, price, category, image, stock) to Supabase.
 * Local-first and non-blocking: network work runs on IO coroutines and never blocks Room writes.
 */
@Singleton
class ProductCatalogSync @Inject constructor(
    private val client: SupabaseRestClient,
    private val businessDao: BusinessDao,
    private val productDao: ProductDao,
    private val sessionManager: SessionManager,
    private val userDao: UserDao,
    @ApplicationContext private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val uploadedImageUrls = ConcurrentHashMap<String, String>()

    companion object {
        fun stableShopUuid(localBusinessId: Long, createdAt: Long): String {
            val bytes = java.security.MessageDigest.getInstance("MD5")
                .digest("duka-shop-$localBusinessId-$createdAt".toByteArray())
            val s = bytes.joinToString("") { "%02x".format(it) }
            return "${s.substring(0, 8)}-${s.substring(8, 12)}-${s.substring(12, 16)}-${s.substring(16, 20)}-${s.substring(20, 32)}"
        }

        fun isoUtc(epochMillis: Long): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(epochMillis))

        fun shopUuidForBusiness(b: Business): String = stableShopUuid(b.id, b.createdAt)
    }

    fun pushProductAsync(product: Product) {
        scope.launch {
            try {
                if (!SupabaseConfig.IS_CONFIGURED || product.isDeleted) return@launch
                val business = businessDao.getById(product.businessId) ?: return@launch
                upsertShopProfile(business)
                upsertCatalogRow(shopUuidForBusiness(business), product)
            } catch (_: Exception) {
            }
        }
    }

    fun deleteProductAsync(product: Product) {
        scope.launch {
            try {
                if (!SupabaseConfig.IS_CONFIGURED) return@launch
                val business = businessDao.getById(product.businessId) ?: return@launch
                deleteCatalogRow(shopUuidForBusiness(business), product.name)
            } catch (_: Exception) {
            }
        }
    }

    suspend fun pushMottoAsync(businessId: Long) {
        if (!SupabaseConfig.IS_CONFIGURED) return
        val business = businessDao.getById(businessId) ?: return
        upsertShopProfile(business)
    }

    suspend fun pushShopProfileAndCatalog(business: Business): String? = mutex.withLock {
        if (!SupabaseConfig.IS_CONFIGURED) return null
        upsertShopProfile(business)?.let { return it }
        val products = productDao.getAllActiveByBusiness(business.id)
        val shopId = shopUuidForBusiness(business)
        if (products.isEmpty()) return null
        val catalog = products.map { p ->
            buildJsonObject {
                put("shop_id", shopId)
                put("name", p.name)
                put("price", p.price)
                put("category", p.category)
            }
        }
        val res = client.post(
            table = "shop_products",
            bodyJson = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(JsonObject.serializer()), catalog),
            preferReturn = "minimal",
            onConflict = "shop_id,name",
            mergeDuplicates = true
        )
        if (res is SupabaseRestClient.Result.Failure) return "Catalog not yet synced: ${res.message}"

        // Best-effort rich fields (image_url, stock_quantity) from migration-phase5.sql.
        for (p in products) {
            upsertCatalogRowRichOnly(shopId, p)
        }
        return null
    }

    suspend fun deleteCatalogRow(shopId: String, productName: String): Boolean {
        if (!SupabaseConfig.IS_CONFIGURED) return false
        val res = client.delete(
            table = "shop_products",
            filters = mapOf("shop_id" to "eq.$shopId", "name" to "eq.$productName")
        )
        return res is SupabaseRestClient.Result.Success
    }

    private fun launchPush(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun upsertShopProfile(business: Business): String? {
        val products = productDao.getAllActiveByBusiness(business.id)
        val avgPrice = if (products.isEmpty()) 0.0 else products.sumOf { it.price } / products.size
        val shopId = shopUuidForBusiness(business)
        val ownerUser = userDao.getOwnerByBusiness(business.id)
        val ownerPhone = ownerUser?.phoneOrEmail.orEmpty()

        val fullPayload = buildJsonObject {
            put("id", shopId)
            put("name", business.name)
            put("category", business.type)
            put("district", business.district)
            put("avg_price", avgPrice)
            put("product_count", products.size)
            put("registered_at", isoUtc(business.createdAt))
            put("registered_at_millis", business.createdAt)
            put("motto", business.motto)
            if (ownerUser != null) put("owner_user_id", ownerUser.id)
            if (ownerPhone.isNotBlank()) put("phone", ownerPhone)
        }
        val shopRes = client.post(
            table = "shops",
            bodyJson = json.encodeToString(JsonObject.serializer(), fullPayload),
            preferReturn = "minimal",
            mergeDuplicates = true
        )
        if (shopRes is SupabaseRestClient.Result.Success) return null
        val failure = shopRes as SupabaseRestClient.Result.Failure
        if (SupabaseRestClient.isMissingColumnError(failure.message)) {
            val minimal = JsonObject(fullPayload.filterKeys { it !in setOf("motto", "cover_url", "owner_user_id", "phone") })
            val retry = client.post(
                table = "shops",
                bodyJson = json.encodeToString(JsonObject.serializer(), minimal),
                preferReturn = "minimal",
                mergeDuplicates = true
            )
            return (retry as? SupabaseRestClient.Result.Failure)?.let { "Profile not yet synced: ${it.message}" }
        }
        return "Profile not yet synced: ${failure.message}"
    }

    suspend fun pushCatalogItem(shopId: String, product: Product) {
        if (!SupabaseConfig.IS_CONFIGURED || product.isDeleted) return
        try {
            upsertCatalogRow(shopId, product)
        } catch (_: Exception) {
        }
    }

    suspend fun uploadProductImageForRemote(shopId: String, imageUri: String, key: String): String {
        if (!SupabaseConfig.IS_CONFIGURED || imageUri.isBlank()) return ""
        if (imageUri.startsWith("http://") || imageUri.startsWith("https://")) return imageUri
        uploadedImageUrls[imageUri]?.let { return it }
        val file = File(imageUri)
        if (!file.exists() || !file.canRead()) return ""
        val ext = imageUri.substringAfterLast('.', "jpg").lowercase()
        val objectPath = "$shopId/products/${key.replace(Regex("[^A-Za-z0-9_-]"), "_")}.$ext"
        val res = client.uploadToStorage(
            bucket = "shop_media",
            objectPath = objectPath,
            bytes = file.readBytes(),
            contentType = SupabaseRestClient.mimeForFileName("img.$ext"),
            upsert = true
        )
        val url = (res as? SupabaseRestClient.Result.Success)?.body ?: return ""
        uploadedImageUrls[imageUri] = url
        return url
    }

    private suspend fun upsertCatalogRow(shopId: String, product: Product) {
        val imageUrl = resolveProductImageUrl(shopId, product)
        val rich = buildJsonObject {
            put("shop_id", shopId)
            put("name", product.name)
            put("price", product.price)
            put("category", product.category)
            put("image_url", imageUrl)
            put("stock_quantity", product.stockQuantity)
        }
        val res = client.post(
            table = "shop_products",
            bodyJson = json.encodeToString(JsonObject.serializer(), rich),
            preferReturn = "minimal",
            onConflict = "shop_id,name",
            mergeDuplicates = true
        )
        if (res is SupabaseRestClient.Result.Failure && SupabaseRestClient.isMissingColumnError(res.message)) {
            upsertCatalogMinimal(shopId, product)
        }
    }

    private suspend fun upsertCatalogRowRichOnly(shopId: String, product: Product) {
        if (product.imageUri.isBlank()) return
        upsertCatalogRow(shopId, product)
    }

    private suspend fun upsertCatalogMinimal(shopId: String, product: Product) {
        val minimal = buildJsonObject {
            put("shop_id", shopId)
            put("name", product.name)
            put("price", product.price)
            put("category", product.category)
        }
        client.post(
            table = "shop_products",
            bodyJson = json.encodeToString(JsonObject.serializer(), minimal),
            preferReturn = "minimal",
            onConflict = "shop_id,name",
            mergeDuplicates = true
        )
    }

    private suspend fun resolveProductImageUrl(shopId: String, product: Product): String {
        return uploadProductImageForRemote(shopId, product.imageUri, "${product.id}-$shopId")
    }
}
