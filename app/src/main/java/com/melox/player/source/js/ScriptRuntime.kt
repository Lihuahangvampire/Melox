package com.melox.player.source.js

import android.util.Log
import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.JSArray
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.JSFunction
import com.whl.quickjs.wrapper.JSObject
import com.whl.quickjs.wrapper.QuickJSContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Host runtime for one imported LX-style JS source script.
 *
 * All engine access is confined to a dedicated single-thread executor so the single-threaded
 * QuickJS runtime is never touched concurrently. The bridge exposes `globalThis.lx` with the
 * event registry (`on`), host event emitter (`send`), HTTP (`request`) and `utils.crypto.md5`.
 *
 * Engine: [HarlonWang/quickjs-wrapper](https://github.com/HarlonWang/quickjs-wrapper) 3.2.0.
 * Its native layer drains pending Promise jobs after every `evaluate`/`call`, so awaiting an
 * async event handler resolves synchronously from the host thread without a custom event loop.
 */
class ScriptRuntime {

    private val engineExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "melox-js-engine")
    }
    private val engineDispatcher: CoroutineDispatcher = engineExecutor.asCoroutineDispatcher()

    private var context: QuickJSContext? = null
    private val listeners = mutableMapOf<String, JSFunction>()

    @Volatile
    private var inited: ScriptInited? = null

    /**
     * Evaluates [raw] in a fresh engine context and captures the sources reported by the
     * `inited` event. Must be called on a background thread.
     */
    suspend fun load(raw: String, fileName: String): ScriptInited = withContext(engineDispatcher) {
        ensureLoader()
        val c = QuickJSContext.create()
        context = c
        installBridge(c)
        runCatching {
            c.evaluate(raw, fileName)
        }.onFailure {
            Log.e(TAG, "Failed to evaluate source script", it)
            release()
            throw it
        }
        inited ?: ScriptInited(status = false, sources = emptyList())
    }

    /**
     * Invokes the script's `request` event handler for [action] and waits for its async Promise
     * to settle, returning the resolved value mapped to plain Kotlin types (String / Number /
     * Boolean / Map / List / null).
     *
     * @param sourceId Platform identifier reported by the script (e.g. `tx`, `wy`).
     * @param action Request action, e.g. `musicUrl`, `search`, `pic`, `lyric`.
     * @param info Handler payload mapped to the `info` argument of the event.
     */
    suspend fun requestAction(
        sourceId: String,
        action: String,
        info: Map<String, Any?>,
    ): Any? = withContext(engineDispatcher) {
        val c = context ?: throw IllegalStateException("JS runtime has been released")
        val handler = listeners[EVENT_REQUEST]
            ?: throw IllegalStateException("Source script did not register a request handler")

        val infoObj = buildJsObject(c, info)
        val arg = c.createNewJSObject()
        arg.setProperty("source", sourceId)
        arg.setProperty("action", action)
        arg.setProperty("info", infoObj)

        val result = handler.call(arg)
        awaitSettled(result)
    }

    /**
     * Resolves a playable URL by invoking the `musicUrl` request action with the given quality
     * and song descriptor. The handler may return a plain URL string or a `{url, ...}` object.
     */
    suspend fun resolveMusicUrl(
        sourceId: String,
        action: String,
        quality: String,
        musicInfo: Map<String, Any?>,
    ): String {
        val info = buildMap<String, Any?> {
            put("type", quality)
            put("musicInfo", musicInfo)
        }
        val result = requestAction(sourceId, action, info)
        return extractUrl(result)
    }

    private fun installBridge(c: QuickJSContext) {
        val global = c.getGlobalObject()

        // Route the bundled QuickJS console to logcat. The built-in console.stdout throws
        // unless a platform console is attached, so this must be set before scripts run.
        c.setConsole(object : QuickJSContext.Console {
            override fun log(info: String) { Log.d(TAG, "[js] $info") }
            override fun info(info: String) { Log.i(TAG, "[js] $info") }
            override fun warn(info: String) { Log.w(TAG, "[js] $info") }
            override fun error(info: String) { Log.e(TAG, "[js] $info") }
        })

        // Defensive Promise.allSettled polyfill (ES2020) in case the bundled QuickJS omits it.
        c.evaluate(
            """
            if (typeof Promise.allSettled !== 'function') {
              Promise.allSettled = function (arr) {
                return Promise.all(arr.map(function (p) {
                  return Promise.resolve(p).then(
                    function (v) { return { status: 'fulfilled', value: v } },
                    function (r) { return { status: 'rejected', reason: r } }
                  )
                }))
              }
            }
            """.trimIndent(),
            "polyfill.js",
        )

        val eventNames = c.createNewJSObject().apply {
            setProperty("request", EVENT_REQUEST)
            setProperty("inited", EVENT_INITED)
        }

        val onFn = JSCallFunction { args ->
            val event = args.firstOrNull() as? String ?: return@JSCallFunction null
            val handler = args.getOrNull(1) as? JSFunction
            handler?.let {
                it.hold()
                listeners[event] = it
            }
            null
        }

        val sendFn = JSCallFunction { args ->
            val event = args.firstOrNull() as? String
            val payload = args.getOrNull(1) as? JSObject
            if (event == EVENT_INITED && payload != null) {
                inited = parseInited(payload)
            }
            null
        }

        val requestFn = JSCallFunction { args ->
            val url = args.firstOrNull() as? String ?: return@JSCallFunction null
            val options = args.getOrNull(1) as? JSObject
            val callback = args.getOrNull(2) as? JSFunction
            val outcome = runCatching { httpExchange(url, options) }
            val result = outcome.getOrNull()
            if (outcome.exceptionOrNull() != null) {
                Log.w(TAG, "JS HTTP failed: $url", outcome.exceptionOrNull())
            }

            val response = c.createNewJSObject()
            response.setProperty("statusCode", result?.first ?: 0)
            response.setProperty("body", result?.second.orEmpty())
            val headersObj = c.createNewJSObject()
            result?.third?.forEach { (key, value) ->
                headersObj.setProperty(key, value)
            }
            response.setProperty("headers", headersObj)
            val bodyText = result?.second.orEmpty()
            // Error slot: null on success, a plain object carrying the failure reason otherwise.
            val err: Any? = if (result == null) {
                val reason = outcome.exceptionOrNull()?.let {
                    "${it::class.java.simpleName}: ${it.message}"
                } ?: "HTTP request failed"
                c.createNewJSObject().apply { setProperty("message", reason) }
            } else {
                null
            }
            callback?.call(err, response, bodyText)
            Log.d(TAG, "JS HTTP ${result?.first ?: 0} ${url}")
            response.release()
            (err as? JSObject)?.release()
            null
        }

        val md5Fn = JSCallFunction { args ->
            md5Hex(args.firstOrNull() as? String ?: "")
        }

        // Minimal timer shim: the single-thread host owns no timer thread, so `setTimeout` is
        // accepted for LX script compatibility but its callback is not scheduled. A hung
        // request therefore cannot early-reject; real network timeouts are enforced by the
        // bridge HTTP call itself.
        val setTimeoutFn = JSCallFunction { 0 }
        val clearTimeoutFn = JSCallFunction { null }

        val crypto = c.createNewJSObject().apply { setProperty("md5", md5Fn) }
        val utils = c.createNewJSObject().apply { setProperty("crypto", crypto) }

        val lx = c.createNewJSObject().apply {
            setProperty("EVENT_NAMES", eventNames)
            setProperty("on", onFn)
            setProperty("send", sendFn)
            setProperty("request", requestFn)
            setProperty("utils", utils)
        }

        global.setProperty("lx", lx)
        global.setProperty("setTimeout", setTimeoutFn)
        global.setProperty("clearTimeout", clearTimeoutFn)
    }

    private fun parseInited(payload: JSObject): ScriptInited {
        val status = payload.getProperty("status") as? Boolean ?: false
        val sourcesObj = payload.getJSObject("sources") ?: return ScriptInited(status, emptyList())
        val sourceMap = sourcesObj.toMap()
        val sources = sourceMap.entries.mapNotNull { (key, value) ->
            val obj = value as? Map<*, *> ?: return@mapNotNull null
            val name = obj["name"] as? String ?: key
            val actions = (obj["actions"] as? List<*>)?.map { it.toString() }.orEmpty()
            val qualitys = (obj["qualitys"] as? List<*>)?.map { it.toString() }.orEmpty()
            ScriptSourceMeta(
                sourceId = key,
                displayName = name,
                actions = actions,
                qualitys = qualitys,
            )
        }
        return ScriptInited(status, sources)
    }

    /** Converts a plain Kotlin map into a JS object for passing to the script handler. */
    private fun buildJsObject(c: QuickJSContext, map: Map<String, Any?>): JSObject {
        val obj = c.createNewJSObject()
        map.forEach { (key, value) ->
            when (value) {
                null -> Unit
                is String -> obj.setProperty(key, value)
                is Int -> obj.setProperty(key, value)
                is Long -> obj.setProperty(key, value)
                is Boolean -> obj.setProperty(key, value)
                is Double -> obj.setProperty(key, value)
                is Map<*, *> -> {
                    @Suppress("UNCHECKED_CAST")
                    obj.setProperty(key, buildJsObject(c, value as Map<String, Any?>))
                }
                is List<*> -> {
                    val arr = c.createNewJSArray()
                    value.forEachIndexed { index, item ->
                        arr.set(toJsArgument(c, item), index)
                    }
                    obj.setProperty(key, arr)
                }
                else -> obj.setProperty(key, value.toString())
            }
        }
        return obj
    }

    private fun toJsArgument(c: QuickJSContext, value: Any?): Any? = when (value) {
        null -> null
        is String -> value
        is Int -> value
        is Long -> value
        is Boolean -> value
        is Double -> value
        is Map<*, *> -> {
            @Suppress("UNCHECKED_CAST")
            buildJsObject(c, value as Map<String, Any?>)
        }
        is List<*> -> {
            val arr = c.createNewJSArray()
            value.forEachIndexed { index, item -> arr.set(toJsArgument(c, item), index) }
            arr
        }
        else -> value.toString()
    }

    /**
     * If [result] is a Promise, registers fulfillment/rejection callbacks and drains pending
     * jobs (done by the native wrapper) until the Promise settles. Plain values are mapped
     * straight through.
     */
    private fun awaitSettled(result: Any?): Any? {
        val promise = result as? JSObject
        val then = promise?.getJSFunction("then")
        if (promise == null || then == null) {
            return mapJsValue(result)
        }

        var settled: Any? = null
        var rejectedMessage: String? = null
        val onFulfill = JSCallFunction { args ->
            settled = args.firstOrNull()
            null
        }
        val onReject = JSCallFunction { args ->
            rejectedMessage = describeReason(args.firstOrNull())
            null
        }

        val fulfillPromise = then.call(onFulfill, onReject)
        (fulfillPromise as? JSObject)?.release()
        then.release()
        promise.release()

        if (rejectedMessage != null) {
            throw IllegalStateException(rejectedMessage)
        }
        return mapJsValue(settled)
    }

    /** Deeply converts a JS-side value into plain Kotlin types and releases JS wrappers. */
    private fun mapJsValue(value: Any?): Any? = when (value) {
        null, is String, is Int, is Long, is Boolean, is Double, is ByteArray -> value
        is JSArray -> {
            val list = value.toArray()
            value.release()
            list
        }
        is JSObject -> {
            val map = value.toMap()
            value.release()
            map
        }
        else -> value.toString()
    }

    private fun extractUrl(value: Any?): String = when (value) {
        is String -> value
        is Map<*, *> -> value["url"] as? String
            ?: throw IllegalStateException("Source returned an object without a playable url")
        null -> throw IllegalStateException("Source returned an empty result")
        else -> value.toString()
    }

    private fun describeReason(value: Any?): String = when (value) {
        is String -> value
        is JSObject -> value.stringify().also { value.release() }
        null -> "Unknown rejection"
        else -> value.toString()
    }

    private fun httpExchange(startUrl: String, options: JSObject?): Triple<Int, String, Map<String, String>> {
        val method = options?.getString("method")?.takeIf { it.isNotBlank() } ?: "GET"
        val headers = options?.getJSObject("headers")?.toMap()
            ?.mapValues { it.value?.toString().orEmpty() }
            .orEmpty()
        val bodyValue = options?.getProperty("body")
        val bodyText = when (bodyValue) {
            is String -> bodyValue
            is JSObject -> bodyValue.stringify()
            is JSArray -> bodyValue.stringify()
            null -> null
            else -> bodyValue.toString()
        }

        var url = startUrl
        var status = 0
        var text = ""
        var responseHeaders: Map<String, String> = emptyMap()
        // Whether the script supplied its own User-Agent (case-insensitive match).
        val hasUserAgent = headers.keys.any { it.equals("User-Agent", ignoreCase = true) }
        // Follow redirects manually: HttpURLConnection does not follow cross-scheme
        // (http<->https) redirects by default, which several third-party sources rely on.
        repeat(4) { hop ->
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            connection.connectTimeout = DEFAULT_TIMEOUT
            connection.readTimeout = DEFAULT_TIMEOUT
            headers.forEach { (key, value) -> if (value.isNotBlank()) connection.setRequestProperty(key, value) }
            if (!hasUserAgent) connection.setRequestProperty("User-Agent", DEFAULT_USER_AGENT)
            if (hop == 0 && !bodyText.isNullOrBlank()) {
                connection.doOutput = true
                connection.outputStream.use { it.write(bodyText.toByteArray(Charsets.UTF_8)) }
            }
            status = connection.responseCode
            text = if (status in 200..399) {
                connection.inputStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            } else {
                connection.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            }
            responseHeaders = connection.headerFields.mapNotNull { (key, values) ->
                if (key.isNullOrBlank()) null else key to values.joinToString(", ")
            }.toMap()
            if (status in 301..303 || status == 307 || status == 308) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) return Triple(status, text, responseHeaders)
                url = URL(URL(url), location).toString()
            } else {
                connection.disconnect()
                return Triple(status, text, responseHeaders)
            }
        }
        return Triple(status, text, responseHeaders)
    }

    private fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun release() {
        listeners.values.forEach { it.release() }
        listeners.clear()
        context?.destroy()
        context = null
        inited = null
    }

    /** Releases the engine and its native context. Safe to call once. */
    fun close() {
        engineExecutor.shutdown()
        release()
    }

    companion object {
        private const val TAG = "MeloxScriptRuntime"
        private const val DEFAULT_TIMEOUT = 8000
        private const val EVENT_REQUEST = "request"
        private const val EVENT_INITED = "inited"
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

        @Volatile
        private var loaderInitialized = false

        private fun ensureLoader() {
            if (!loaderInitialized) {
                synchronized(ScriptRuntime::class.java) {
                    if (!loaderInitialized) {
                        QuickJSLoader.init()
                        loaderInitialized = true
                    }
                }
            }
        }
    }
}
