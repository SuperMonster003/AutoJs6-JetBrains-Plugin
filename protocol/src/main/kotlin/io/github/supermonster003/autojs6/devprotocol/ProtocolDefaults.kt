package io.github.supermonster003.autojs6.devprotocol

/**
 * Constants shared by both sides of the AutoJs6 development connection.
 *
 * The protocol itself is specified by `AutoJs6-VSCode-Extension/protocol.md` (T6); this object only
 * records the values that the JetBrains plugin implements. Frames, handshake and requests follow in P1.
 */
object ProtocolDefaults {

    /** Protocol version spoken by this implementation (AutoJs6 6.8.0 and later, T7). */
    const val PROTOCOL_VERSION: Int = 2

    /**
     * Value of `extensionVersion` in `hello` (T5): the VSCode extension version whose protocol this
     * implementation matches. Released hosts require at least 1.0.13.
     */
    const val COMPAT_EXTENSION_VERSION: String = "1.1.0"

    /** Value of the new `client` field in `hello` (T5, appendix B of the roadmap). */
    const val CLIENT_TYPE: String = "jetbrains"

    /** Port the IDE listens on for devices in client mode (D16). */
    const val SERVER_PORT: Int = 6347

    /** Default port of a device in server mode (D16). */
    const val DEVICE_PORT: Int = 7347

    /** Port of the local HTTP command bridge (D16, T17). */
    const val HTTP_BRIDGE_PORT: Int = 10347

    /** Lowest AutoJs6 version supported by this plugin (T7). */
    const val MIN_HOST_VERSION: String = "6.8.0"

    /**
     * Version code of the released AutoJs6 6.8.0 (`VERSION_BUILD` 4988 + `VERSION_CODE_OFFSET` 1652, also in the
     * official plugin index's `published-host.json`). Devices below it are rejected in the handshake (T7).
     */
    const val MIN_HOST_VERSION_CODE: Int = 6640

    /** Piece size of chunked file transfers (protocol.md 6.1). */
    const val FS_CHUNK_SIZE: Int = 1024 * 1024
}
