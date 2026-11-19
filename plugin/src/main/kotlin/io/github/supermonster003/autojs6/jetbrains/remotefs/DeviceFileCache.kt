package io.github.supermonster003.autojs6.jetbrains.remotefs

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.util.Disposer
import io.github.supermonster003.autojs6.devprotocol.NotConnectedException
import io.github.supermonster003.autojs6.devprotocol.connection.DeviceConnection
import io.github.supermonster003.autojs6.devprotocol.request.DeviceRequests
import io.github.supermonster003.autojs6.devprotocol.request.RemoteEntry
import io.github.supermonster003.autojs6.devprotocol.request.RemotePaths
import io.github.supermonster003.autojs6.devprotocol.request.RemoteRoots
import io.github.supermonster003.autojs6.devprotocol.unwrapProtocolError
import io.github.supermonster003.autojs6.jetbrains.connection.AutoJs6DeviceService
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteCopies
import io.github.supermonster003.autojs6.jetbrains.remotefs.copies.RemoteFiles
import io.github.supermonster003.autojs6.jetbrains.remotefs.ops.RemoteFileOps
import io.github.supermonster003.autojs6.jetbrains.remotefs.ops.RemoteTransfers
import java.nio.file.Path
import java.text.Collator
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A device known to the device file views (P5.1, P5.7): attached now, or attached earlier in this IDE session. A
 * device that went away stays in the views, greyed, with the listings already loaded (D6, like the VSCode tree).
 */
class KnownDevice(val id: String, name: String) {
    @Volatile
    var name: String = name
        internal set

    @Volatile
    var connection: DeviceConnection? = null
        internal set

    @Volatile
    var roots: RemoteRoots? = null
        internal set

    @Volatile
    var rootsError: Throwable? = null
        internal set

    val isConnected: Boolean get() = connection?.isAttached == true

    /** The two roots of the views: the working directory of AutoJs6 and the external storage (`fs.roots`). */
    val rootPaths: List<DeviceRoot>
        get() {
            val roots = roots ?: return emptyList()
            return listOfNotNull(
                roots.workingDir.takeIf { it.isNotEmpty() }?.let { DeviceRoot(id, DeviceRoot.Kind.WORKING_DIR, it) },
                roots.externalStorage.takeIf { it.isNotEmpty() }?.let { DeviceRoot(id, DeviceRoot.Kind.EXTERNAL_STORAGE, it) },
            )
        }
}

data class DeviceRoot(val deviceId: String, val kind: Kind, val path: String) {
    enum class Kind { WORKING_DIR, EXTERNAL_STORAGE }
}

/** What the cache knows about one directory. */
sealed class DirState {
    /** Never asked (or invalidated). */
    object NotLoaded : DirState()

    /** A request is running; [previous] are the entries shown meanwhile (a refresh keeps the old rows). */
    class Loading(val previous: List<RemoteEntry>?) : DirState()

    class Loaded(val entries: List<RemoteEntry>) : DirState()

    class Failed(val error: Throwable) : DirState()
}

/**
 * The directory cache shared by the "Device files" area of the tool window (P5.1) and the device node of the Project
 * view (P5.7). Listings are requested asynchronously ([load]); readers on any thread (including the background thread
 * that computes Project view children) only look at [state] and never wait for the device. Every change is reported to
 * the [Listener]s, on the thread that made it.
 *
 * Devices: [AutoJs6DeviceService.TOPIC] keeps [devices] in step with the attached connections. Tests pass a service of
 * their own.
 */
class DeviceFileCache(private val service: AutoJs6DeviceService, parent: Disposable) : Disposable {

    /** A change of [deviceId] (`null`: the device list) and, when [path] is set, of that directory only. */
    data class Change(val deviceId: String?, val path: String?)

    fun interface Listener {
        fun changed(change: Change)
    }

    private data class Key(val deviceId: String, val path: String)

    private val known = ConcurrentHashMap<String, KnownDevice>()
    private val order = CopyOnWriteArrayList<String>()
    private val states = ConcurrentHashMap<Key, DirState>()
    private val inflight = ConcurrentHashMap<Key, CompletableFuture<DirState>>()
    private val rootsInflight = ConcurrentHashMap<String, CompletableFuture<RemoteRoots>>()
    private val listeners = CopyOnWriteArrayList<Listener>()

