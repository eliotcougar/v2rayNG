package com.v2ray.ang.core

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.ResultReceiver
import android.os.PowerManager
import android.system.OsConstants
import androidx.core.content.ContextCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.contracts.IDialerService
import com.v2ray.ang.contracts.ServiceControl
import com.v2ray.ang.dto.ConnectionTestResult
import com.v2ray.ang.dto.CoreUrlDownloadRequest
import com.v2ray.ang.dto.ConfigResult
import com.v2ray.ang.dto.OutboundTrafficStat
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.BrowserDialerMode
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.delay
import com.v2ray.ang.extension.isNotNullEmpty
import com.v2ray.ang.extension.serializable
import com.v2ray.ang.handler.CoreAssetDownloadLease
import com.v2ray.ang.handler.CoreDownloadManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.NotificationManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.handler.SpeedtestManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.service.DialerNativeService
import com.v2ray.ang.service.DialerWebviewService
import com.v2ray.ang.service.NetworkIdentityResolver
import com.v2ray.ang.service.NetworkMonitor
import com.v2ray.ang.shizuku.TetheringCoreLifecycle
import com.v2ray.ang.shizuku.TetheringCoreSync
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.jvm.Volatile
import libv2ray.AssetDownloadObserver
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.ProcessFinder
import java.lang.ref.SoftReference
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

object CoreServiceManager {

    private const val POLICY_ROUTE_POLL_INTERVAL_MS = 500L
    private const val ACTIVE_OUTBOUND_POLL_INTERVAL_MS = 1000L

    private val coreController: CoreController = CoreNativeManager.newCoreController(CoreCallback())
    private val mMsgReceive = ReceiveMessageHandler()
    private val screenStateReceiver = ScreenStateReceiver()
    private var urlDownloadScope: CoroutineScope? = null
    private var currentConfig: ProfileItem? = null
    private var currentProfileId = ""
    private var processFinder: XrayProcessFinder? = null
    private var browserDialer: IDialerService? = null
    @Volatile private var networkMonitor: NetworkMonitor? = null
    private var receiverContext: Context? = null
    private val connectionTestScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val coreLifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val xhttpWakeRefresh = XhttpWakeRefresh()
    private val stopping = AtomicBoolean(false)
    private val restartStopFeedback = RestartStopFeedback<Service>()

    @Volatile private var runningProfileGuid = ""
    private val networkResetMutex = Mutex()
    private val coreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var policyRoutePollJob: Job? = null
    private var activeOutboundPollJob: Job? = null
    private val networkTransitions = AtomicInteger(0)
    private val coreRecoveryEnabled = AtomicBoolean(false)
    private val primaryPolicyBalancerAvailable = AtomicBoolean(false)
    private val activeOutboundUpdatesEnabled = AtomicBoolean(false)

    var serviceControl: SoftReference<ServiceControl>? = null
        set(value) {
            if (field?.get() !== value?.get()) xhttpWakeRefresh.stop()
            field = value
            val service = value?.get()?.getService()
            CoreNativeManager.initCoreEnv(service)
            if (service != null && processFinder == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                processFinder = XrayProcessFinder(service)
                coreController.registerProcessFinder(processFinder)
            }
        }

    /**
     * Checks if the V2Ray service is running.
     * @return True if the service is running, false otherwise.
     */
    fun isRunning() = coreController.isRunning

