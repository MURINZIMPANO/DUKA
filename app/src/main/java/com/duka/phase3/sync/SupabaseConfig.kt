package com.duka.phase3.sync

/**
 * Phase 3 — Supabase configuration.
 *
 * Paste your project's URL and anon (public) key here, or better, provide them via
 * `local.properties` / environment at build time. The anon key is safe to embed in a
 * client app ONLY because row-level security (see supabase/migration.sql) restricts
 * what anonymous/authenticated clients can read and write. Never put the service_role
 * key in the app — that key belongs only to the admin web portal's server side.
 */
object SupabaseConfig {
    val URL: String = com.duka.app.BuildConfig.SUPABASE_URL.trim().trimEnd('/')
        .ifBlank { "https://YOUR-PROJECT-ref.supabase.co" }
    val ANON_KEY: String = com.duka.app.BuildConfig.SUPABASE_ANON_KEY.trim()
        .ifBlank { "YOUR-SUPABASE-ANON-KEY" }

    val IS_CONFIGURED: Boolean
        get() = URL.startsWith("https://") && !URL.contains("YOUR-PROJECT") &&
            ANON_KEY.isNotBlank() && !ANON_KEY.contains("YOUR-SUPABASE")

    val restUrl: String get() = "$URL/rest/v1"
    val authUrl: String get() = "$URL/auth/v1"
    val storageBaseUrl: String get() = "$URL/storage/v1"
    val storagePublicUrl: String get() = "$URL/storage/v1/object/public"
    val realtimeUrl: String
        get() = URL.replace("https://", "wss://").replace("http://", "ws://") +
            "/realtime/v1/websocket?apikey=$ANON_KEY&vsn=1.0.0"
}

/**
 * Per-request caller context attached as HTTP headers on every Supabase REST request.
 * Read by Postgres RLS policies via current_setting('request.headers', true).
 * Updated from SessionManager on login/switch/logout.
 */
object SupabaseRequestContext {
    @Volatile var shopUuid: String = ""
    @Volatile var storeLocalId: Long = 0L
    @Volatile var userId: Long = 0L
    @Volatile var role: String = ""
    @Volatile var employeeId: Long = 0L

    fun shopUuidFor(localBusinessId: Long, createdAt: Long): String {
        val bytes = java.security.MessageDigest.getInstance("MD5")
            .digest("duka-shop-$localBusinessId-$createdAt".toByteArray())
        val s = bytes.joinToString("") { "%02x".format(it) }
        return "${s.substring(0, 8)}-${s.substring(8, 12)}-${s.substring(12, 16)}-${s.substring(16, 20)}-${s.substring(20, 32)}"
    }

    fun update(shopUuid: String, storeLocalId: Long, userId: Long, role: String, employeeId: Long) {
        this.shopUuid = shopUuid
        this.storeLocalId = storeLocalId
        this.userId = userId
        this.role = role
        this.employeeId = employeeId
    }

    fun clear() = update("", 0L, 0L, "", 0L)

    fun headers(): Map<String, String> {
        val map = mutableMapOf<String, String>()
        if (shopUuid.isNotBlank()) map["X-Duka-Shop-Id"] = shopUuid
        if (storeLocalId > 0) map["X-Duka-Store-Local-Id"] = storeLocalId.toString()
        if (userId > 0) map["X-Duka-User-Id"] = userId.toString()
        if (role.isNotBlank()) map["X-Duka-Role"] = role
        if (employeeId > 0) map["X-Duka-Employee-Id"] = employeeId.toString()
        return map
    }
}
