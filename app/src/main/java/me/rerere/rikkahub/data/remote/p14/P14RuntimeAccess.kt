package me.rerere.rikkahub.data.remote.p14

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.SettingsStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.uuid.Uuid

private val personalConnectMutex = Mutex()
internal const val P14_PERSONAL_SERVER = "https://tovps.tail813e11.ts.net:28443"
internal const val P14_DEVICE_CREDENTIAL_MARKER_PREFIX = "p14-device://"
internal fun p14DeviceCredentialMarker(providerId: String) = P14_DEVICE_CREDENTIAL_MARKER_PREFIX + providerId
internal fun p14DeviceCredentialProviderId(value: String): String? =
    value.takeIf { it.startsWith(P14_DEVICE_CREDENTIAL_MARKER_PREFIX) }?.removePrefix(P14_DEVICE_CREDENTIAL_MARKER_PREFIX)?.takeIf { it.isNotBlank() }

internal data class P14RuntimeConnection(val baseUrl: String, val bearerToken: String, val providerId: String)

internal class P14RuntimeCredentialStore(context: Context) {
    private val prefs = context.getSharedPreferences("p14-rikkahub-runtime", Context.MODE_PRIVATE)
    fun deviceId(): String = prefs.getString("device_id", null) ?: Uuid.random().toString().also {
        prefs.edit().putString("device_id", it).apply()
    }
    fun canAdoptDeviceId(): Boolean = prefs.all.keys.none { it.endsWith("_token") }
    fun adoptDeviceId(deviceId: String) {
        require(canAdoptDeviceId()) { "P14 device identity already has stored credentials" }
        prefs.edit().putString("device_id", deviceId).apply()
    }
    fun markActive(providerId:String, baseUrl:String) {
        // Pairing/restoration must survive a process restart before reporting success.
        // commit also flushes any preceding encrypted credential save in this prefs file.
        check(prefs.edit().putString("active_provider",providerId)
            .putString("active_base",baseUrl.trimEnd('/')).commit()) { "P14 active connection could not be persisted" }
    }
    fun activeConnection():P14RuntimeConnection? {
        val pid=prefs.getString("active_provider",null)?:return null
        val base=prefs.getString("active_base",null)?:return null
        val token=load(pid,base)?:return null
        return P14RuntimeConnection(base,token,pid)
    }
    fun load(providerId: String, baseUrl: String): String? {
        val iv = prefs.getString("${providerId}_iv", null) ?: return null
        val data = prefs.getString("${providerId}_token", null) ?: return null
        if (prefs.getString("${providerId}_base", null) != baseUrl.trimEnd('/')) return null
        return runCatching {
            val cipher=Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)).toString(Charsets.UTF_8)
        }.getOrNull()
    }
    fun loadForRequest(providerId: String, requestUrl: String): String? {
        val base = prefs.getString("${providerId}_base", null) ?: return null
        if (!requestUrl.startsWith(base)) return null
        return load(providerId, base)
    }
    fun save(providerId: String, baseUrl: String, token: String) {
        val cipher=Cipher.getInstance(TRANSFORMATION); cipher.init(Cipher.ENCRYPT_MODE, key())
        val data=cipher.doFinal(token.toByteArray())
        prefs.edit().putString("${providerId}_base", baseUrl.trimEnd('/'))
            .putString("${providerId}_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("${providerId}_token", Base64.encodeToString(data, Base64.NO_WRAP)).apply()
    }
    fun clear(providerId: String) { prefs.edit().remove("${providerId}_base").remove("${providerId}_iv").remove("${providerId}_token").apply() }
    private fun key(): SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(KEY_ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(android.security.keystore.KeyGenParameterSpec.Builder(KEY_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    companion object { private const val KEY_ALIAS="rikkahub-p14-device-token-v1"; private const val TRANSFORMATION="AES/GCM/NoPadding" }
}

@Serializable private data class PersonalConnectIssued(@SerialName("pairing_code") val code: String)
@Serializable private data class DeviceSession(val scope:String, @SerialName("device_id") val deviceId:String?=null)
@Serializable private data class DeviceIssued(@SerialName("device_id") val deviceId:String, @SerialName("device_token") val deviceToken:String, val active:Boolean)
@Serializable private data class IssueCommand(@SerialName("expected_revision") val expectedRevision:Int?=null)

internal class P14RuntimeAccess(
    context: Context,
    private val settingsStore: SettingsStore,
    private val http: OkHttpClient,
) {
    private val appContext=context.applicationContext
    private val store=P14RuntimeCredentialStore(appContext)
    private val json=Json { ignoreUnknownKeys=true; explicitNulls=false }

    suspend fun prepare(provider: ProviderSetting.OpenAI): ProviderSetting.OpenAI {
        val pid=provider.id.toString(); val base=provider.baseUrl.trimEnd('/')
        store.load(pid, base)?.let { token ->
            store.markActive(pid,base)
            val marker = p14DeviceCredentialMarker(pid)
            if (provider.apiKey != marker) settingsStore.update { settings ->
                settings.copy(providers=settings.providers.map { p ->
                    if (p is ProviderSetting.OpenAI && p.id==provider.id) p.copy(apiKey=marker) else p
                })
            }
            return provider.copy(apiKey=token)
        }
        require(p14DeviceCredentialProviderId(provider.apiKey) == null) {
            "P14 device credential is unavailable on this installation; pair this device again"
        }
        require(provider.apiKey.isNotBlank()) { "P14 Remote needs setup credential once on this device" }
        val setup=P14RuntimeConnection(base, provider.apiKey, pid)
        val session:DeviceSession=decode(get(setup,"device-session"))
        val token=when(session.scope) {
            "DEVICE" -> {
                val credentialDeviceId = requireNotNull(session.deviceId) { "P14 device credential has no device identity" }
                if (credentialDeviceId != store.deviceId()) {
                    // A manually pasted, pre-issued device credential is an explicit device import.
                    // Adopt its app-private UUID only when this install has no existing P14 credential;
                    // never overwrite an established device identity with active credentials.
                    require(store.canAdoptDeviceId()) {
                        "P14 device credential belongs to another installation; use a setup credential or the existing paired provider"
                    }
                    store.adoptDeviceId(credentialDeviceId)
                }
                provider.apiKey
            }
            "OWNER_SETUP" -> {
                val issued:DeviceIssued=decode(post(setup,"devices/${store.deviceId()}/credential", json.encodeToString(IssueCommand())))
                require(issued.active && issued.deviceId==store.deviceId()); issued.deviceToken
            }
            else -> error("Unsupported P14 credential scope ${session.scope}")
        }
        store.save(pid,base,token)
        store.markActive(pid,base)
        P14RemoteWork.enqueue(appContext)
        P14ProductSyncRuntime.start(appContext, http)
        // Ordinary Provider settings retain only a non-secret marker; the bearer stays in Android Keystore.
        val marker = p14DeviceCredentialMarker(pid)
        settingsStore.update { settings ->
            settings.copy(providers=settings.providers.map { p ->
                if (p is ProviderSetting.OpenAI && p.id==provider.id) p.copy(apiKey=marker) else p
            })
        }
        return provider.copy(apiKey=token)
    }

    /** The fixed private tailnet endpoint issues a short-lived bootstrap credential only to the authorized device. */
    suspend fun connectPersonalR4(): P14RuntimeConnection = personalConnectMutex.withLock {
        // Finish credential persistence even if the launching Activity is recreated.
        // Only one bootstrap or reconnect can run in the process at a time.
        withContext(Dispatchers.IO + NonCancellable) { connectPersonalR4Locked() }
    }

    private suspend fun connectPersonalR4Locked(): P14RuntimeConnection {
        // Only the isolated instrumentation build can consume a pre-paired loopback fixture.
        // The distributed APK has this compile-time flag disabled.
        if (me.rerere.rikkahub.BuildConfig.P14_SYNTHETIC_UI_TEST) {
            val fixture = store.activeConnection()
            if (fixture != null && fixture.baseUrl.startsWith("http://127.0.0.1:")) {
                val api = P14R4EntryApi(http, fixture.baseUrl, fixture.bearerToken)
                check(P14R4CapabilityGate.open(appContext, fixture).resolve { api.probe() })
                return fixture
            }
        }
        val base = "$P14_PERSONAL_SERVER/v1"
        val safeHttp = http.newBuilder().followRedirects(false).followSslRedirects(false)
            .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
        val active = store.activeConnection()?.takeIf { it.baseUrl.trimEnd('/') == base }
            ?: settingsStore.awaitLoaded().providers.filterIsInstance<ProviderSetting.OpenAI>()
                .filter { it.baseUrl.trimEnd('/') == base && it.models.any { m -> m.modelId == "p14-hermes" } }
                .firstNotNullOfOrNull { provider ->
                    store.load(provider.id.toString(), base)?.let { P14RuntimeConnection(base, it, provider.id.toString()) }
                }
        if (active != null) {
            val gate = P14R4CapabilityGate.open(appContext, active)
            val api = P14R4EntryApi(safeHttp, base, active.bearerToken)
            try {
                api.probe()
                check(gate.resolve { }) { "R4 capability persistence failed" }
                store.markActive(active.providerId, base)
                return active
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: P14R4HttpFailure) {
                if (failure.status !in setOf(401,403)) {
                    if (gate.confirmed() && failure.status >= 500) return active
                    throw failure
                }
            } catch (failure: java.io.IOException) {
                if (gate.confirmed()) return active
                throw failure
            }
        }
        val request = Request.Builder().url("$base/personal-connect")
            .header("X-P14-Personal-Connect", "1")
            .post("{}".toRequestBody(JSON)).build()
        val code = safeHttp.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw P14RemoteHttpException(response.code, "personal connection rejected")
            val result = json.decodeFromString<PersonalConnectIssued>(response.body?.string().orEmpty())
            require(result.code.startsWith("p14p1_"))
            result.code
        }
        return pairR4(P14_PERSONAL_SERVER, code)
    }

    /** Direct R4 onboarding. Setup code is never persisted in provider settings. */
    suspend fun pairR4(server: String, setupCode: String): P14RuntimeConnection = withContext(Dispatchers.IO) {
        val url = server.trim().toHttpUrlOrNull()
            ?: throw IllegalArgumentException("请输入有效 HTTPS 地址")
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
            url.query == null && url.fragment == null && url.encodedPath.trimEnd('/') in setOf("", "/v1")) {
            "请输入服务器根地址或 /v1 地址"
        }
        require(setupCode.trim().startsWith("p14p1_")) { "请输入新的单次配对码" }
        val base = url.newBuilder().encodedPath("/v1").build().toString().trimEnd('/')
        val settings = settingsStore.awaitLoaded()
        val existing = settings.providers.filterIsInstance<ProviderSetting.OpenAI>()
            .firstOrNull { it.baseUrl.trimEnd('/') == base && it.models.any { m -> m.modelId == "p14-hermes" } }
        val model = existing?.models?.firstOrNull { it.modelId == "p14-hermes" }
            ?: me.rerere.ai.provider.Model(modelId = "p14-hermes", displayName = "Hermes")
        val provider = existing ?: ProviderSetting.OpenAI(name = "P14 Entry R4", baseUrl = base, models = listOf(model))
        val pid = provider.id.toString()
        val safeHttp = http.newBuilder().followRedirects(false).followSslRedirects(false)
            .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
        val safeAccess = P14RuntimeAccess(appContext, settingsStore, safeHttp)
        val setup = P14RuntimeConnection(base, setupCode.trim(), pid)
        val session: DeviceSession = decode(safeAccess.get(setup, "device-session"))
        require(session.scope == "OWNER_SETUP") { "配对码无效" }
        val deviceId = store.deviceId()
        val issued: DeviceIssued = decode(safeAccess.post(setup, "devices/$deviceId/credential", json.encodeToString(IssueCommand())))
        require(issued.active && issued.deviceId == deviceId && issued.deviceToken.isNotBlank())
        val connection = P14RuntimeConnection(base, issued.deviceToken, pid)
        val verified: DeviceSession = decode(safeAccess.get(connection, "device-session"))
        require(verified.scope == "DEVICE" && verified.deviceId == deviceId)
        // Persist only the issued device token in the existing Keystore, not the pairing code.
        store.save(pid, base, issued.deviceToken)
        store.markActive(pid, base)
        val marker = p14DeviceCredentialMarker(pid)
        val ready = provider.copy(apiKey = marker, enabled = true)
        val assistant = settings.assistants.firstOrNull { it.chatModelId == model.id }
            ?: me.rerere.rikkahub.data.model.Assistant(name = "P14 Hermes", chatModelId = model.id,
                runtimeMode = me.rerere.rikkahub.data.model.AssistantRuntimeMode.REMOTE)
        settingsStore.update { current ->
            current.copy(providers = current.providers.filterNot { it.id == ready.id } + ready,
                assistants = current.assistants.filterNot { it.id == assistant.id } + assistant,
                assistantId = assistant.id)
        }
        store.markActive(pid, base)
        check(P14R4CapabilityGate.open(appContext, connection).resolve {
            P14R4EntryApi(safeHttp, base, issued.deviceToken).probe()
        }) { "设备已配对，但尚未确认 R4 数据接口，请重新检测" }
        P14RemoteWork.enqueue(appContext)
        P14ProductSyncRuntime.start(appContext, http)
        connection
    }

    suspend fun connection(provider:ProviderSetting.OpenAI)=prepare(provider).let { P14RuntimeConnection(it.baseUrl.trimEnd('/'),it.apiKey,it.id.toString()) }

    suspend fun revoke(provider:ProviderSetting.OpenAI) {
        val runtime=connection(provider)
        post(runtime,"devices/${store.deviceId()}/revoke", "")
        store.clear(provider.id.toString())
    }

    fun deviceId()=store.deviceId()

    internal suspend fun get(c:P14RuntimeConnection,path:String):String=execute(c,Request.Builder().url("${c.baseUrl}/${path.trimStart('/')}").get())
    internal suspend fun post(c:P14RuntimeConnection,path:String,body:String):String=execute(c,Request.Builder().url("${c.baseUrl}/${path.trimStart('/')}").post(body.toRequestBody(JSON)))
    internal suspend fun put(c:P14RuntimeConnection,path:String,body:String):String=execute(c,Request.Builder().url("${c.baseUrl}/${path.trimStart('/')}").put(body.toRequestBody(JSON)))
    private suspend fun execute(c:P14RuntimeConnection,b:Request.Builder):String = withContext(Dispatchers.IO) {
        http.newCall(
            b.header("Authorization", "Bearer ${c.bearerToken}")
                .header("Accept", "application/json")
                .build()
        ).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw P14RemoteHttpException(r.code, text.take(800))
            text
        }
    }
    private inline fun <reified T> decode(text:String):T=json.decodeFromString(text)
    companion object { private val JSON="application/json; charset=utf-8".toMediaType() }
}

internal class P14RemoteHttpException(val status:Int, detail:String): RuntimeException("P14 HTTP $status: $detail")
