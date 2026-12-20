package com.metrolist.android.friends

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.metrolist.android.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class FriendsTrack(val title: String, val artist: String)

@Serializable
data class FriendsProfile(
    val id: String,
    val name: String,
    val online: Boolean,
    val track: FriendsTrack?,
    val wrappedVisible: Boolean,
    val avatarRevision: String? = null,
    val wrappedSaved: Boolean = false,
    val liveTrackVisible: Boolean? = null,
)

@Serializable
data class FriendsRoomInvite(
    val id: String,
    val from: FriendsProfile,
    val roomCode: String,
    val serverUrl: String,
    val expiresAt: String,
)

@Serializable
data class FriendsOverview(
    val me: FriendsProfile?,
    val friends: List<FriendsProfile>,
    val incoming: List<FriendsProfile>,
    val outgoing: List<FriendsProfile>,
    val roomInvites: List<FriendsRoomInvite>,
)

@Serializable
data class FriendsWrapped(
    val year: Int,
    val minutes: Long,
    val artists: List<String>,
    val tracks: List<String>,
)

@Serializable
internal data class FriendsAccess(val state: String)

@Serializable
private data class FriendsSession(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Long,
    val user: SessionUser,
    @SerialName("expires_at") val expiresAt: Long = 0,
)

@Serializable
private data class SessionUser(val id: String)

internal class FriendsFailure(val reason: String, val status: Int = 0) : IOException(reason)

internal val friendsJson = Json { ignoreUnknownKeys = true }

internal enum class FriendsIntervals(val overviewMs: Long, val presenceMs: Long) {
    LIVE(10_000, 20_000),
    BALANCED(20_000, 30_000),
    SAVER(30_000, 40_000),
}

internal class FriendsApi private constructor(context: Context) {
    private val authLock = Mutex()
    private val vault = FriendsSessionVault(context)
    private val deviceId by lazy {
        val installation = AtomicFile(File(context.noBackupFilesDir, "friends-installation"))
        runCatching { UUID.fromString(installation.readFully().decodeToString()).toString() }.getOrNull()
            ?: UUID.randomUUID().toString().also { id ->
                val stream = installation.startWrite()
                try {
                    stream.write(id.encodeToByteArray())
                    installation.finishWrite(stream)
                } catch (failure: IOException) {
                    installation.failWrite(stream)
                    throw failure
                }
            }
    }
    private var session: FriendsSession? = null
    private var restored = false
    private val _account = MutableStateFlow<String?>(null)
    val account = _account.asStateFlow()
    @Volatile var intervals = FriendsIntervals.LIVE
        private set
    private val endpoint = BuildConfig.FRIENDS_SUPABASE_URL.trimEnd('/')
    val configured = endpoint.startsWith("https://") && BuildConfig.FRIENDS_SUPABASE_KEY.isNotBlank() &&
        BuildConfig.FRIENDS_GOOGLE_CLIENT_ID.isNotBlank() && BuildConfig.FRIENDS_LINK_HOST.isNotBlank()

    suspend fun restore() {
        withContext(Dispatchers.IO) {
            authLock.withLock {
                if (!restored && configured) {
                    restored = true
                    updateSession(vault.load(), persist = false)
                }
            }
        }
    }

    suspend fun signIn(context: Context) {
        val nonce = UUID.randomUUID().toString() + UUID.randomUUID()
        val digest =
            MessageDigest.getInstance("SHA-256").digest(nonce.toByteArray())
                .joinToString("") { "%02x".format(it) }
        val option = GetSignInWithGoogleOption.Builder(BuildConfig.FRIENDS_GOOGLE_CLIENT_ID).setNonce(digest).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val entry = CredentialManager.create(context).getCredential(context, request).credential
        if (entry !is CustomCredential || entry.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            throw FriendsFailure("login_failed")
        }
        val token = GoogleIdTokenCredential.createFrom(entry.data).idToken
        withContext(Dispatchers.IO) {
            authLock.withLock {
                val value = exchange("id_token", buildJsonObject {
                    put("provider", "google")
                    put("id_token", token)
                    put("nonce", nonce)
                })
                restored = true
                updateSession(value)
            }
        }
    }