    /**
     * Sequentially closes and recreates the only Xray instance in this process
     * after Android changes the selected underlay. The owning service and any
     * VPN interface remain active, and unchanged upstream process-global state
     * never overlaps two live instances.
     */
    private fun resetCoreNetworkState(
        service: Service,
        newNetworkKey: String,
        newNetworkHandle: Long,
    ) {
        networkTransitions.incrementAndGet()
        PolicyRouteCache.setCurrentNetwork(newNetworkKey, newNetworkHandle)
        if (!coreController.isRunning) {
            networkTransitions.decrementAndGet()
            return
        }

        val profileGuid = runningProfileGuid
        val transitionSnapshot = PolicyRouteCache.snapshot()
        coreScope.launch {
            networkResetMutex.withLock {
                try {
                    val currentTransition = PolicyRouteCache.snapshot()
                    if (!coreRecoveryEnabled.get() ||
                        runningProfileGuid != profileGuid ||
                        currentTransition.generation != transitionSnapshot.generation ||
                        currentTransition.networkHandle != transitionSnapshot.networkHandle ||
                        !coreController.isRunning
                    ) {
                        LogUtil.i(AppConfig.TAG, "StartCore-Manager: Superseded network recovery skipped")
                        return@withLock
                    }
                    val currentHasPrimaryBalancer = primaryPolicyBalancerAvailable.get()
                    val refreshedConfig = buildRefreshedCoreConfig(service, profileGuid)
                    val latestTransition = PolicyRouteCache.snapshot()
                    if (!coreRecoveryEnabled.get() ||
                        runningProfileGuid != profileGuid ||
                        latestTransition.generation != transitionSnapshot.generation ||
                        latestTransition.networkHandle != transitionSnapshot.networkHandle ||
                        !coreController.isRunning
                    ) {
                        LogUtil.i(AppConfig.TAG, "StartCore-Manager: Superseded network recovery skipped")
                        return@withLock
                    }
                    val nextHasPrimaryBalancer = refreshedConfig?.hasPrimaryBalancer
                        ?: currentHasPrimaryBalancer
                    connectionTestScope.coroutineContext.cancelChildren()
                    val restoredObservers = coreController.resetNetworkStateWithConfigAndObservatoryState(
                        refreshedConfig?.content.orEmpty(),
                        latestTransition.networkKey.orEmpty(),
                        newNetworkHandle,
                    )
                    // Stop invalidates this owner before waiting for the native reset mutex.
                    if (!coreRecoveryEnabled.get() || runningProfileGuid != profileGuid || !coreController.isRunning) {
                        return@withLock
                    }
                    primaryPolicyBalancerAvailable.set(nextHasPrimaryBalancer)
                    reconcilePolicyRouteTracking()
                    serviceControl?.get()?.let {
                        emitActiveOutbound(it, if (nextHasPrimaryBalancer) currentPrimaryBalancerTarget() else "")
                    }
                    LogUtil.i(
                        AppConfig.TAG,
                        "StartCore-Manager: Core network state reset; restored $restoredObservers observer snapshots",
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (coreController.isRunning) {
                        LogUtil.e(
                            AppConfig.TAG,
                            "StartCore-Manager: Core network reset failed; continuing with the running core",
                            e,
                        )
                    } else {
                        coreRecoveryEnabled.set(false)
                        primaryPolicyBalancerAvailable.set(false)
                        stopPolicyRoutePolling()
                        stopActiveOutboundPolling()
                        LogUtil.e(
                            AppConfig.TAG,
                            "StartCore-Manager: Core network reset and recovery failed; keeping traffic fail-closed",
                            e,
                        )
                        getService()?.let { service ->
                            val message = service.getString(R.string.notification_core_recovery_failed)
                            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, message)
                            NotificationManager.showCoreFailure(message)
                        }
                    }
                }
            }
        }.invokeOnCompletion {
            if (networkTransitions.decrementAndGet() == 0 && isPolicyRouteTrackingActive()) {
                refreshFreshPolicyRoute()
            }
        }
    }

    private fun buildRefreshedCoreConfig(service: Service, profileGuid: String): ConfigResult? {
        return try {
            val result = CoreConfigManager.getV2rayConfig(service, profileGuid)
            if (result.status && result.content.isNotBlank()) {
                result
            } else {
                LogUtil.w(
                    AppConfig.TAG,
                    "StartCore-Manager: Keeping the running configuration because refresh failed: " +
                        result.errorMessage.ifBlank { "generated configuration is empty" },
                )
                null
            }
        } catch (e: Exception) {
            LogUtil.w(
                AppConfig.TAG,
                "StartCore-Manager: Keeping the running configuration because refresh failed",
                e,
            )
            null
        }
    }

    private fun updateCoreNetworkIdentity(newNetworkKey: String, newNetworkHandle: Long) {
        val previous = PolicyRouteCache.snapshot()
        if (previous.networkKey == newNetworkKey && previous.networkHandle == newNetworkHandle) return
        PolicyRouteCache.setCurrentNetwork(newNetworkKey, newNetworkHandle)
        val snapshot = PolicyRouteCache.snapshot()
        val profileGuid = runningProfileGuid
        if (coreController.isRunning && coreRecoveryEnabled.get()) {
            coreScope.launch {
                networkResetMutex.withLock {
                    if (!coreRecoveryEnabled.get() || runningProfileGuid != profileGuid ||
                        !PolicyRouteCache.isCurrent(snapshot) || !coreController.isRunning || networkTransitions.get() != 0
                    ) return@withLock
                    try {
                        coreController.updateNetworkIdentity(newNetworkKey, newNetworkHandle)
                        refreshFreshPolicyRoute()
                    } catch (e: Exception) {
                        LogUtil.w(AppConfig.TAG, "StartCore-Manager: Underlay identity update failed for profile $profileGuid", e)
                    }
                }
            }
        }
    }

    private fun isPolicyRouteTrackingActive() =
        coreRecoveryEnabled.get() && primaryPolicyBalancerAvailable.get()

    private fun currentPrimaryBalancerTarget(): String {
        if (!isPolicyRouteTrackingActive()) return ""
        return try {
            coreController.getBalancerPrincipleTarget(AppConfig.TAG_BALANCER)
        } catch (e: Exception) {
            LogUtil.d(AppConfig.TAG, "Primary policy route unavailable: ${e.message}")
            ""
        }
    }

