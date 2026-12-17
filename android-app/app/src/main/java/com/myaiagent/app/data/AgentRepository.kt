package com.myaiagent.app.data

import com.myaiagent.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class AgentRepository {
    private val client = OkHttpClient()
    private val jsonType = "application/json".toMediaType()
    private var accessToken: String? = null

    data class Session(val accessToken: String, val userId: String?)
    data class Task(val id: String, val status: String, val prompt: String)

    suspend fun signIn(email: String, password: String): Result<Session> = withContext(Dispatchers.IO) {
        requestAuth("/auth/v1/token?grant_type=password", JSONObject().put("email", email).put("password", password))
    }

    suspend fun signUp(email: String, password: String): Result<Session> = withContext(Dispatchers.IO) {
        requestAuth("/auth/v1/signup", JSONObject().put("email", email).put("password", password))
    }

    suspend fun sendTwoFactorCode(email: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(BuildConfig.SUPABASE_URL.trimEnd('/') + "/auth/v1/otp")
                .addHeader("apikey", BuildConfig.SUPABASE_KEY).addHeader("Content-Type", "application/json")
                .post(JSONObject().put("email", email).put("create_user", false).toString().toRequestBody(jsonType)).build()
            client.newCall(request).execute().use { response -> if (!response.isSuccessful) error("تعذر إرسال رمز التحقق") }
        }
    }

    suspend fun verifyTwoFactorCode(email: String, code: String): Result<Session> = withContext(Dispatchers.IO) {
        requestAuth("/auth/v1/verify", JSONObject().put("email", email).put("token", code).put("type", "email"))
    }

    private fun requestAuth(path: String, body: JSONObject): Result<Session> {
        if (BuildConfig.SUPABASE_URL.isBlank() || BuildConfig.SUPABASE_KEY.isBlank()) return Result.failure(IllegalStateException("Supabase secrets are not configured"))
        val request = Request.Builder().url(BuildConfig.SUPABASE_URL.trimEnd('/') + path)
            .addHeader("apikey", BuildConfig.SUPABASE_KEY).addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonType)).build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) error(JSONObject(text).optString("msg", "Authentication failed"))
                val obj = JSONObject(text)
                val token = obj.getString("access_token")
                accessToken = token
                Session(token, obj.optJSONObject("user")?.optString("id"))
            }
        }
    }

    suspend fun submitTask(prompt: String, requiresApproval: Boolean): Result<Task> = withContext(Dispatchers.IO) {
        apiPost("/tasks", JSONObject().put("prompt", prompt).put("approval_required", requiresApproval)).map { obj ->
            Task(obj.getString("id"), obj.getString("status"), prompt)
        }
    }

    suspend fun approveTask(taskId: String, approved: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        apiPost("/tasks/$taskId/approval", JSONObject().put("approved", approved)).map { }
    }

    suspend fun emergencyStop(): Result<Unit> = withContext(Dispatchers.IO) { apiPost("/kill-switch", JSONObject()).map { } }

    private fun apiPost(path: String, body: JSONObject): Result<JSONObject> {
        val base = BuildConfig.AGENT_SERVER_URL
        val token = accessToken ?: return Result.failure(IllegalStateException("Not signed in"))
        if (base.isBlank()) return Result.failure(IllegalStateException("Agent server URL is not configured"))
        val request = Request.Builder().url(base.trimEnd('/') + path).addHeader("Authorization", "Bearer $token")
            .addHeader("Content-Type", "application/json").post(body.toString().toRequestBody(jsonType)).build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) error(text.ifBlank { "Agent request failed" })
                if (text.isBlank()) JSONObject() else JSONObject(text)
            }
        }
    }
}
