package com.duka.app.data.repository

import com.duka.app.data.local.dao.ProductDao
import com.duka.app.data.local.entity.Product
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProductRepository @Inject constructor(
    private val productDao: ProductDao,
    private val catalogSync: com.duka.phase3.sync.ProductCatalogSync
) {
    suspend fun addProduct(product: Product): Long {
        val id = productDao.insert(product)
        val saved = product.copy(id = id)
        catalogSync.pushProductAsync(saved)
        return id
    }

    fun getProductsByBusiness(businessId: Long): Flow<List<Product>> =
        productDao.getProductsByBusiness(businessId)

    fun getRecentProducts(businessId: Long): Flow<List<Product>> =
        productDao.getRecentProducts(businessId)

    fun searchProducts(businessId: Long, query: String): Flow<List<Product>> =
        productDao.searchProducts(businessId, query)

    suspend fun decrementStock(productId: Long): Boolean {
        val ok = productDao.decrementStock(productId) > 0
        if (ok) productDao.getProductById(productId)?.let { catalogSync?.pushProductAsync(it) }
        return ok
    }

    suspend fun decrementStockBy(productId: Long, amount: Int): Boolean {
        val ok = productDao.decrementStockBy(productId, amount) > 0
        if (ok) productDao.getProductById(productId)?.let { catalogSync?.pushProductAsync(it) }
        return ok
    }

    suspend fun incrementStock(productId: Long, amount: Int) {
        productDao.incrementStock(productId, amount)
        productDao.getProductById(productId)?.let { catalogSync?.pushProductAsync(it) }
    }

    suspend fun getProductById(id: Long): Product? = productDao.getProductById(id)

    suspend fun getProductsByIds(ids: List<Long>): List<Product> = productDao.getProductsByIds(ids)

    fun getCategoriesByBusiness(businessId: Long): Flow<List<String>> =
        productDao.getCategoriesByBusiness(businessId)

    // V5: Product edit and delete
    suspend fun updateProduct(product: Product) {
        productDao.update(product)
        catalogSync.pushProductAsync(product)
    }

    suspend fun updateImageUri(productId: Long, imageUri: String) {
        productDao.updateImageUri(productId, imageUri)
        productDao.getProductById(productId)?.let { catalogSync?.pushProductAsync(it) }
    }

    suspend fun softDelete(productId: Long) {
        val existing = productDao.getProductById(productId)
        productDao.softDelete(productId)
        if (existing != null) catalogSync.deleteProductAsync(existing)
    }

    suspend fun getAllActiveByBusiness(businessId: Long): List<Product> =
        productDao.getAllActiveByBusiness(businessId)
}
