package io.github.supermonster003.autojs6.devprotocol.debug

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * Pairing keys of 3-Probe Debugger (3-Probe Q122 B, T144; VSCode extension `debugPairing.ts`): a phone that the person
 * allowed and remembered hands out a key in the custom event `autojs6.pairingKey`; the IDE keeps it per phone and brings
 * it back in every later `launch` / `attach` to that phone. The key never goes into run configurations, logs or the
 * DAP trace.
 */
object DebugPairing {
    const val KEY_EVENT: String = "autojs6.pairingKey"
    const val KEY_ARGUMENT: String = "pairingKey"
    const val SAVES_KEY_ARGUMENT: String = "savesPairingKey"

    private val KEY_PATTERN = Regex("^[0-9a-fA-F]{16,256}$")

    sealed class Action {
        class Store(val key: String, val deviceName: String?) : Action()
        object Forget : Action()
    }

    /** The device id of the development connection when there is one, else the address of a manual configuration. */
    fun identity(deviceId: String?, host: String?): String? = when {
        !deviceId.isNullOrEmpty() -> "device:$deviceId"
        !host.isNullOrEmpty() -> "address:${host.lowercase()}"
        else -> null
    }

    /** The body of an `autojs6.pairingKey` event, or `null` when it is malformed. */
    fun readKeyEvent(body: JsonObject?): Action? {
        body ?: return null
        return when (Dap.string(body["action"])) {
            "forget" -> Action.Forget
            "store" -> {
                val key = Dap.string(body["key"])?.takeIf { KEY_PATTERN.matches(it) } ?: return null
                Action.Store(key, Dap.string(body["deviceName"])?.take(200))
            }
            else -> null
        }
    }

    /**
     * Adds the pairing arguments to a `launch` / `attach` request: `savesPairingKey: true` always (the IDE keeps the key,
     * so 3-Probe Debugger prints no copy of it), and [key] when there is one and the arguments have neither their own
     * `pairingKey` nor a `token`. Returns whether [key] was added.
     */
    fun addArguments(message: JsonObject, key: String?): Boolean {
        if (!Dap.isRequest(message, "launch") && !Dap.isRequest(message, "attach")) return false
        val args = Dap.arguments(message) ?: JsonObject().also { message.add("arguments", it) }
        args.addProperty(SAVES_KEY_ARGUMENT, true)
        if (key == null || isString(args, KEY_ARGUMENT) || isString(args, "token")) return false
        args.addProperty(KEY_ARGUMENT, key)
        return true
    }

    private fun isString(obj: JsonObject, name: String): Boolean = (obj[name] as? JsonPrimitive)?.isString == true
}