    init {
        Disposer.register(parent, this)
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            AutoJs6DeviceService.TOPIC,
            AutoJs6DeviceService.DevicesListener { syncDevices() },
        )
        syncDevices()
    }

    fun addListener(listener: Listener, parent: Disposable) {
        listeners.add(listener)
        Disposer.register(parent) { listeners.remove(listener) }
    }

    /** Devices in the order they were first seen. */
    val devices: List<KnownDevice> get() = order.mapNotNull { known[it] }

    fun device(deviceId: String): KnownDevice? = known[deviceId]

    /** The attached connection of [deviceId], or `null` while it is disconnected. */
    fun connection(deviceId: String): DeviceConnection? = known[deviceId]?.connection?.takeIf { it.isAttached }

    /** Requests to [deviceId]; fails with [NotConnectedException] while it is disconnected. */
    fun requests(deviceId: String): DeviceRequests {
        val connection = connection(deviceId) ?: throw NotConnectedException(known[deviceId]?.name ?: deviceId)
        return DeviceRequests(connection)
    }

    fun state(deviceId: String, path: String): DirState = states[Key(deviceId, path)] ?: DirState.NotLoaded

    /** Entries to show for a directory: the loaded ones, or the previous ones while reloading. */
    fun entries(deviceId: String, path: String): List<RemoteEntry>? = when (val state = state(deviceId, path)) {
        is DirState.Loaded -> state.entries
        is DirState.Loading -> state.previous
        else -> null
    }

    /** The entry of [path] when its parent directory is loaded (to tell a file from a directory without asking). */
    fun cachedEntry(deviceId: String, path: String): RemoteEntry? =
        entries(deviceId, RemotePaths.dirname(path))?.firstOrNull { it.path == path }

    /** Asks for the roots of [deviceId] once per connection; [KnownDevice.roots] keeps the last answer. */
    fun loadRoots(deviceId: String, force: Boolean = false): CompletableFuture<RemoteRoots> {
        val device = known[deviceId] ?: return CompletableFuture.failedFuture(NotConnectedException(deviceId))
        if (!force) device.roots?.let { return CompletableFuture.completedFuture(it) }
        rootsInflight[deviceId]?.let { return it }
        val requests = try {
            requests(deviceId)
        } catch (e: NotConnectedException) {
            return CompletableFuture.failedFuture(e)
        }
        val future = requests.roots().whenComplete { roots, error ->
            rootsInflight.remove(deviceId)
            if (error == null) {
                device.roots = roots
                device.rootsError = null
            } else {
                device.rootsError = unwrapProtocolError(error)
            }
            fire(Change(deviceId, null))
        }
        rootsInflight[deviceId] = future
        return future
    }

    /**
     * Lists [path] unless it is loaded already ([force] asks again). Concurrent calls share one request. The future
     * completes after [state] has been updated and the listeners told.
     */
    fun load(deviceId: String, path: String, force: Boolean = false): CompletableFuture<DirState> {
        val key = Key(deviceId, path)
        val current = states[key]
        if (!force && current is DirState.Loaded) return CompletableFuture.completedFuture(current)
        inflight[key]?.let { running ->
            // A forced load must see changes made after the running request started (a new file, a rename).
            return if (force) running.thenCompose { load(deviceId, path, force = true) } else running
        }
        val requests = try {
            requests(deviceId)
        } catch (e: NotConnectedException) {
            return CompletableFuture.completedFuture(current ?: DirState.NotLoaded)
        }
        states[key] = DirState.Loading(entries(deviceId, path))
        val future = CompletableFuture<DirState>()
        inflight[key] = future
        fire(Change(deviceId, path))
        requests.list(path).whenComplete { listing, error ->
            val state = if (error == null) DirState.Loaded(listing.entries.sortedWith(ORDER)) else DirState.Failed(unwrapProtocolError(error))
            states[key] = state
            inflight.remove(key, future)
            fire(Change(deviceId, path))
            future.complete(state)
        }
        return future
    }

    /**
     * Forgets [path] (and with [recursive], everything below) and reloads it when it had been loaded, so that views
     * showing it update. Used after file operations (P5.3 - P5.5).
     */
    fun invalidate(deviceId: String, path: String, recursive: Boolean = false) {
        val reload = states[Key(deviceId, path)] != null
        if (recursive) {
            val prefix = path.trimEnd('/') + "/"
            states.keys.removeIf { it.deviceId == deviceId && it.path.startsWith(prefix) }
        }
        if (reload && connection(deviceId) != null) {
            load(deviceId, path, force = true)
        } else {
            states.remove(Key(deviceId, path))
            fire(Change(deviceId, path))
        }
    }

    /**
     * Forgets the listings of [path] and everything below it without asking again (it was deleted or renamed, P5.3);
     * the parent directory is invalidated by the caller.
     */
    fun drop(deviceId: String, path: String) {
        val prefix = path.trimEnd('/') + "/"
        states.keys.removeIf { it.deviceId == deviceId && (it.path == path || it.path.startsWith(prefix)) }
    }

    /** Lists again those of [paths] that had been listed (directories an upload wrote into, P5.4). */
    fun reloadListed(deviceId: String, paths: Collection<String>) {
        if (connection(deviceId) == null) return
        for (path in paths.distinct()) if (states[Key(deviceId, path)] != null) load(deviceId, path, force = true)
    }

    /** Reloads the roots and every loaded directory of [deviceId] (all devices when `null`). */
    fun refresh(deviceId: String? = null) {
        val targets = if (deviceId != null) listOfNotNull(known[deviceId]) else devices
        for (device in targets) {
            if (!device.isConnected) continue
            loadRoots(device.id, force = true)
            val loaded = states.filter { (key, state) -> key.deviceId == device.id && state !is DirState.NotLoaded }.keys
            loaded.forEach { load(it.deviceId, it.path, force = true) }
        }
    }

    /** Removes a disconnected device and its listings from the views. */
    fun forget(deviceId: String) {
        val device = known[deviceId] ?: return
        if (device.isConnected) return
        known.remove(deviceId)
        order.remove(deviceId)
        states.keys.removeIf { it.deviceId == deviceId }
        fire(Change(null, null))
    }

    /** Brings [devices] in step with the attached connections (any thread). */
    fun syncDevices() {
        val attached = service.connections.filter { it.isAttached }
        var changed = false
        for (connection in attached) {
            val id = connection.deviceId
            val device = known.computeIfAbsent(id) { KnownDevice(id, connection.deviceName).also { order.addIfAbsent(id) } }
            if (device.connection !== connection) {
                // New or reconnected: the roots and listings may be stale.
                device.connection = connection
                device.name = connection.deviceName
                device.rootsError = null
                changed = true
                loadRoots(id, force = true)
                states.filter { (key, state) -> key.deviceId == id && state !is DirState.NotLoaded }.keys.forEach { load(it.deviceId, it.path, force = true) }
            }
        }
        for (device in known.values) {
            val connection = device.connection ?: continue
            if (attached.none { it === connection }) {
                device.connection = null
                changed = true
            }
        }
        if (changed) fire(Change(null, null))
    }

    private fun fire(change: Change) {
        for (listener in listeners) listener.changed(change)
    }

    override fun dispose() {
        listeners.clear()
    }

    companion object {
        private val COLLATOR: Collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)

        /** Names in Chinese collation (pinyin for Chinese names), like `localeCompare`; equal ones by code point. */
        fun compareNames(a: String, b: String): Int = COLLATOR.compare(a, b).takeIf { it != 0 } ?: a.compareTo(b)

        /** Directories first, then by name ([compareNames]). */
        val ORDER: Comparator<RemoteEntry> = Comparator { a, b ->
            when {
                a.isDirectory != b.isDirectory -> if (a.isDirectory) -1 else 1
                else -> compareNames(a.name, b.name)
            }
        }
    }
}

/** The application's cache and local copies of device files (shared by every project window). */
@Service(Service.Level.APP)
class DeviceFilesService(devices: AutoJs6DeviceService, copiesRoot: Path) : Disposable {

    constructor() : this(AutoJs6DeviceService.getInstance(), RemoteCopies.defaultRoot())

    val cache: DeviceFileCache = DeviceFileCache(devices, this)

    val copies: RemoteCopies = RemoteCopies(copiesRoot)

    val remoteFiles: RemoteFiles = RemoteFiles(cache, copies, this)

    val ops: RemoteFileOps = RemoteFileOps(cache, remoteFiles)

    val transfers: RemoteTransfers = RemoteTransfers(cache)

    override fun dispose() = Unit

    companion object {
        fun getInstance(): DeviceFilesService = ApplicationManager.getApplication().getService(DeviceFilesService::class.java)
    }
}
