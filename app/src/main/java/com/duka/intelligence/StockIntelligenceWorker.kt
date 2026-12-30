package com.duka.intelligence

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.duka.app.MainActivity
import com.duka.app.data.local.dao.BusinessDao
import com.duka.app.data.local.dao.ProductAlertDao
import com.duka.app.data.local.dao.ProductDao
import com.duka.app.data.local.dao.SaleDao
import com.duka.app.data.local.entity.AppNotification
import com.duka.app.data.local.entity.Product
import com.duka.app.data.repository.AppNotificationRepository
import com.duka.app.data.session.SessionManager
import com.duka.notifications.NotificationPreferences
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first

@HiltWorker
class StockIntelligenceWorker @AssistedInject constructor(
    @Assisted private val context: Context,
    @Assisted workerParams: WorkerParameters,
    private val productDao: ProductDao,
    private val saleDao: SaleDao,
    private val businessDao: BusinessDao,
    private val productAlertDao: ProductAlertDao,
    private val sessionManager: SessionManager,
    private val notificationPreferences: NotificationPreferences,
    private val appNotificationRepository: AppNotificationRepository
) : CoroutineWorker(context, workerParams) {

    companion object {
        const val WORK_NAME = "stock_intelligence_daily"
        const val CHANNEL_ID = "duka_stock_alerts"
        const val CHANNEL_NAME = "Stock Alerts"
    }

    override suspend fun doWork(): Result {
        return try {
            val businessId = sessionManager.getBusinessId()
            val role = sessionManager.getRole()
            if (businessId <= 0L || role !in setOf("owner", "employee")) return Result.success()
            val business = businessDao.getById(businessId) ?: return Result.success()
            val products = productDao.getAllActiveByBusiness(business.id)
            val sales = saleDao.getAllByBusiness(business.id)

            val alerts = ProductIntelligence.generateAllAlerts(products, sales, business.id)
            val ownerUserId = sessionManager.getCurrentUser()?.id ?: 0L

            for (alert in alerts) {
                val existingForProduct = productAlertDao.getUnreadByProduct(business.id, alert.productId).first()
                val alreadyHasSameType = existingForProduct.any { it.type == alert.type }
                if (!alreadyHasSameType) {
                    productAlertDao.insert(alert)
                }

                if (ownerUserId > 0L) {
                    val prefOk = when (alert.type) {
                        "slow_mover" -> sessionManager.getSlowMoverAlerts()
                        else -> sessionManager.getStockAlerts()
                    }
                    if (prefOk) {
                        val product = products.find { it.id == alert.productId }
                        val title = when {
                            product != null && product.stockQuantity <= 0 -> "Out of stock: ${product.name}"
                            alert.type == "low_stock" -> "Low stock alert"
                            alert.type == "slow_mover" -> "Slow mover alert"
                            else -> alert.type.replace("_", " ").replaceFirstChar { it.uppercase() }
                        }
                        appNotificationRepository.createDeduplicated(
                            AppNotification(
                                userId = ownerUserId,
                                businessId = business.id,
                                type = if (alert.type == "restock_suggestion") "restock" else alert.type,
                                title = title,
                                body = alert.message,
                                actionRoute = "edit_product/${alert.productId}",
                                createdAt = System.currentTimeMillis()
                            )
                        )
                    }
                }
            }

            if (notificationPreferences.shouldNotify("low_stock") && canPostNotifications()) {
                ensureNotificationChannel()
                val notifPrefsEnabled = sessionManager.getStockAlerts()
                if (notifPrefsEnabled) {
                    for (alert in alerts.filter { it.severity == "critical" }) {
                        val product = products.find { it.id == alert.productId }
                        if (product != null) {
                            postCriticalNotification(product)
                        }
                    }
                }
            }

            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when products run low or out of stock"
            }
            val notificationManager = context.getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun postCriticalNotification(product: Product) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("deep_link", "edit_product/${product.id}")
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            product.id.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val text = if (product.stockQuantity <= 0) {
            "${product.name} is out of stock — restock now"
        } else {
            "${product.name} is low on stock (${product.stockQuantity} left)"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Stock Alert")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(product.id.toInt(), notification)
        } catch (_: SecurityException) {
        }
    }
}