    suspend fun signOut() {
        withContext(Dispatchers.IO) {
            authLock.withLock { updateSession(null) }
        }
    }

    suspend fun action(action: String, payload: JsonObject = buildJsonObject {}, asAccount: String? = account.value): JsonElement =
        withContext(Dispatchers.IO) {
            val token = authLock.withLock { getSession(asAccount).accessToken }
            val body = buildJsonObject {
                put("action", action)
                put("payload", if (action == "presence") JsonObject(payload + ("deviceId" to JsonPrimitive(deviceId))) else payload)
            }
            val path = "/rest/v1/rpc/friends_action"
            try {
                runInterruptible { post(path, body, token) }.also(::readIntervals)
            } catch (failure: FriendsFailure) {
                if (failure.status != 401) throw failure
                val refreshed = authLock.withLock {
                    getSession(asAccount, rejectedToken = token).accessToken
                }
                runInterruptible { post(path, body, refreshed) }.also(::readIntervals)
            }
        }

    private fun readIntervals(response: JsonElement) {
        when ((response as? JsonObject)?.get("policy")?.jsonPrimitive?.contentOrNull) {
            "live" -> intervals = FriendsIntervals.LIVE
            "balanced" -> intervals = FriendsIntervals.BALANCED
            "saver" -> intervals = FriendsIntervals.SAVER
        }
    }

    private fun getSession(asAccount: String?, rejectedToken: String? = null): FriendsSession {
        val active = session?.takeIf { it.user.id == asAccount } ?: throw FriendsFailure("login_required")
        if (active.accessToken != rejectedToken && active.expiresAt > (System.currentTimeMillis() / 1000 + 45)) return active
        val renewed = try {
            exchange("refresh_token", buildJsonObject { put("refresh_token", active.refreshToken) })
        } catch (failure: FriendsFailure) {
            if (failure.status in setOf(400, 401, 403)) updateSession(null)
            throw failure
        }
        updateSession(renewed)
        return renewed
    }

    private fun exchange(grantType: String, body: JsonObject): FriendsSession {
        val result = friendsJson.decodeFromJsonElement(
            FriendsSession.serializer(),
            post("/auth/v1/token?grant_type=$grantType", body),
        )
        return result.copy(expiresAt = result.expiresAt.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000 + result.expiresIn))
    }

    private fun updateSession(value: FriendsSession?, persist: Boolean = true) {
        if (persist) vault.save(value)
        session = value
        _account.value = value?.user?.id
    }

    private fun post(path: String, body: JsonObject, token: String? = null): JsonElement {
        val request = Request.Builder()
            .url(endpoint + path)
            .header("apikey", BuildConfig.FRIENDS_SUPABASE_KEY)
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return http.newCall(request).execute().use { response ->
            val raw = response.body.string()
            if (response.isSuccessful) return@use if (raw.isBlank()) JsonNull else friendsJson.parseToJsonElement(raw)
            val error = runCatching { friendsJson.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            val code = error?.get("message")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.matches(Regex("[a-z_]{3,48}")) }
                ?: "friends_request_failed"
            throw FriendsFailure(code, response.code)
        }
    }

    companion object {
        private val http = OkHttpClient.Builder()
            .followRedirects(false)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
        @Volatile private var instance: FriendsApi? = null

        fun get(context: Context): FriendsApi = instance ?: synchronized(this) {
            instance ?: FriendsApi(context.applicationContext).also { instance = it }
        }
    }
}

private class FriendsSessionVault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "friends-session"))

    fun load(): FriendsSession? = runCatching {
        val stored = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, stored.copyOfRange(0, 12)))
        friendsJson.decodeFromString(FriendsSession.serializer(), cipher.doFinal(stored, 12, stored.size - 12).decodeToString())
    }.getOrNull()

    fun save(session: FriendsSession?) {
        if (session == null) {
            file.delete()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.iv + cipher.doFinal(friendsJson.encodeToString(FriendsSession.serializer(), session).encodeToByteArray())
        val stream = file.startWrite()
        try {
            stream.write(data)
            file.finishWrite(stream)
        } catch (failure: IOException) {
            file.failWrite(stream)
            throw failure
        }
    }

    private fun key(): SecretKey {
        val alias = "weboss_friends_session"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build(),
                )
            }.generateKey()
    }
}
