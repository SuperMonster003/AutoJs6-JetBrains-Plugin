// Host helper of RealDeviceE3Test (JetBrains plugin P2, E3). Run by RunIntentActivity from the host's files directory
// (a debuggable host) or from the shared Download folder (a release host);
// prints one marker line per action to logcat. No tokens or ids are printed.
let host = org.autojs.autojs.AutoJs.getInstance();
let getters = host.getClass().getMethods();
let svc = null;
for (let i = 0; i < getters.length; i++) {
    // AutoJs.devPluginService is Kotlin internal: the getter name carries the module suffix.
    if (String(getters[i].getName()).indexOf('getDevPluginService') === 0) svc = getters[i].invoke(host);
}
let Keys = org.autojs.autojs.core.pref.keys.ConnectionKeys;
let Client = org.autojs.autojs.pluginclient.JsonSocketClient;
let mode = '%MODE%', arg = '%ARG%', arg2 = '%ARG2%';
let out = function (s) { console.log('%MARKER% ' + s); };
if (mode === 'state') {
    out('state server=' + svc.isServerSocketConnected() + ' normally=' + svc.isServerSocketNormallyClosed()
        + ' discovery=' + Keys.SERVER_MODE_LAN_DISCOVERY.get() + ' client=' + svc.isJsonSocketClientConnected()
        + ' clientNormally=' + Client.Companion.isClientSocketNormallyClosed());
} else if (mode === 'server-start') {
    if (arg !== '') Keys.SERVER_MODE_LAN_DISCOVERY.set(arg === 'true');
    if (!svc.isServerSocketConnected()) {
        svc.enableLocalServer().subscribe(function () {}, function (e) { out('error ' + e); });
    }
    let deadline = Date.now() + 10000;
    while (!svc.isServerSocketConnected() && Date.now() < deadline) sleep(200);
    out('server-start listening=' + svc.isServerSocketConnected() + ' discovery=' + Keys.SERVER_MODE_LAN_DISCOVERY.get());
} else if (mode === 'server-stop') {
    svc.disconnectJsonSocketServer();
    svc.setServerSocketNormallyClosed(arg === 'true');
    if (arg2 !== '') Keys.SERVER_MODE_LAN_DISCOVERY.set(arg2 === 'true');
    out('server-stop listening=' + svc.isServerSocketConnected());
} else if (mode === 'client') {
    if (arg2 !== '') {
        // What scanning the QR code does: the next connection to that host (arg is host:port) carries the one-time token.
        let qrHost = arg.lastIndexOf(':') > 0 ? arg.substring(0, arg.lastIndexOf(':')) : arg;
        org.autojs.autojs.pluginclient.DevPluginService.Companion.setPendingQrToken(new kotlin.Pair(qrHost, arg2));
    }
    svc.connectToRemoteServer(context, arg, false).subscribe(function () {}, function (e) { out('error ' + e); });
    out('client started');
} else if (mode === 'client-stop') {
    // Also silences the reconnector that a bye(shutdown) leaves running.
    svc.disconnectJsonSocketClient();
    out('client-stop client=' + svc.isJsonSocketClientConnected());
} else if (mode === 'client-normally') {
    Client.Companion.setClientSocketNormallyClosed(arg === 'true');
    out('client-normally ' + Client.Companion.isClientSocketNormallyClosed());
} else if (mode === 'plugin-enable' || mode === 'plugin-restore') {
    // DebugRealDeviceE3Test (3-Probe P9.2): a new install is switched off in Plugin Center. plugin-enable (arg: package)
    // switches it on and prints the saved choice before ("none" when there was none); plugin-restore (arg2: that choice)
    // puts it back. Like check_p33_real_host.py of 3-Probe.
    let store = org.autojs.autojs.core.plugin.center.PluginEnableStore.INSTANCE;
    let prefs = context.getSharedPreferences('plugin_center_enable_state', 0);
    let key = 'key_$_enabled_plugin_$_' + arg;
    if (mode === 'plugin-enable') {
        let previous = prefs.contains(key) ? String(prefs.getBoolean(key, false)) : 'none';
        store.setEnabled(context, arg, true);
        out('plugin-enable previous=' + previous + ' enabled=' + store.isEnabled(context, arg, false));
    } else {
        if (arg2 === 'none') prefs.edit().remove(key).commit();
        else if (arg2 !== '') store.setEnabled(context, arg, arg2 === 'true');
        out('plugin-restore saved=' + prefs.contains(key) + ' enabled=' + store.isEnabled(context, arg, false));
    }
} else if (mode === 'plugin-wake') {
    // DebugRealDeviceE3Test: a new install is in the stopped state, which AutoJs6 reports as "activation_required".
    // Its wake activity (arg: package) needs org.autojs.permission.PLUGIN, which AutoJs6 holds and adb shell does not.
    let intent = new android.content.Intent('org.autojs.plugin.action.WAKE');
    intent.addCategory(android.content.Intent.CATEGORY_DEFAULT);
    intent.setPackage(arg);
    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
    context.startActivity(intent);
    out('plugin-wake started');
} else if (mode === 'plugin-center') {
    // DebugStoppedProbeRealDeviceE3Test (3-Probe N1): what the hint of the IDE asks for. Opening the plugin center of
    // AutoJs6 ends the stopped state of a new install; the activity is not exported, so it is started from AutoJs6.
    let intent = new android.content.Intent();
    intent.setClassName(context, 'org.autojs.autojs.core.plugin.center.PluginCenterActivity');
    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
    context.startActivity(intent);
    out('plugin-center started');
} else if (mode === 'debug-state' || mode === 'debug-stop') {
    // The debugging service switch of AutoJs6 (DebugAdapterOwner): its state, or switched off (then STOPPED is expected).
    let owner = org.autojs.autojs.app.tool.DebugAdapterOwner.Companion.get(context);
    if (mode === 'debug-stop') {
        owner.disconnect();
        let deadline = Date.now() + 10000;
        while (String(owner.getState().getValue().getState()) !== 'STOPPED' && Date.now() < deadline) sleep(200);
    }
    out(mode + ' ' + owner.getState().getValue().getState());
} else if (mode === 'project-caches') {
    // Folders of the project cache (run_project unpacks there) whose project.json names arg; arg2 'remove' deletes them.
    let root = new java.io.File(context.getCacheDir(), 'remote_project');
    let dirs = root.listFiles() || [];
    let found = 0, removed = 0;
    for (let i = 0; i < dirs.length; i++) {
        let json = new java.io.File(dirs[i], 'project.json');
        if (!json.isFile() || String(files.read(json.getPath())).indexOf(arg) < 0) continue;
        found++;
        if (arg2 === 'remove' && files.removeDir(dirs[i].getPath())) removed++;
    }
    out('project-caches ' + found + ' removed=' + removed);
} else if (mode === 'scripts' || mode === 'stop-others') {
    // DebugRealDeviceE3Test: how many other scripts run (the run stops its leftovers only when none ran before it).
    let me = engines.myEngine(), count = 0;
    engines.all().forEach(function (e) {
        if (e !== me) {
            if (mode === 'stop-others') e.forceStop();
            count++;
        }
    });
    out(mode + ' others=' + count);
}