    private fun refreshFreshPolicyRoute() {
        if (!isPolicyRouteTrackingActive()) return
        val cacheSnapshot = PolicyRouteCache.snapshot()
        rememberFreshPolicyRoute(currentPrimaryBalancerTarget(), cacheSnapshot)
    }

    private fun startPolicyRoutePolling() {
        policyRoutePollJob?.cancel()
        if (!isPolicyRouteTrackingActive()) {
            policyRoutePollJob = null
            return
        }
        policyRoutePollJob = coreScope.launch {
            var lastTarget = ""
            while (isPolicyRouteTrackingActive()) {
                if (coreController.isRunning && networkTransitions.get() == 0) {
                    val target = currentPrimaryBalancerTarget()
                    if (target.isNotBlank() && target != lastTarget) {
                        if (rememberFreshPolicyRoute(target)) {
                            lastTarget = target
                        }
                    }
                }
                delay(POLICY_ROUTE_POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopPolicyRoutePolling() {
        policyRoutePollJob?.cancel()
        policyRoutePollJob = null
    }

    private fun rememberFreshPolicyRoute(
        target: String?,
        cacheSnapshot: PolicyRouteCache.Snapshot = PolicyRouteCache.snapshot(),
    ): Boolean {
        if (!isPolicyRouteTrackingActive() || networkTransitions.get() != 0 || target.isNullOrBlank()) return false
        val profileGuid = runningProfileGuid
        if (PolicyRouteCache.rememberCurrent(cacheSnapshot, profileGuid, target)) {
            serviceControl?.get()?.let { emitActiveOutbound(it, target) }
            LogUtil.i(AppConfig.TAG, "Policy route cache accepted fresh observatory target")
            return true
        }
        return false
    }

    private fun reconcilePolicyRouteTracking() {
        if (isPolicyRouteTrackingActive()) {
            startPolicyRoutePolling()
            if (activeOutboundUpdatesEnabled.get()) {
                startActiveOutboundPolling()
            }
        } else {
            stopPolicyRoutePolling()
            stopActiveOutboundPolling()
        }
    }

    /**
     * Gets the name of the currently running server.
     * @return The name of the running server.
     */
    fun getRunningServerName() = currentConfig?.remarks.orEmpty()

    private fun setActiveOutboundUpdatesEnabled(enabled: Boolean) {
        activeOutboundUpdatesEnabled.set(enabled)
        if (enabled && isPolicyRouteTrackingActive()) {
            startActiveOutboundPolling()
        } else {
            stopActiveOutboundPolling()
        }
    }

    private fun currentActiveOutbound() = currentPrimaryBalancerTarget()

    private fun emitActiveOutbound(serviceControl: ServiceControl, target: String) {
        MessageHelper.sendMsg2UI(
            serviceControl.getService(),
            AppConfig.MSG_ACTIVE_OUTBOUND_CHANGED,
            target,
        )
    }

    private fun emitCurrentActiveOutbound(serviceControl: ServiceControl) {
        emitActiveOutbound(serviceControl, currentActiveOutbound())
    }

    private fun startActiveOutboundPolling() {
        if (!coreController.isRunning || !isPolicyRouteTrackingActive() ||
            activeOutboundPollJob?.isActive == true
        ) return

        activeOutboundPollJob?.cancel()
        activeOutboundPollJob = coreScope.launch {
            var lastTarget: String? = null
            while (coreController.isRunning && activeOutboundUpdatesEnabled.get() &&
                isPolicyRouteTrackingActive()
            ) {
                val target = currentActiveOutbound()
                if (target != lastTarget) {
                    serviceControl?.get()?.let { emitActiveOutbound(it, target) }
                    lastTarget = target
                }
                delay(ACTIVE_OUTBOUND_POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopActiveOutboundPolling() {
        activeOutboundPollJob?.cancel()
        activeOutboundPollJob = null
    }

    /**
     * Refer to the official documentation for [registerReceiver](https://developer.android.com/reference/androidx/core/content/ContextCompat#registerReceiver(android.content.Context,android.content.BroadcastReceiver,android.content.IntentFilter,int):
     * `registerReceiver(Context, BroadcastReceiver, IntentFilter, int)`.
     * Starts the V2Ray core service. VPN preparation runs only after admission and port selection.
     */
    fun startCoreLoop(prepareVpn: (() -> ParcelFileDescriptor)?): Boolean {
        if (isRunning()) {
            LogUtil.w(AppConfig.TAG, "StartCore-Manager: Core already running")
            return false
        }

        val service = getService()
        if (service == null) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Service is null")
            return false
        }

        return TetheringCoreLifecycle.runLaunch(service, permit = { !isRunning() }) { attempt ->
            try {
                doStartCoreLoop(service, prepareVpn, attempt)
                true
            } catch (e: Exception) {
                TetheringCoreLifecycle.ifCurrent(attempt) {
                    val message = e.message?.takeUnless { it.isBlank() } ?: e.javaClass.simpleName
                    LogUtil.e(AppConfig.TAG, "StartCore-Manager: $message", e)
                    if (attempt != null) TetheringCoreSync.onStartFailed(service, message)
                    releaseCoreResources(service, "start-failure", awaitNativeStop = attempt != null)
                    unregisterCoreReceiver(service, "start-failure")
                    MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, message)
                    NotificationManager.cancelNotification()
                }
                false
            }
        }
    }

    @Throws(Exception::class)
    private fun doStartCoreLoop(service: Service, prepareVpn: (() -> ParcelFileDescriptor)?, attempt: Long?) {
        TetheringCoreLifecycle.requireCurrent(attempt) {
            registerCoreReceiver(TetheringCoreLifecycle.receiverContext(service))
            // Select once, before the VPN builder and HEV read the port. Reloads reuse it.
            SettingsManager.refreshRuntimeSocksPort()
            urlDownloadScope?.cancel()
            urlDownloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        }
        val vpnInterface = prepareVpn?.invoke()
        launchCore(service, vpnInterface, attempt)
        TetheringCoreLifecycle.requireCurrent(attempt) {
            xhttpWakeRefresh.start { retireXHTTPClientsAfterDeviceIdle(service) }
            startNetworkMonitor(service)
        }
    }

    @Throws(Exception::class)
    private fun launchCore(service: Service, vpnInterface: ParcelFileDescriptor?, attempt: Long?, isReload: Boolean = false) {
        val guid = MmkvManager.getSelectServer() ?: error("No server selected")
        val config = MmkvManager.decodeServerConfig(guid) ?: error("Failed to decode server config")

        LogUtil.i(AppConfig.TAG, "StartCore-Manager: Starting core loop for ${config.remarks}")
        val result = CoreConfigManager.getV2rayConfig(service, guid)
        if (!result.status) {
            error(result.errorMessage.ifBlank { "Failed to get V2Ray config" })
        }

        val usesHevTun = SettingsManager.isUsingHevTun()
        var tunFd = vpnInterface?.fd ?: 0
        val dialerMode = BrowserDialerMode.from(config.browserDialerMode)
        val dialerAddr = if (dialerMode != null) {
            "127.0.0.1:${Utils.findRandomFreePort()}"
        } else {
            ""
        }
        if (usesHevTun) {
            tunFd = 0
        }

        TetheringCoreLifecycle.requireCurrent(attempt) {
            currentProfileId = guid
            currentConfig = config
            NotificationManager.showNotification(currentConfig)
            if (dialerAddr.isNotNullEmpty()) {
                CoreNativeManager.reconcileBrowserDialer(dialerAddr)
            }
        }
        runningProfileGuid = guid
        primaryPolicyBalancerAvailable.set(result.hasPrimaryBalancer)
        coreRecoveryEnabled.set(true)
        try {
            coreController.startLoop(result.content, tunFd)
        } catch (e: Exception) {
            coreRecoveryEnabled.set(false)
            primaryPolicyBalancerAvailable.set(false)
            runningProfileGuid = ""
            throw e
        }

        if (!isRunning()) {
            coreRecoveryEnabled.set(false)
            primaryPolicyBalancerAvailable.set(false)
            runningProfileGuid = ""
            error("Core failed to start")
        }

        TetheringCoreLifecycle.requireCurrent(attempt) {
            if (isPolicyRouteTrackingActive()) coreScope.launch { refreshFreshPolicyRoute() }
            reconcilePolicyRouteTracking()
            if (browserDialer != null) {
                browserDialer!!.stop()
                browserDialer = null
            }
            when (dialerMode) {
                BrowserDialerMode.OKHTTP -> {
                    browserDialer = DialerNativeService()
                    browserDialer!!.start(service, dialerAddr)
                }

                BrowserDialerMode.WEBVIEW -> {
                    browserDialer = DialerWebviewService()
                    browserDialer!!.start(service, dialerAddr)
                }

                else -> {}
            }
            if (attempt != null) TetheringCoreSync.onStarted(service, guid, config.remarks.orEmpty(), result.content, usesHevTun)
            if (!isReload) {
                MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_SUCCESS, config.remarks.orEmpty())
            }
            NotificationManager.startSpeedNotification()
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: Core started successfully")
        }
    }

    /**
     * Stops the V2Ray core service.
     * Unregisters the service receiver, stops notifications, and shuts down plugins.
     */
    fun stopCoreLoop() = TetheringCoreLifecycle.withLaunchLock {
        urlDownloadScope?.cancel()
        urlDownloadScope = null
        connectionTestScope.coroutineContext.cancelChildren()
        val service = getService()
        if (service == null) {
            TetheringCoreLifecycle.clearLaunch()
            return@withLaunchLock
        }
        if (!stopping.compareAndSet(false, true)) return@withLaunchLock
        val announce = restartStopFeedback.shouldAnnounceStop(service)
        val wasRunning = networkTransitions.get() != 0 || isRunning()
        val awaitNativeStop = TetheringCoreLifecycle.onStopping(service)
        val teardown = releaseCoreResources(service, "stop", awaitNativeStop)
        NotificationManager.cancelNotification()
        val protectedRestart = TetheringCoreLifecycle.onStopped(service, teardown)
        if (!protectedRestart) unregisterCoreReceiver(service, "stop")
        coreLifecycleScope.launch {
            try {
                teardown?.join()
                if (!isRunning() && announce && !protectedRestart) {
                    val event = if (wasRunning) AppConfig.MSG_STATE_STOP_SUCCESS else AppConfig.MSG_STATE_NOT_RUNNING
                    MessageHelper.sendMsg2UI(service, event, "")
                }
            } finally {
                stopping.set(false)
            }
        }
    }

    private fun registerCoreReceiver(context: Context) {
        if (receiverContext != null) return
        val coreFilter = IntentFilter(AppConfig.BROADCAST_ACTION_SERVICE)
        val systemFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        }
        ContextCompat.registerReceiver(context, mMsgReceive, coreFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            ContextCompat.registerReceiver(context, screenStateReceiver, systemFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (error: Exception) {
            context.unregisterReceiver(mMsgReceive)
            throw error
        }
        receiverContext = context
    }

    private fun unregisterCoreReceiver(service: Service, phase: String) {
        val context = receiverContext ?: return
        receiverContext = null
        runCatching { context.unregisterReceiver(screenStateReceiver) }
            .onFailure { LogUtil.e(AppConfig.TAG, "Core lifecycle: unregister screen receiver", it) }
        runCatching { context.unregisterReceiver(mMsgReceive) }
            .onFailure {
                LogUtil.e(
                    AppConfig.TAG,
                    "Core lifecycle failure: mode=${service.javaClass.simpleName} phase=$phase " +
                        "profileId=$currentProfileId operation=unregister receiver",
                    it,
                )
            }
    }

    private fun releaseCoreResources(service: Service, phase: String, awaitNativeStop: Boolean): Deferred<Unit>? {
        xhttpWakeRefresh.stop()
        coreRecoveryEnabled.set(false)
        primaryPolicyBalancerAvailable.set(false)
        stopActiveOutboundPolling()
        stopPolicyRoutePolling()
        PolicyRouteCache.clear()
        runningProfileGuid = ""
        coreScope.coroutineContext.cancelChildren()
        urlDownloadScope?.cancel()
        urlDownloadScope = null
        networkMonitor?.unregister()
        networkMonitor = null
        val teardown = stopNativeCoreAsync(service, phase, awaitNativeStop)
        CoreNativeManager.reconcileBrowserDialer("")
        runCatching { browserDialer?.stop() }
            .onFailure {
                LogUtil.e(
                    AppConfig.TAG,
                    "Core lifecycle failure: mode=${service.javaClass.simpleName} phase=$phase " +
                        "profileId=$currentProfileId operation=stop browser dialer",
                    it,
                )
            }
        browserDialer = null
        return teardown
    }

    private fun stopNativeCoreAsync(service: Service, phase: String, awaitNativeStop: Boolean): Deferred<Unit>? {
        val profileId = currentProfileId
        fun logFailure(error: Throwable) = LogUtil.e(
            AppConfig.TAG,
            "Core lifecycle failure: mode=${service.javaClass.simpleName} phase=$phase " +
                "profileId=$profileId operation=stop native core",
            error,
        )
        // A handover temporarily clears IsRunning inside the native lifecycle lock.
        // Read the transition count first, then let StopLoop take that lock and stop the replacement.
        val needsStop = networkTransitions.get() != 0 || isRunning()
        return TetheringCoreLifecycle.scheduleNativeStop(coreLifecycleScope, needsStop, awaitNativeStop, ::logFailure) {
            coreController.stopLoop()
        }
    }

    /**
     * Subscribes to upstream network changes for whichever run mode is active.
     * All three services share this manager, so the tunnel recovers from a handover in proxy only
     * and root mode as well, not just behind the VPN interface.
     */
    private fun startNetworkMonitor(service: Service) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (networkMonitor != null) return

        val connectivity = service.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        lateinit var monitor: NetworkMonitor
        monitor = NetworkMonitor(
            connectivity = connectivity,
            includeLocationInfo = NetworkIdentityResolver.canReadWifiIdentity(service),
            onUnderlyingNetworksChanged = { networks ->
                if (networkMonitor === monitor) serviceControl?.get()?.setUnderlyingNetworks(networks)
            },
            onNetworkEvent = { event ->
                if (networkMonitor === monitor && coreRecoveryEnabled.get() && coreController.isRunning) {
                    handleNetworkEvent(service, event)
                }
            },
        )
        networkMonitor = monitor
        monitor.register()
    }

    internal fun cancelXHTTPWakeRefresh(service: Service) {
        if (getService() === service) xhttpWakeRefresh.stop()
    }

    private fun retireXHTTPClientsAfterDeviceIdle(service: Service) {
        if (getService() !== service) return
        val powerManager = service.getSystemService(PowerManager::class.java) ?: return
        if (powerManager.isDeviceIdleMode) return

        try {
            // The controller checks its running instance while holding the native lifecycle lock.
            val retired = coreController.retireXHTTPClients()
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: Retired $retired cached XHTTP clients after device idle")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: mode=${service.javaClass.simpleName}, phase=wake, " +
                    "profile=${MmkvManager.getSelectServer()}, operation=retireXHTTPClients", e)
        }
    }

    private fun handleNetworkEvent(service: Service, event: NetworkMonitor.NetworkEvent) {
        val networkHandle = event.network.networkHandle
        val resolvedKey = event.capabilities?.let { capabilities ->
            runCatching { NetworkIdentityResolver.resolve(service, capabilities) }
                .onFailure { error ->
                    LogUtil.w(AppConfig.TAG, "NetworkMonitor: Failed to resolve underlay identity", error)
                }
                .getOrNull()
        }

        if (!event.isHandover) {
            if (resolvedKey != null) {
                updateCoreNetworkIdentity(resolvedKey, networkHandle)
            }
            return
        }

        // Capabilities normally arrive before the one-second debounce expires. A handle-scoped
        // fallback still guarantees recovery without accidentally borrowing another network's
        // cached route if Android withholds them.
        val newNetworkKey = resolvedKey ?: "network:$networkHandle"
        LogUtil.i(
            AppConfig.TAG,
            "NetworkMonitor: Recovering core on ${newNetworkKey.substringBefore(':')} handover",
        )
        resetCoreNetworkState(service, newNetworkKey, networkHandle)
    }

    /**
     * Queries and resets all outbound traffic counters in one core call.
     * Go side format: tag,direction,value;tag,direction,value;
     */
    fun queryAllOutboundTrafficStats(): List<OutboundTrafficStat> {
        // The stats manager is gone once the core stops, querying it then reaches into freed state.
        if (!isRunning()) return emptyList()

        val payload = coreController.queryAllOutboundTrafficStats()

        val result = ArrayList<OutboundTrafficStat>()

        payload.split(';').forEach { entry ->
            if (entry.isBlank()) return@forEach

            val parts = entry.split(',', limit = 3)
            if (parts.size != 3) return@forEach

            val value = parts[2].toLongOrNull() ?: return@forEach

            result.add(
                OutboundTrafficStat(
                    tag = parts[0],
                    direction = parts[1],
                    value = value,
                )
            )
        }
//        LogUtil.d(AppConfig.TAG, "Queried outbound traffic stats: $result")
        return result
    }

    /**
     * Measures the connection delay for the current V2Ray configuration.
     * Tests with primary URL first, then falls back to alternative URL if needed.
     * Also fetches remote IP information if the delay test was successful.
     */
    private fun measureV2rayDelay(requestId: String) {
        val service = getService() ?: return
        if (!isRunning() || networkTransitions.get() != 0) {
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_CANCEL, "", requestId)
            return
        }

        connectionTestScope.coroutineContext.cancelChildren()
        connectionTestScope.launch {
            var time = -1L
            var errorStr = ""

            try {
                time = coreController.measureDelay(SettingsManager.getDelayTestUrl())
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to measure delay", e)
                errorStr = e.message?.substringAfter("\":").orEmpty()
            }
            if (time == -1L) {
                ensureActive()
                try {
                    time = coreController.measureDelay(SettingsManager.getDelayTestUrl(true))
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to measure delay", e)
                    errorStr = e.message?.substringAfter("\":").orEmpty()
                }
            }

            ensureActive()
            if (time >= 0) {
                val interim = ConnectionTestResult(time, errorStr, isFinal = false)
                if (!publishConnectionTestResult(service, requestId, interim)) return@launch
            }
            val endpoint = if (time >= 0) getConnectionTestEndpoint() else null
            val result = ConnectionTestResult(time, errorStr, endpoint?.country, endpoint?.ipAddress)
            publishConnectionTestResult(service, requestId, result)
        }.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_CANCEL, "", requestId)
            }
        }
    }

