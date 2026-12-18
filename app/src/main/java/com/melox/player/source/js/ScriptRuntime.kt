package com.melox.player.source.js

import android.util.Log
import com.quickjs.JSArray
import com.quickjs.JSContext
import com.quickjs.JSFunction
import com.quickjs.JSObject
import com.quickjs.JavaCallback
import com.quickjs.JavaVoidCallback
import com.quickjs.JSValue
import com.quickjs.QuickJS
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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
 */
class ScriptRuntime {

    private val engineExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "melox-js-engine")
    }
    private val engineDispatcher: CoroutineDispatcher = engineExecutor.asCoroutineDispatcher()

    private var quickJS: QuickJS? = null
    private var context: JSContext? = null
    private val listeners = mutableMapOf<String, JSFunction>()

    @Volatile
    private var inited: ScriptInited? = null

    /**
     * Evaluates [raw] in a fresh engine context and captures the sources reported by the
     * `inited` event. Must be called on a background thread.
     */
    suspend fun load(raw: String, fileName: String): ScriptInited = withContext(engineDispatcher) {
        val q = QuickJS.createRuntime()
        val c = q.createContext()
        quickJS = q
        context = c
        installBridge(c)
        runCatching {
            c.executeVoidScript(raw, fileName)
        }.onFailure {
            Log.e(TAG, "Failed to evaluate source script", it)
            release()
            throw it
        }
        inited ?: ScriptInited(status = false, sources = emptyList())
    }

    private fun installBridge(c: JSContext) {
        val eventNames = JSObject(c)
            .set(EVENT_REQUEST, EVENT_REQUEST)
            .set(EVENT_INITED, EVENT_INITED)

        val onFn = JSFunction(c, JavaVoidCallback { _, args ->
            val event = args.getString(0) ?: return@JavaVoidCallback
            val handler = args.getObject(1) as? JSFunction ?: return@JavaVoidCallback
            listeners[event] = handler
        })

        val sendFn = JSFunction(c, JavaVoidCallback { _, args ->
            val event = args.getString(0) ?: return@JavaVoidCallback
            val payload = args.getObject(1)
            if (event == EVENT_INITED && payload != null) {
                inited = parseInited(payload)
            }
        })

        val requestFn = JSFunction(c, JavaVoidCallback { _, args ->
            val url = args.getString(0) ?: return@JavaVoidCallback
            val options = args.getObject(1)
            val callback = args.getObject(2) as? JSFunction
            val result = runCatching { httpExchange(url, options) }.getOrElse { cause ->
                Log.e(TAG, "request failed for $url", cause)
                null
            }
            // On success the error slot is JS undefined (falsy); on failure an empty error object.
            val err: JSObject = if (result == null) JSObject(c) else JSValue.Undefined(c)
            val status = result?.first ?: 0
            val bodyText = result?.second.orEmpty()
            val response = JSObject(c).set("statusCode", status).set("body", bodyText)
            val callArgs = JSArray(c)
            callArgs.push(err)
            callArgs.push(response)
            callArgs.push(bodyText)
            callback?.call(JSValue.Undefined(c), callArgs)
        })

        val md5Fn = JSFunction(c, JavaCallback { _, args ->
            md5Hex(args.getString(0).orEmpty())
        })

        val crypto = JSObject(c).set("md5", md5Fn)
        val utils = JSObject(c).set("crypto", crypto)

        val lx = JSObject(c)
            .set("EVENT_NAMES", eventNames)
            .set("on", onFn)
            .set("send", sendFn)
            .set("request", requestFn)
            .set("utils", utils)
        c.set("lx", lx)
    }

    private fun parseInited(payload: JSObject): ScriptInited {
        val status = payload.getBoolean("status")
        val sourcesObj = payload.getObject("sources") ?: return ScriptInited(status, emptyList())
        val sourcesJson = sourcesObj.toJSONObject()
        val sources = ArrayList<ScriptSourceMeta>()
        val keys: Iterator<String> = sourcesJson.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val obj = sourcesJson.optJSONObject(key) ?: continue
            val name = obj.optString("name").ifBlank { key }
            val actions = obj.optJSONArray("actions")?.toStringList().orEmpty()
            val qualitys = obj.optJSONArray("qualitys")?.toStringList().orEmpty()
            sources.add(ScriptSourceMeta(sourceId = key, displayName = name, actions = actions, qualitys = qualitys))
        }
        return ScriptInited(status, sources)
    }

    private fun JSONArray.toStringList(): List<String> {
        val result = ArrayList<String>(length())
        for (i in 0 until length()) {
            result.add(optString(i))
        }
        return result
    }

    private fun httpExchange(url: String, options: JSObject?): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = options?.getString("method")?.takeIf { it.isNotBlank() } ?: "GET"
        connection.connectTimeout = DEFAULT_TIMEOUT
        connection.readTimeout = DEFAULT_TIMEOUT

        options?.getObject("headers")?.toJSONObject()?.let { headersJson ->
            val headerKeys: Iterator<String> = headersJson.keys()
            while (headerKeys.hasNext()) {
                val header = headerKeys.next()
                connection.setRequestProperty(header, headersJson.optString(header))
            }
        }

        val body = options?.getString("body")
        if (!body.isNullOrBlank()) {
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }

        val status = connection.responseCode
        val stream = if (status in 200..399) connection.inputStream else connection.errorStream
        val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        connection.disconnect()
        return status to text
    }

    private fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun release() {
        context?.close()
        quickJS?.close()
        context = null
        quickJS = null
        listeners.clear()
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
    }
}
