package com.crazyebooks.admin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class AuthResult(
    val ok: Boolean,
    val accessToken: String = "",
    val refreshToken: String = "",
    val email: String = "",
    val expiresIn: Long = 3600L,
    val error: String = ""
)

data class PurchaseOrder(
    val purchaseId: String,
    val bookTitle: String,
    val bookId: String,
    val price: Double,
    val customerName: String,
    val whatsapp: String,
    val telegram: String,
    val paymentStatus: String,
    val orderStatus: String,
    val couponCode: String,
    val createdAt: String
)

data class PaymentConfig(
    val activeGateway: String,
    val naviUpiId: String,
    val naviPayeeName: String,
    val source: String = "payment_settings"
)

object SupabaseApi {
    const val SUPABASE_URL = "https://ikrrdcyoeyzwedebgzbn.supabase.co"
    const val SUPABASE_ANON_KEY = "sb_publishable_pTvzDVljJoxdSdJeTh5CKg_jsPfSIMH"
    const val ADMIN_EMAIL = "crazyebooks.official@gmail.com"

    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun signInAdmin(email: String, password: String): AuthResult = withContext(Dispatchers.IO) {
        val normEmail = email.trim().lowercase()
        if (normEmail != ADMIN_EMAIL) {
            return@withContext AuthResult(ok = false, error = "This account is not authorized for Crazy E-Books Admin.")
        }
        try {
            val body = JSONObject().put("email", normEmail).put("password", password).toString()
            val req = Request.Builder()
                .url("$SUPABASE_URL/auth/v1/token?grant_type=password")
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Content-Type", "application/json")
                .post(body.toRequestBody(JSON_TYPE))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val readable = try {
                        val j = JSONObject(raw)
                        j.optString("error_description", j.optString("msg", "")).ifBlank { raw.take(400) }
                    } catch (_: Exception) {
                        raw.take(400).ifBlank { "no response body" }
                    }
                    return@withContext AuthResult(
                        ok = false,
                        error = "Sign-in failed (HTTP ${resp.code}). $readable"
                    )
                }
                val j = JSONObject(raw)
                val userEmail = j.optJSONObject("user")?.optString("email")?.lowercase()?.trim().orEmpty()
                if (userEmail != ADMIN_EMAIL) {
                    return@withContext AuthResult(ok = false, error = "Unauthorized account.")
                }
                AuthResult(
                    ok = true,
                    accessToken = j.getString("access_token"),
                    refreshToken = j.optString("refresh_token", ""),
                    email = userEmail,
                    expiresIn = j.optLong("expires_in", 3600L)
                )
            }
        } catch (e: Exception) {
            AuthResult(
                ok = false,
                error = "Network error while signing in: " + (e.message ?: e.javaClass.simpleName)
            )
        }
    }

    suspend fun ensureFreshToken(store: SessionStore): String? = withContext(Dispatchers.IO) {
        val token = store.accessToken ?: return@withContext null
        if (System.currentTimeMillis() < store.expiresAtMs) return@withContext token
        val refresh = store.refreshToken ?: return@withContext token
        try {
            val body = JSONObject().put("refresh_token", refresh).toString()
            val req = Request.Builder()
                .url("$SUPABASE_URL/auth/v1/token?grant_type=refresh_token")
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Content-Type", "application/json")
                .post(body.toRequestBody(JSON_TYPE))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext token
                val j = JSONObject(resp.body?.string().orEmpty())
                val newTok = j.optString("access_token", "")
                if (newTok.isNotBlank()) {
                    store.saveAuth(
                        newTok,
                        j.optString("refresh_token", refresh),
                        store.email ?: ADMIN_EMAIL,
                        j.optLong("expires_in", 3600L)
                    )
                    return@withContext newTok
                }
            }
        } catch (_: Exception) {
        }
        token
    }

    /**
     * Everything collected so far, from the same purchases table the console already reads.
     * 1.7.1: the project refuses server-side aggregates (PostgREST answers PGRST123 "Use of
     * aggregate functions is not allowed"), so the rows are fetched and added up here.
     */
    suspend fun fetchLifetimeRevenue(accessToken: String): Double? = withContext(Dispatchers.IO) {
        try {
            val url = "$SUPABASE_URL/rest/v1/purchases?select=price&payment_status=eq.Paid&limit=5000"
            val req = Request.Builder()
                .url(url)
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val raw = resp.body?.string().orEmpty()
                val arr = JSONArray(raw)
                if (arr.length() == 0) return@withContext 0.0
                var total = 0.0
                for (i in 0 until arr.length()) {
                    total += arr.optJSONObject(i)?.optDouble("price", 0.0) ?: 0.0
                }
                total
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 1.6.7: keep this phone's FCM token on the server so a push can reach it with the app closed. */
    suspend fun upsertDeviceToken(accessToken: String, token: String, appVersion: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("token", token)
                .put("admin_email", ADMIN_EMAIL)
                .put("platform", "android")
                .put("app_version", appVersion)
                .put("updated_at", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date()))
                .toString()
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/device_tokens?on_conflict=token")
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json")
                .header("Prefer", "resolution=merge-duplicates,return=minimal")
                .post(body.toRequestBody(JSON_TYPE))
                .build()
            client.newCall(req).execute().use { resp -> resp.isSuccessful }
        } catch (_: Throwable) {
            false
        }
    }

    /** 1.7.0: one tiny row per phone saying how the last push-token attempt went. No secrets in it. */
    suspend fun upsertPushDiagnostic(accessToken: String, deviceId: String, appVersion: String, status: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("device_id", deviceId.take(64))
                .put("admin_email", ADMIN_EMAIL)
                .put("app_version", appVersion)
                .put("status", status.take(180))
                .put("updated_at", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date()))
                .toString()
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/push_diagnostics?on_conflict=device_id")
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json")
                .header("Prefer", "resolution=merge-duplicates,return=minimal")
                .post(body.toRequestBody(JSON_TYPE))
                .build()
            client.newCall(req).execute().use { resp -> resp.isSuccessful }
        } catch (_: Throwable) {
            false
        }
    }

    /** 1.8.6: the FamPay / Navi rail lives in payment_settings.active_qr_profile. */
    suspend fun fetchQrProfile(accessToken: String?): String = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/payment_settings?select=active_qr_profile&id=eq.1")
                .header("apikey", SUPABASE_ANON_KEY)
                .apply { if (!accessToken.isNullOrBlank()) header("Authorization", "Bearer $accessToken") }
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext "famapp"
                val arr = JSONArray(resp.body?.string().orEmpty())
                if (arr.length() == 0) return@withContext "famapp"
                arr.optJSONObject(0)?.optString("active_qr_profile", "famapp") ?: "famapp"
            }
        } catch (_: Throwable) { "famapp" }
    }

    suspend fun setQrProfile(accessToken: String, profile: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("active_qr_profile", profile).toString()
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/payment_settings?id=eq.1")
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json")
                .header("Prefer", "return=minimal")
                .patch(body.toRequestBody(JSON_TYPE))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    return@withContext Result.failure(RuntimeException("Switch failed (HTTP ${resp.code}): $err"))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun fetchPurchases(accessToken: String): Result<List<PurchaseOrder>> = withContext(Dispatchers.IO) {
        try {
            val url = "$SUPABASE_URL/rest/v1/purchases?select=purchase_id,book_title,book_id,price,customer_name,whatsapp,telegram,payment_status,order_status,coupon_code,created_at&order=created_at.desc&limit=150"
            val req = Request.Builder()
                .url(url)
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@withContext Result.failure(RuntimeException("Orders HTTP ${resp.code}: $raw"))
                val arr = JSONArray(raw)
                val out = mutableListOf<PurchaseOrder>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out.add(
                        PurchaseOrder(
                            purchaseId = o.optString("purchase_id", ""),
                            bookTitle = o.optString("book_title", "Ebook"),
                            bookId = o.optString("book_id", ""),
                            price = o.optDouble("price", 0.0),
                            customerName = o.optString("customer_name", "Customer"),
                            whatsapp = o.optString("whatsapp", "").takeIf { it != "null" }.orEmpty(),
                            telegram = o.optString("telegram", "").takeIf { it != "null" }.orEmpty(),
                            paymentStatus = o.optString("payment_status", "Pending"),
                            orderStatus = o.optString("order_status", "Pending"),
                            couponCode = o.optString("coupon_code", "").takeIf { it != "null" }.orEmpty(),
                            createdAt = o.optString("created_at", "")
                        )
                    )
                }
                Result.success(out)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateOrderStatus(
        accessToken: String,
        purchaseId: String,
        paymentStatus: String,
        orderStatus: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val encId = URLEncoder.encode(purchaseId, "UTF-8")
            val body = JSONObject()
                .put("payment_status", paymentStatus)
                .put("order_status", orderStatus)
                .toString()
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/purchases?purchase_id=eq.$encId")
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json")
                .header("Prefer", "return=minimal")
                .patch(body.toRequestBody(JSON_TYPE))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    return@withContext Result.failure(RuntimeException("Update failed (HTTP ${resp.code}): $err"))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Delete one order for good. The row in purchases is removed; the item rows are removed too
     * when the table links them by parent_id. A failure to clean the item rows is ignored on
     * purpose - the order itself is what the console shows, and a half-deleted order is worse.
     */
    suspend fun deleteOrder(accessToken: String, purchaseId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val encId = URLEncoder.encode(purchaseId, "UTF-8")
            try {
                val items = Request.Builder()
                    .url("$SUPABASE_URL/rest/v1/purchase_items?parent_id=eq.$encId")
                    .header("apikey", SUPABASE_ANON_KEY)
                    .header("Authorization", "Bearer $accessToken")
                    .header("Prefer", "return=minimal")
                    .delete()
                    .build()
                client.newCall(items).execute().close()
            } catch (_: Exception) { }
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/purchases?purchase_id=eq.$encId")
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $accessToken")
                .header("Prefer", "return=minimal")
                .delete()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    return@withContext Result.failure(RuntimeException("Delete failed (HTTP ${resp.code}): $err"))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchPaymentConfig(accessToken: String?): PaymentConfig = withContext(Dispatchers.IO) {
        // Primary: dedicated payment_settings table
        try {
            val reqBuilder = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/payment_settings?id=eq.1&select=active_gateway,famapp_upi_id,famapp_payee_name")
                .header("apikey", SUPABASE_ANON_KEY)
                .get()
            if (!accessToken.isNullOrBlank()) reqBuilder.header("Authorization", "Bearer $accessToken")
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val arr = JSONArray(resp.body?.string().orEmpty())
                    if (arr.length() > 0) {
                        val o = arr.getJSONObject(0)
                        val gw = "fampay"
                        return@withContext PaymentConfig(
                            activeGateway = gw,
                            naviUpiId = o.optString("famapp_upi_id", "8887514125@fam"),
                            naviPayeeName = o.optString("famapp_payee_name", "Crazy E-Book"),
                            source = "payment_settings"
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }

        // Fallback: storefront_public.data.activePaymentGateway
        try {
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/storefront_public?id=eq.1&select=data")
                .header("apikey", SUPABASE_ANON_KEY)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val arr = JSONArray(resp.body?.string().orEmpty())
                    if (arr.length() > 0) {
                        val d = arr.getJSONObject(0).optJSONObject("data")
                        val gw = "fampay"
                        return@withContext PaymentConfig(
                            activeGateway = gw,
                            naviUpiId = d?.optString("upiId", "8887514125@fam") ?: "8887514125@fam",
                            naviPayeeName = "Akash",
                            source = "storefront_public"
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }

        PaymentConfig("fampay", "8887514125@fam", "Crazy E-Book", "default")
    }

    suspend fun setActiveGateway(
        accessToken: String,
        gateway: String,
        naviUpiId: String = "8887514125@fam",
        naviPayeeName: String = "Crazy E-Book"
    ): Result<String> = withContext(Dispatchers.IO) {
        val target = "fampay"
        // 1) Update dedicated payment_settings table (row id=1 pre-seeded with least-privilege UPDATE RLS)
        try {
            val isoNow = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }.format(java.util.Date())
            val body = JSONObject()
                .put("active_gateway", target)
                .put("famapp_upi_id", naviUpiId)
                .put("famapp_payee_name", naviPayeeName)
                .put("updated_at", isoNow)
                .toString()
            val req = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/payment_settings?id=eq.1")
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $accessToken")
                .header("Content-Type", "application/json")
                .header("Prefer", "return=minimal")
                .patch(body.toRequestBody(JSON_TYPE))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) return@withContext Result.success("payment_settings")
            }
        } catch (_: Exception) {
        }

        // 2) Fallback: update activePaymentGateway inside storefront_public.data
        try {
            val getReq = Request.Builder()
                .url("$SUPABASE_URL/rest/v1/storefront_public?id=eq.1&select=data")
                .header("apikey", SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            client.newCall(getReq).execute().use { getResp ->
                if (!getResp.isSuccessful) {
                    return@withContext Result.failure(RuntimeException("Run 20261227_payment_settings.sql in Supabase SQL Editor first."))
                }
                val arr = JSONArray(getResp.body?.string().orEmpty())
                if (arr.length() == 0) {
                    return@withContext Result.failure(RuntimeException("storefront_public row missing."))
                }
                val dataObj = arr.getJSONObject(0).getJSONObject("data")
                dataObj.put("activePaymentGateway", target)
                val patchBody = JSONObject().put("data", dataObj).toString()
                val patchReq = Request.Builder()
                    .url("$SUPABASE_URL/rest/v1/storefront_public?id=eq.1")
                    .header("apikey", SUPABASE_ANON_KEY)
                    .header("Authorization", "Bearer $accessToken")
                    .header("Content-Type", "application/json")
                    .header("Prefer", "return=minimal")
                    .patch(patchBody.toRequestBody(JSON_TYPE))
                    .build()
                client.newCall(patchReq).execute().use { pResp ->
                    if (!pResp.isSuccessful) {
                        return@withContext Result.failure(RuntimeException("Switch failed (HTTP ${pResp.code})."))
                    }
                    return@withContext Result.success("storefront_public")
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