    private suspend fun publishConnectionTestResult(
        service: Service,
        requestId: String,
        result: ConnectionTestResult,
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        if (isRunning() && !stopping.get() && networkTransitions.get() == 0) {
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_RESULT, result, requestId)
            true
        } else {
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_CANCEL, "", requestId)
            false
        }
    }

    private fun getConnectionTestEndpoint() = SpeedtestManager.getRemoteIPInfo(coreController::getRoutedUrlContent)

    private fun currentOutboundTag(): String =
        if (currentConfig?.configType == EConfigType.POLICYGROUP) {
            coreController.getBalancerOutbound(AppConfig.TAG_BALANCER)
        } else {
            AppConfig.TAG_PROXY
        }

    private fun downloadUrlThroughCore(request: CoreUrlDownloadRequest, assetIsActive: (() -> Boolean)?): Pair<Int, Bundle?> {
        if (
            !isRunning() ||
            stopping.get() ||
            networkTransitions.get() != 0 ||
            !SettingsManager.shouldUseCoreForAppRequests()
        ) {
            // The daemon accepted the request. A reload or settings race must not retry it directly.
            return CoreDownloadManager.RESULT_FAILED to null
        }
        val service = getService() ?: return CoreDownloadManager.RESULT_FAILED to null
        val targetFile = CoreDownloadManager.targetFile(service, request.requestId)
            ?: return CoreDownloadManager.RESULT_FAILED to null
        targetFile.delete()

        return try {
            val tag = currentOutboundTag()
            if (assetIsActive != null) {
                coreController.downloadAssetToFile(
                    request.url, tag, request.headersJson, targetFile.absolutePath, request.timeoutMillis,
                    AssetDownloadObserver { assetIsActive() },
                )
                if (!assetIsActive()) {
                    targetFile.delete()
                    return CoreDownloadManager.RESULT_FAILED to null
                }
                return if (targetFile.isFile) Activity.RESULT_OK to null else CoreDownloadManager.RESULT_FAILED to null
            }
            val headers = coreController.downloadUrlToFileWithHeaders(
                request.url, tag, request.headersJson, targetFile.absolutePath, request.timeoutMillis
            )
            if (targetFile.isFile) {
                Activity.RESULT_OK to Bundle().apply {
                    putString(CoreUrlDownloadRequest.RESULT_HEADERS, headers)
                }
            } else {
                CoreDownloadManager.RESULT_FAILED to null
            }
        } catch (e: Exception) {
            targetFile.delete()
            LogUtil.e(AppConfig.TAG, "Failed to download URL through core", e)
            CoreDownloadManager.RESULT_FAILED to null
        }
    }

    /**
     * Gets the current service instance.
     * @return The current service instance, or null if not available.
     */
    private fun getService(): Service? {
        return serviceControl?.get()?.getService()
    }

    /**
     * Core callback handler implementation for handling V2Ray core events.
     * Handles startup, shutdown, socket protection, and status emission.
     */
    private class CoreCallback : CoreCallbackHandler {
        /**
         * Called when V2Ray core starts up.
         * @return 0 for success, any other value for failure.
         */
        override fun startup(): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback startup")
            return 0
        }

        /**
         * Called when V2Ray core shuts down.
         * @return 0 for success, any other value for failure.
         */
        override fun shutdown(): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback shutdown")
            return 0
        }

        /**
         * Called when V2Ray core emits status information.
         * @param l Status code.
         * @param s Status message.
         * @return Always returns 0.
         */
        override fun onEmitStatus(l: Long, s: String?): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback onEmitStatus $s")
            return 0
        }

        override fun onBalancerTargetChanged(balancerTag: String?, target: String?): Long {
            if (balancerTag == AppConfig.TAG_BALANCER) {
                return if (rememberFreshPolicyRoute(target)) 0 else 1
            }
            return 0
        }
    }

    /**
     * Process finder implementation for Xray core.
     * Uses ConnectivityManager to find the owning UID of a connection based on network parameters.
     */
    private class XrayProcessFinder(context: Context) : ProcessFinder {
        private val cm: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)

        override fun findProcessByConnection(network: String, srcIP: String, srcPort: Long, destIP: String, destPort: Long): Long {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1L
            if (cm == null) return -1L
            val proto = when (network) {
                "tcp" -> OsConstants.IPPROTO_TCP
                "udp" -> OsConstants.IPPROTO_UDP
                else -> return -1L
            }

            if (destIP.isBlank() || destPort == 0L) {
                LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to :$destPort, (no dest)")
                return -1L
            }

            return try {
                val uid = cm.getConnectionOwnerUid(
                    proto,
                    InetSocketAddress(srcIP, srcPort.toInt()),
                    InetSocketAddress(destIP, destPort.toInt())
                ).toLong()
                LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to $destIP:$destPort, uid=$uid")
                //LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to $destIP:$destPort, uid=$uid,${PackageUidResolver.uidToPackageName(uid.toString())}")

                uid
            } catch (_: Exception) {
                -1L
            }
        }
    }

    /**
     * App-private receiver for control messages sent to the service.
     */
    private class ReceiveMessageHandler : BroadcastReceiver() {
        /**
         * Handles received broadcast messages.
         * Processes service-control messages from another process in this app.
         * @param ctx The context in which the receiver is running.
         * @param intent The intent being received.
         */
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val serviceControl = serviceControl?.get() ?: return
            when (intent?.getIntExtra("key", 0)) {
                AppConfig.MSG_REGISTER_CLIENT -> {
                    if (isRunning()) {
                        MessageHelper.sendMsg2UI(serviceControl.getService(), AppConfig.MSG_STATE_RUNNING, "")
                        emitCurrentActiveOutbound(serviceControl)
                    } else {
                        MessageHelper.sendMsg2UI(serviceControl.getService(), AppConfig.MSG_STATE_NOT_RUNNING, "")
                    }
                }

                AppConfig.MSG_UNREGISTER_CLIENT -> {
                    // nothing to do
                }

                AppConfig.MSG_STATE_START -> {
                    // nothing to do
                }

                AppConfig.MSG_QUERY_HOTSPOT_CONFIG ->
                    TetheringCoreSync.sendCurrentSnapshot(
                        serviceControl.getService(), isRunning(), intent.getStringExtra(MessageHelper.EXTRA_REQUEST_ID),
                    )

                AppConfig.MSG_SYNC_HOTSPOT_CONFIG ->
                    TetheringCoreSync.synchronizeCurrentLaunch(serviceControl.getService())

                AppConfig.MSG_STATE_STOP -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Stop service")
                    if (!TetheringCoreLifecycle.cancelPendingRestart()) serviceControl.stopService()
                }

                AppConfig.MSG_STATE_RESTART -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Restart service")
                    // The UI and daemon run in separate processes, so acknowledge the active
                    // daemon before stopping it instead of relying on possibly stale UI state.
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK

                    val reply = goAsync()
                    val service = serviceControl.getService()
                    val protectedRestart = TetheringCoreLifecycle.restartIfNeeded(serviceControl, reply, currentProfileId) {
                        unregisterCoreReceiver(service, it)
                    }
                    if (!protectedRestart) {
                        coreLifecycleScope.launch {
                            try {
                                restartStopFeedback.requestRestartStop(service, serviceControl::stopService)
                                delay(500L)
                                LauncherManager.startService(service)
                            } finally {
                                reply.finish()
                            }
                        }
                    }
                }

                AppConfig.MSG_MEASURE_DELAY -> {
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK
                    measureV2rayDelay(intent.getStringExtra("content").orEmpty())
                }

                AppConfig.MSG_SET_ACTIVE_OUTBOUND_UPDATES -> {
                    setActiveOutboundUpdatesEnabled(intent.getStringExtra("content").toBoolean())
                }

                AppConfig.MSG_DOWNLOAD_URL -> {
                    if (!isOrderedBroadcast) return
                    val scope = urlDownloadScope ?: return
                    val request = intent.serializable<CoreUrlDownloadRequest>("content") ?: return
                    val resultReceiver = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(
                            CoreUrlDownloadRequest.EXTRA_RESULT_RECEIVER,
                            ResultReceiver::class.java,
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(CoreUrlDownloadRequest.EXTRA_RESULT_RECEIVER)
                    } ?: return
                    val assetLease = intent.extras?.getBinder(CoreUrlDownloadRequest.EXTRA_ASSET_LEASE)
                    resultCode = Activity.RESULT_OK
                    scope.launch {
                        val assetIsActive: (() -> Boolean)? = assetLease?.let { token ->
                            { isActive && CoreAssetDownloadLease.isActive(token) }
                        }
                        val (code, data) = downloadUrlThroughCore(request, assetIsActive)
                        if (assetLease == null) ensureActive()
                        resultReceiver.send(code, data)
                    }
                }
            }
        }
    }

    private class ScreenStateReceiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Screen off")
                    NotificationManager.stopSpeedNotification()
                }

                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> {
                    val powerManager = ctx?.getSystemService(PowerManager::class.java) ?: return
                    xhttpWakeRefresh.onDeviceIdleModeChanged(powerManager.isDeviceIdleMode)
                }

                Intent.ACTION_SCREEN_ON -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Screen on")
                    NotificationManager.startSpeedNotification()
                }

            }
        }
    }
}

internal suspend fun stopCoreAndConfirm(stop: suspend () -> Unit, isRunning: () -> Boolean): Boolean {
    stop()
    return !isRunning()
}

/** A restart suppresses feedback for the outgoing service's shutdown only. */
internal class RestartStopFeedback<T : Any> {
    private val restartingService = AtomicReference<T?>(null)

    fun requestRestartStop(service: T, requestStop: () -> Unit) {
        restartingService.set(service)
        try {
            requestStop()
        } catch (error: Exception) {
            restartingService.compareAndSet(service, null)
            throw error
        }
    }

    fun shouldAnnounceStop(service: T): Boolean = !restartingService.compareAndSet(service, null)
}
