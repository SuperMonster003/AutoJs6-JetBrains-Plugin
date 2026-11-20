// Host helper of RealDeviceE3Test (JetBrains plugin P2, E3). Run by RunIntentActivity from the host's files directory;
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
}
