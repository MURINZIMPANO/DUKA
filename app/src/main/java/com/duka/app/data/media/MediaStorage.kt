package com.duka.app.data.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.duka.app.data.local.dao.BusinessDao
import com.duka.app.data.session.SessionManager
import com.duka.phase3.sync.ProductCatalogSync
import com.duka.phase3.sync.SupabaseConfig
import com.duka.phase3.sync.SupabaseRestClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaStorage @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: SupabaseRestClient,
    private val businessDao: BusinessDao,
    private val sessionManager: SessionManager
) {
    data class StoredMedia(
        val localPath: String,
        val displayName: String,
        val mimeType: String,
        val isImage: Boolean
    )

    fun isImageMime(mime: String): Boolean = mime.startsWith("image/")

    suspend fun persistFromUri(uri: Uri, subDir: String = "uploads"): StoredMedia? =
        withContext(Dispatchers.IO) {
            try {
                val resolver = context.contentResolver
                var name = "file_${System.currentTimeMillis()}"
                var mime = resolver.getType(uri) ?: ""
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx)?.let { if (it.isNotBlank()) name = it }
                    }
                }
                if (mime.isBlank()) mime = SupabaseRestClient.mimeForFileName(name)
                val ext = when {
                    "." in name -> name.substringAfterLast('.').lowercase().take(8)
                    mime == "image/jpeg" -> "jpg"
                    mime.startsWith("image/") -> mime.removePrefix("image/")
                    else -> "bin"
                }
                val cleanExt = ext.ifBlank { "bin" }.replace(Regex("[^a-z0-9]"), "")
                val dir = File(context.filesDir, subDir).apply { mkdirs() }
                val outFile = File(dir, "${UUID.randomUUID()}.$cleanExt")
                resolver.openInputStream(uri)?.use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                } ?: return@withContext null
                if (outFile.length() == 0L) {
                    outFile.delete()
                    return@withContext null
                }
                if (mime == "application/octet-stream") mime = SupabaseRestClient.mimeForFileName(name)
                StoredMedia(
                    localPath = outFile.absolutePath,
                    displayName = name,
                    mimeType = mime,
                    isImage = mime.startsWith("image/") || name.substringAfterLast('.', "").lowercase() in listOf("jpg", "jpeg", "png", "webp", "gif")
                )
            } catch (_: Exception) {
                null
            }
        }

    fun createCameraOutputFile(subDir: String = "camera"): File {
        val dir = File(context.filesDir, subDir).apply { mkdirs() }
        return File(dir, "IMG_${System.currentTimeMillis()}.jpg")
    }

    fun mimeForPath(path: String): String {
        if (path.startsWith("http")) return "image/jpeg"
        val name = path.substringAfterLast('/')
        return SupabaseRestClient.mimeForFileName(name)
    }

    /**
     * Uploads a local file to Supabase Storage `shop_media` under `<shopUuid>/<folder>/<name>`.
     * Returns the public URL on success, or null (caller keeps local path offline).
     */
    suspend fun uploadShopMedia(localPath: String, folder: String = "chat"): String? {
        val business = sessionManager.getBusinessId().let { bid ->
            if (bid > 0) businessDao.getById(bid) else null
        } ?: return null
        return uploadShopMediaTo(
            ProductCatalogSync.stableShopUuid(business.id, business.createdAt),
            localPath,
            folder
        )
    }

    /** Explicit shop-UUID variant so clients can upload into a shop they don't own locally. */
    suspend fun uploadShopMediaTo(shopUuid: String, localPath: String, folder: String = "chat"): String? =
        withContext(Dispatchers.IO) {
            if (!SupabaseConfig.IS_CONFIGURED || localPath.startsWith("http") || shopUuid.isBlank()) return@withContext null
            val file = File(localPath)
            if (!file.exists() || !file.canRead()) return@withContext null
            val objectPath = "$shopUuid/$folder/${UUID.randomUUID()}_${file.name}"
            val res = client.uploadToStorage(
                bucket = "shop_media",
                objectPath = objectPath,
                bytes = file.readBytes(),
                contentType = mimeForPath(localPath),
                upsert = true
            )
            (res as? SupabaseRestClient.Result.Success)?.body
        }
}
