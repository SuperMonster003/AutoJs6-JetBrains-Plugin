package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

/** Rewrites source paths of DAP messages in place (VSCode extension `debugPaths.ts`). */
interface DapPathRewriter {
    /** A message from the IDE to 3-Probe Debugger. */
    fun toAdapter(message: JsonObject)

    /** A message from 3-Probe Debugger to the IDE. */
    fun toClient(message: JsonObject)
}

object DebugPaths {
    private const val MAX_DEPTH = 12

    /** Visits every DAP `Source` object (`source` and `sources[]`) inside [value], at most [MAX_DEPTH] levels deep. */
    fun forEachSource(value: JsonElement?, visit: (JsonObject) -> Unit, depth: Int = 0) {
        if (value == null || depth > MAX_DEPTH) return
        when (value) {
            is JsonArray -> value.forEach { forEachSource(it, visit, depth + 1) }
            is JsonObject -> for ((key, child) in value.entrySet().toList()) {
                when {
                    key == "source" && child is JsonObject -> {
                        visit(child)
                        forEachSource(child, visit, depth + 1)
                    }
                    key == "sources" && child is JsonArray -> child.forEach { item ->
                        if (item is JsonObject) {
                            visit(item)
                            forEachSource(item, visit, depth + 1)
                        }
                    }
                    child is JsonObject || child is JsonArray -> forEachSource(child, visit, depth + 1)
                }
            }
            else -> Unit
        }
    }

    /**
     * A rewriter for device files opened through local copies (3-Probe P9.2 item 2): [toDevice] maps a local copy path to
     * the device path (requests), [toLocal] maps a device path to the path of its local copy (responses and events);
     * either returns `null` to keep the path. Sources with a `sourceReference` are left alone.
     */
    fun rewriter(toDevice: (String) -> String?, toLocal: (String) -> String?): DapPathRewriter = object : DapPathRewriter {
        override fun toAdapter(message: JsonObject) {
            if (!Dap.isRequest(message)) return
            forEachSource(message["arguments"], { source ->
                val path = Dap.string(source["path"]) ?: return@forEachSource
                toDevice(path)?.let { source.addProperty("path", it) }
            })
        }

        override fun toClient(message: JsonObject) {
            val type = Dap.type(message)
            if (type != "response" && type != "event") return
            forEachSource(message["body"], { source ->
                val path = Dap.string(source["path"]) ?: return@forEachSource
                if (!path.startsWith("/") || path.startsWith("//")) return@forEachSource
                val reference = source["sourceReference"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: 0
                if (reference > 0) return@forEachSource
                toLocal(path)?.let { source.addProperty("path", it) }
            })
        }
    }
}
