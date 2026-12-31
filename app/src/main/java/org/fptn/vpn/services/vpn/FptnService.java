/*
 * FPTN Android Client
 * Copyright (C) 2026  Skokov Stanislav, Enin Sergey
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Website: https://fptn.org
 */

package org.fptn.vpn.services.vpn;

import static org.fptn.vpn.core.common.Constants.SELECTED_SERVER;
import static org.fptn.vpn.core.common.Constants.SELECTED_SERVER_ID_AUTO;
import static org.fptn.vpn.core.common.Constants.START_FROM_TILE_AUTO;
import static org.fptn.vpn.enums.ConnectionSubnets.ALL_SUBNET;
import static org.fptn.vpn.enums.ConnectionSubnets.IP_V4_PREFIX_LENGTH;
import static org.fptn.vpn.enums.ConnectionSubnets.IP_V6_PREFIX_LENGTH;
import static org.fptn.vpn.enums.ConnectionSubnets.TUN_ADDRESS;
import static org.fptn.vpn.utils.ResourcesUtils.getStringResourceByName;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.Resources;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.quicksettings.TileService;
import android.text.format.Formatter;

import androidx.annotation.NonNull;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.R;
import org.fptn.vpn.network.DomainBlocker;
import org.fptn.vpn.core.common.Constants;
import org.fptn.vpn.database.AppDatabase;
import org.fptn.vpn.database.entity.ServerEntity;
import org.fptn.vpn.enums.BypassCensorshipMethod;
import org.fptn.vpn.enums.ConnectionStrategy;
import org.fptn.vpn.enums.ConnectionState;
import org.fptn.vpn.enums.DomainCheckStrategy;
import org.fptn.vpn.enums.ModePriority;
import org.fptn.vpn.enums.NetworkType;
import org.fptn.vpn.enums.PerAppVpnMode;
import org.fptn.vpn.enums.SniSpoofingMode;
import org.fptn.vpn.services.snichecker.SniCheckerService;
import org.fptn.vpn.services.snichecker.SniCheckerServiceState;
import org.fptn.vpn.services.tile.FptnTileService;
import org.fptn.vpn.services.websocket.DnsServers;
import org.fptn.vpn.utils.AppLocaleUtils;
import org.fptn.vpn.utils.NetworkUtils;
import org.fptn.vpn.utils.NotificationUtils;
import org.fptn.vpn.utils.RemoteExclusionListSync;
import org.fptn.vpn.utils.AppRuleStore;
import org.fptn.vpn.utils.SharedPrefUtils;
import org.fptn.vpn.services.speedtest.SpeedTestResult;
import org.fptn.vpn.services.speedtest.SpeedTestUtils;
import org.fptn.vpn.ui.MainActivity;
import org.fptn.vpn.vpnclient.exception.ErrorCode;
import org.fptn.vpn.vpnclient.exception.PVNClientException;

import java.io.IOException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.net.IDN;

import kotlin.Pair;
import kotlin.Triple;
import lombok.Getter;

import org.fptn.vpn.network.DomainListIndex;
import org.fptn.vpn.network.DomainListStore;
import org.fptn.vpn.network.TrafficPolicy;
import org.fptn.vpn.network.iprouting.IpRoutingIndex;
import org.fptn.vpn.network.iprouting.IpRoutingPolicy;
import org.fptn.vpn.network.iprouting.IpRoutingStore;

@SuppressLint("VpnServicePolicy")
public class FptnService extends VpnService {
    private static final String TAG = FptnService.class.getSimpleName();
    private static volatile FptnService instance;

    public static final String ACTION_CONNECT = "FptnService:CONNECT";
    private static final String EXTRA_START_ON_BOOT = "FptnService:START_ON_BOOT";
    public static final String ACTION_DISCONNECT = "FptnService:DISCONNECT";
    public static final String ACTION_BIND = "FptnService:BIND";
    public static final String FPTN_SERVICE_POWER_LOCK = "FptnService::POWER_LOCK";

    public static final String DISCONNECT_REASON_SYSTEM_REVOKED = "reason:system_revoked";
    public static final String DISCONNECT_REASON_CLOSED_UNEXPECTEDLY = "reason:closed_unexpectedly";
    public static final String DISCONNECT_REASON_UNEXPECTED_ERROR = "reason:unexpected_error";
    public static final String DISCONNECT_REASON_NETWORK_CHANGE_BLOCKED = "reason:network_change_blocked";
    public static final String DISCONNECT_REASON_VPN_CONFLICT = "reason:vpn_conflict";
    public static final String DISCONNECT_REASON_VPN_REVOKED = "reason:vpn_revoked";

    private static final AtomicInteger activeTunInterfaces = new AtomicInteger();
    private static final long TUN_TEARDOWN_GRACE_MS = 1000L;
    private static volatile long lastTunClosedAt = 0L;

    public static boolean isOwnVpnInterfaceActive() {
        return activeTunInterfaces.get() > 0
                || (lastTunClosedAt > 0L
                && SystemClock.elapsedRealtime() - lastTunClosedAt < TUN_TEARDOWN_GRACE_MS);
    }

    static void onOwnTunEstablished() {
        activeTunInterfaces.incrementAndGet();
    }

    static void onOwnTunClosed() {
        activeTunInterfaces.updateAndGet(value -> Math.max(0, value - 1));
        lastTunClosedAt = SystemClock.elapsedRealtime();
    }

    private ParcelFileDescriptor blockingTun;
    private volatile boolean sessionEstablished = false;
    private volatile boolean coldConnectAttempt = false;
    // Set to true when Network Kill-switch triggers due to a network change (Wi-Fi <-> Mobile).
    // Makes disconnect() treat the change as involuntary → keeps the blocking TUN raised
    // until the user manually presses "Disconnect" or "Connect".
    private volatile boolean isNetworkChangeInProgress = false;

    private final AtomicReference<FptnConnection> activeConnection = new AtomicReference<>();
    private final AtomicInteger nextConnectionId = new AtomicInteger(1);
    private final AtomicInteger remainingFallbackBudget = new AtomicInteger(0);

    private ConnectivityManager.NetworkCallback networkWaitCallback;
    private volatile int pendingServerId = SELECTED_SERVER_ID_AUTO;

    private volatile DnsServers cachedDnsServers = null;
    private volatile int cachedDnsServersServerId = -1;

    private final Map<Integer, Long> bypassAddresses = new ConcurrentHashMap<>();

    private volatile boolean restoringSession = false;
    // Number of reconnect attempts on the current server during a restore episode,
    // before escalating to an all-server scan ("change server on connection loss").
    private final AtomicInteger restoreRetryCount = new AtomicInteger(0);

    // Grace period to wait for a NET_CAPABILITY_VALIDATED network after it appears,
    // before attempting a connection anyway. Kept short so we never rely on Android's
    // validation probe (which is routinely blocked in censored networks) — it is only a hint.
    private static final long VALIDATED_GRACE_PERIOD_MS = 2000L;
    // Probe cadence while WAITING_FOR_NETWORK sits on a link that was already up but never
    // validated (dead uplink / captive portal). One attempt per 10s instead of hammering the
    // reconnect loop once per second; the wait ends instantly if the network validates.
    private static final long UNVALIDATED_PROBE_DELAY_MS = 10000L;
    private final Handler restoreHandler = new Handler(Looper.getMainLooper());
    // Delayed re-check after a tracked network is lost (see onLost in registerNetworkCallback).
    private final Handler networkLostCheckHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean waitProceeded = new AtomicBoolean(false);
    // Whether WAITING_FOR_NETWORK was entered while the link was already up but unvalidated.
    // Decides how the wait callback schedules the first attempt: a network that just appeared
    // gets the short grace period, a persistently unvalidated link gets the slow probe.
    private volatile boolean waitEnteredWithUnvalidatedNetwork = false;
    private final Runnable proceedAfterGraceRunnable = this::proceedFromWait;

    // Pending Intent for launch MainActivity when notification tapped
    private PendingIntent launchMainActivityPendingIntent;

    // Pending Intent to disconnect from notification
    private PendingIntent disconnectPendingIntent;

    // Pending Intent to reconnect from notification
    private PendingIntent reconnectPendingIntent;

    private ConnectivityManager.NetworkCallback networkCallback;
    private ConnectivityManager connectivityManager;
    private volatile String pendingRevokeReason = null;
    private static volatile NotificationText lastErrorNotificationText;
    private static final String ERROR_DESCRIPTOR_RESOURCE_PREFIX = "res:";
    private static final String ERROR_DESCRIPTOR_RAW_PREFIX = "raw:";
    private volatile Context localizedContext;
    private volatile NotificationContent currentNotificationContent;
    private volatile NotificationText currentErrorNotificationText;

    @Getter
    private final MutableLiveData<FptnServiceState> serviceStateMutableLiveData = new MutableLiveData<>(FptnServiceState.INITIAL);
    @Getter
    private final MutableLiveData<Triple<String, String, Long>> speedAndDurationMutableLiveData = new MutableLiveData<>();
    private volatile long lastNotificationSpeedUpdateElapsedMs;
    @Getter
    private final MutableLiveData<Pair<Long, Long>> trafficBytesLiveData = new MutableLiveData<>(new Pair<>(0L, 0L));
    @Getter
    private final MutableLiveData<long[]> rawSpeedBpsLiveData = new MutableLiveData<>(new long[]{0L, 0L});

    @Getter
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private final ExecutorService disconnectExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fptn-disconnect");
        t.setDaemon(true);
        return t;
    });
    private final Object disconnectLock = new Object();
    private final Object connectionLock = new Object();
    private long connectionEpoch = 0;
    // True from ACTION_CONNECT (or a system restart) until disconnect begins. Prevents a
    // network callback / delayed retry racing with disconnect from starting a new session
    // after the user already stopped the VPN.
    private volatile boolean connectionRequested = false;
    private PowerManager.WakeLock wakeLock;
    private SharedPreferences.OnSharedPreferenceChangeListener keepDeviceAwakePrefListener;

    private Observer<FptnServiceState> serviceStateObserver;

    private AppDatabase appDatabase;

    /**
     * LocalBinder - just the way to give HomeActivity link on FptnService object
     */
    private final IBinder binder = new LocalBinder();
    private volatile Future<?> submittedConnectionAttempt;

    public static void bindService(Context context, ServiceConnection connection) {
        Intent intent = new Intent(context, FptnService.class);
        intent.setAction(ACTION_BIND);
        context.bindService(intent, connection, BIND_AUTO_CREATE);
    }

    public class LocalBinder extends Binder {
        public FptnService getService() {
            return FptnService.this;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }
    /* binder part END */

    public boolean isActiveConnection(FptnConnection connection) {
        return activeConnection.get() == connection;
    }

    public void updateSpeedInfo(String downloadSpeed, String uploadSpeed, long duration, long totalDownload, long totalUpload, long downloadBps, long uploadBps) {
        if (serviceStateMutableLiveData.getValue().getConnectionState() == ConnectionState.CONNECTED) {
            boolean showSpeed = SharedPrefUtils.getShowSpeedInNotification(getApplication());
            boolean showTraffic = SharedPrefUtils.getShowTrafficInNotification(getApplication());
            if (showSpeed || showTraffic) {
                PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
                boolean screenInteractive = powerManager == null || powerManager.isInteractive();
                long nowElapsed = SystemClock.elapsedRealtime();
                if (screenInteractive || nowElapsed - lastNotificationSpeedUpdateElapsedMs >= 5000L) {
                    lastNotificationSpeedUpdateElapsedMs = nowElapsed;
                    String serverInfo = getActionConnectServerInfo();
                    updateNotificationWithMessage(
                            context -> String.format("%s %s", context.getString(R.string.connected_to), serverInfo),
                            context -> {
                                StringBuilder message = new StringBuilder();
                                if (showSpeed) {
                                    message.append(String.format(context.getString(R.string.download_upload_speed_pattern), downloadSpeed, uploadSpeed));
                                }
                                if (showTraffic) {
                                    if (message.length() > 0) {
                                        message.append("\n");
                                    }
                                    message.append(String.format(context.getString(R.string.download_upload_traffic_pattern),
                                            Formatter.formatFileSize(context, totalDownload),
                                            Formatter.formatFileSize(context, totalUpload)));
                                }
                                return message.toString();
                            }
                    );
                }
            }

            speedAndDurationMutableLiveData.postValue(new Triple<>(downloadSpeed, uploadSpeed, duration));
            trafficBytesLiveData.postValue(new Pair<>(totalDownload, totalUpload));
            rawSpeedBpsLiveData.postValue(new long[]{downloadBps, uploadBps});
        }
    }

    public void disconnectSilently(int senderConnectionId) {
        FptnConnection current = activeConnection.get();
        if (current == null || current.getConnectionId() != senderConnectionId) {
            return;
        }
        XLog.tag(TAG).w("DISCONNECT REASON: silent disconnect requested [connectionId=%d] — TUN gone or foreign VPN detected", senderConnectionId);
        disconnectExecutor.submit(() -> disconnect(null, DISCONNECT_REASON_VPN_CONFLICT));
    }

    public void sendExceptionToService(PVNClientException exception, int senderConnectionId) {
        FptnConnection current = activeConnection.get();
        if (current == null || current.getConnectionId() != senderConnectionId) {
            XLog.tag(TAG).d("Ignoring stale exception [from=id%d, active=%s, code=%s]",
                    senderConnectionId,
                    current != null ? String.valueOf(current.getConnectionId()) : "none",
                    exception.errorCode);
            return;
        }
        if (Objects.equals(exception.errorCode, ErrorCode.FALLBACK_TO_ALL_SERVERS)) {
            submitFallbackAttempt(currentConnectionEpoch());
            return;
        }
        if (restoringSession && Objects.equals(exception.errorCode, ErrorCode.CONNECT_TO_SERVER_ERROR)) {
            int failedServerId = current.getServerEntity().getId();
            // Network dropped again — stay in the waiting loop rather than giving up. A link that
            // is up but unvalidated counts as down too: the session just failed on it, and probing
            // a dead uplink once per second is what produced endless "attempt N" notifications.
            if (!NetworkUtils.isOnline(connectivityManager) || !NetworkUtils.isNetworkValidated(connectivityManager)) {
                XLog.tag(TAG).i("Reconnect couldn't re-establish, network unusable [server=%d, online=%b, validated=%b] — waiting",
                        failedServerId,
                        NetworkUtils.isOnline(connectivityManager),
                        NetworkUtils.isNetworkValidated(connectivityManager));
                enterWaitingForNetwork(failedServerId);
                return;
            }
            // Finite attempts budget spent — the episode is over, report honestly.
            if (remainingFallbackBudget.get() <= 0) {
                XLog.tag(TAG).e("Reconnect: attempts budget exhausted — giving up");
                restoringSession = false;
                restoreRetryCount.set(0);
                disconnect(new PVNClientException(ErrorCode.RECONNECTING_FAILED));
                showReconnectionFailedNotification();
                return;
            }
            int attempt = restoreRetryCount.incrementAndGet();
            boolean autoFallbackEnabled = SharedPrefUtils.getAutoFallbackEnabled(this)
                    && !current.getServerEntity().IsAuto();
            int maxReconnectCount = SharedPrefUtils.getReconnectAttemptsCount(this);
            int sameServerAttempts = autoFallbackEnabled
                    ? Math.min(SharedPrefUtils.getAutoFallbackThreshold(this), maxReconnectCount)
                    : maxReconnectCount;
            // Give the current server a fair number of retries before switching servers.
            // A single early failure (e.g. the link came up but isn't usable yet) must not
            // escalate straight into an all-server scan and a terminal disconnect.
            if (attempt <= sameServerAttempts) {
                XLog.tag(TAG).i("Reconnect: attempt %d/%d on server %d failed — retrying same server",
                        attempt, sameServerAttempts, failedServerId);
                scheduleRestoreRetry(failedServerId, attempt);
                return;
            }
            if (autoFallbackEnabled) {
                XLog.tag(TAG).i("Reconnect: server %d exhausted after %d attempts — scanning for a working server",
                        failedServerId, attempt);
                setActiveConnection(null);
                submitFallbackAttempt(currentConnectionEpoch());
                return;
            }
            // Server-change disabled (or Auto server): honour the reconnect-attempts budget and stop.
            XLog.tag(TAG).e("Reconnect: server %d unreachable after %d attempts and fallback disabled — giving up",
                    failedServerId, attempt);
            restoringSession = false;
            restoreRetryCount.set(0);
            disconnect(exception);
            return;
        }
        restoringSession = false;
        restoreRetryCount.set(0);
        disconnect(exception);
        if (Objects.equals(exception.errorCode, ErrorCode.RECONNECTING_FAILED)) {
            showReconnectionFailedNotification();
        }
    }

    public void updateConnectionState(ConnectionState connectionState, int reconnectionCount, int senderConnectionId) {
        updateConnectionState(connectionState, reconnectionCount, senderConnectionId, null);
    }

    public void updateConnectionState(ConnectionState connectionState, int reconnectionCount, int senderConnectionId, String disconnectReason) {
        if (connectionState == ConnectionState.DISCONNECTED) {
            FptnConnection current = activeConnection.get();
            if (current != null && current.getConnectionId() != senderConnectionId) {
                XLog.tag(TAG).d("Ignoring stale DISCONNECTED [from=id%d, active=id%d]",
                        senderConnectionId, current.getConnectionId());
                return;
            }
        }
        switchState(connectionState, reconnectionCount, disconnectReason);
    }

    public void cacheDnsServers(int serverId, DnsServers dnsServers) {
        cachedDnsServers = dnsServers;
        cachedDnsServersServerId = serverId;
    }

    /* Static methods to start/stop service */
    public synchronized static void startToConnect(Context context, ServerEntity serverEntity) {
        if (SniCheckerService.getStaticState() != SniCheckerServiceState.INACTIVE) {
            XLog.tag(TAG).w("Refusing to connect — SNI check is in progress");
            return;
        }
        Intent intent = new Intent(context, FptnService.class);
        intent.setAction(ACTION_CONNECT);
        if (serverEntity != null) {
            intent.putExtra(SELECTED_SERVER, serverEntity.getId());
        }
        context.startService(intent);
    }

    public synchronized static void startToConnect(Context context) {
        if (SniCheckerService.getStaticState() != SniCheckerServiceState.INACTIVE) {
            XLog.tag(TAG).w("Refusing to connect — SNI check is in progress");
            return;
        }
        Intent intent = new Intent(context, FptnService.class);
        intent.setAction(ACTION_CONNECT);
        // Now it method called only from FptnTileService
        intent.putExtra(SELECTED_SERVER, START_FROM_TILE_AUTO);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { // error occurs only on start from tile
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public synchronized static void startToConnectOnBoot(Context context) {
        if (SniCheckerService.getStaticState() != SniCheckerServiceState.INACTIVE) {
            XLog.tag(TAG).w("Refusing to connect — SNI check is in progress");
            return;
        }
        Intent intent = new Intent(context, FptnService.class);
        intent.setAction(ACTION_CONNECT);
        intent.putExtra(SELECTED_SERVER, START_FROM_TILE_AUTO);
        intent.putExtra(EXTRA_START_ON_BOOT, true);
        context.startService(intent);
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public synchronized static void startToConnectFromTile(android.service.quicksettings.TileService tileService) {
        if (SniCheckerService.getStaticState() != SniCheckerServiceState.INACTIVE) {
            XLog.tag(TAG).w("Refusing to connect — SNI check is in progress");
            return;
        }
        Intent intent = new Intent(tileService, FptnService.class);
        intent.setAction(ACTION_CONNECT);
        intent.putExtra(SELECTED_SERVER, START_FROM_TILE_AUTO);
        tileService.startForegroundService(intent);
    }

    public synchronized static void startToDisconnect(Context context) {
        Intent intent = new Intent(context, FptnService.class);
        intent.setAction(ACTION_DISCONNECT);
        context.startService(intent);
    }

    public static void refreshForLanguageChange(Context context) {
        FptnService service = instance;
        if (service != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                service.refreshLocalizedNotification();
            } else {
                new Handler(Looper.getMainLooper()).post(service::refreshLocalizedNotification);
            }
            return;
        }
        Context app = context.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> refreshStaleNotifications(app));
    }

    private static void refreshStaleNotifications(Context app) {
        if (NotificationUtils.isNotificationActive(app, Constants.ERROR_CONNECTED_NOTIFICATION_ID)) {
            NotificationText errorText = lastErrorNotificationText;
            if (errorText == null) {
                errorText = loadPersistedErrorNotificationText(app);
            }
            if (errorText != null) {
                notifyErrorNotification(
                        AppLocaleUtils.localizedContext(app),
                        errorText,
                        createReconnectPendingIntent(app));
            }
        }
        if (NotificationUtils.isNotificationActive(app, Constants.INFO_NOTIFICATION_NOTIFICATION_ID)) {
            notifyReconnectionFailedNotification(
                    AppLocaleUtils.localizedContext(app),
                    createLaunchMainActivityPendingIntent(app));
        }
    }

    private static NotificationText loadPersistedErrorNotificationText(Context app) {
        String descriptor = SharedPrefUtils.getLastErrorNotificationDescriptor(app);
        if (descriptor == null) {
            return null;
        }
        if (descriptor.startsWith(ERROR_DESCRIPTOR_RESOURCE_PREFIX)) {
            String resourceName = descriptor.substring(ERROR_DESCRIPTOR_RESOURCE_PREFIX.length());
            return context -> getStringResourceByName(context, resourceName);
        }
        if (descriptor.startsWith(ERROR_DESCRIPTOR_RAW_PREFIX)) {
            String rawMessage = descriptor.substring(ERROR_DESCRIPTOR_RAW_PREFIX.length());
            return context -> rawMessage;
        }
        return null;
    }

    private static PendingIntent createLaunchMainActivityPendingIntent(Context context) {
        return PendingIntent.getActivity(context, 0,
                new Intent(context, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent createReconnectPendingIntent(Context context) {
        return PendingIntent.getService(context, 0,
                new Intent(context, FptnService.class)
                        .setAction(FptnService.ACTION_CONNECT),
                PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        localizedContext = AppLocaleUtils.localizedContext(base);
    }

    @Override
    public Resources getResources() {
        Context context = localizedContext;
        return context != null ? context.getResources() : super.getResources();
    }

    private Context getLocalizedContext() {
        Context context = localizedContext;
        return context != null ? context : this;
    }

    @FunctionalInterface
    private interface NotificationText {
        String resolve(Context context);
    }

    private static final class NotificationContent {
        private final NotificationText title;
        private final NotificationText message;

        private NotificationContent(NotificationText title, NotificationText message) {
            this.title = title;
            this.message = message;
        }
    }

    private static final NotificationText EMPTY_TEXT = context -> "";

    private static NotificationText text(int resId) {
        return context -> context.getString(resId);
    }

    private static NotificationText raw(String value) {
        return context -> value;
    }

    private void refreshLocalizedNotification() {
        localizedContext = AppLocaleUtils.localizedContext(getBaseContext());
        NotificationContent content = currentNotificationContent;
        if (content != null) {
            renderMainNotification(content);
        }
        if (currentErrorNotificationText != null
                && NotificationUtils.isNotificationActive(this, Constants.ERROR_CONNECTED_NOTIFICATION_ID)) {
            showErrorNotification(currentErrorNotificationText);
        }
        if (NotificationUtils.isNotificationActive(this, Constants.INFO_NOTIFICATION_NOTIFICATION_ID)) {
            showReconnectionFailedNotification();
        }
    }

    private void renderMainNotification(NotificationContent content) {
        Context context = getLocalizedContext();
        Notification notification = createNotification(
                context,
                content.title.resolve(context),
                content.message.resolve(context));
        NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        notificationManager.notify(Constants.MAIN_CONNECTED_NOTIFICATION_ID, notification);
    }

    @Override
    public void onCreate() {
        instance = this;
        localizedContext = AppLocaleUtils.localizedContext(getBaseContext());
        XLog.tag(TAG).i("Service created [manufacturer=%s, brand=%s, model=%s, sdk=%d]",
                Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.VERSION.SDK_INT);

        // Configure notification channels
        NotificationUtils.configureNotificationChannels(this);

        // Get database instance (this need context! context may not exist earlier!)
        appDatabase = AppDatabase.getInstance(this);

        // pending intent for open MainActivity on tap
        launchMainActivityPendingIntent = createLaunchMainActivityPendingIntent(this);

        // pending intent for disconnect button in connected notification
        disconnectPendingIntent = PendingIntent.getService(this, 0,
                new Intent(this, FptnService.class)
                        .setAction(FptnService.ACTION_DISCONNECT),
                PendingIntent.FLAG_IMMUTABLE);

        // pending intent for reconnect button in error notification
        reconnectPendingIntent = createReconnectPendingIntent(this);

        connectivityManager = (ConnectivityManager) getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);

        serviceStateObserver = (fptnServiceState) -> {
            // setValue (not postValue) — observer runs on main thread via observeForever,
            // so the static LiveData must be updated synchronously before the requestListeningState
            // IPC fires onStartListening(), otherwise getValue() there reads stale state.
            ConnectionState newState = fptnServiceState.getConnectionState();
            FptnTileService.getServiceStateMutableLiveData().setValue(newState);
            // Only notify the tile for terminal states. Transient states (CONNECTING, RECONNECTING,
            // SEARCH_SNI) are skipped to prevent rapid back-to-back requestListeningState() calls
            // from being rate-limited/deduplicated by the system — which would cause the subsequent
            // DISCONNECTED call to be dropped and the tile to stay lit after a failed connection.
            if (newState == ConnectionState.CONNECTED || newState == ConnectionState.DISCONNECTED
                    || newState == ConnectionState.WAITING_FOR_NETWORK || newState == ConnectionState.BLOCKED) {
                notifyTileListeningState();
            }
        };
        serviceStateMutableLiveData.observeForever(serviceStateObserver);
        //send initial value
        FptnTileService.getServiceStateMutableLiveData().setValue(serviceStateMutableLiveData.getValue().getConnectionState());

        keepDeviceAwakePrefListener = (prefs, key) -> {
            if (Constants.KEEP_DEVICE_AWAKE_PREF_KEY.equals(key)) {
                handleKeepDeviceAwakePreferenceChanged();
            }
        };
        getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(keepDeviceAwakePrefListener);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean isAlwaysOnStart = intent != null && VpnService.SERVICE_INTERFACE.equals(intent.getAction());
        // Service restarted by OS (e.g. TECNO/OEM aggressive process management) or started
        // by Android's Always-on VPN with the base VpnService action.
        if (intent == null || isAlwaysOnStart) {
            if (isAlwaysOnStart) {
                ConnectionState current = serviceStateMutableLiveData.getValue().getConnectionState();
                if (current.isActiveState()) {
                    XLog.tag(TAG).i("Always-on VPN start ignored — already active [state=%s]", current);
                    return START_STICKY;
                }
                XLog.tag(TAG).i("Always-on VPN requested connection — starting");
            } else {
                XLog.tag(TAG).w("Received null intent — service restarted by system; reconnecting");
            }
            startForegroundWithNotification(text(R.string.connecting));
            // This IS a reconnection (the OS killed us mid-session): recover through the
            // restore cycle instead of dying on the first failed scan — the network is often
            // not usable yet right after a process kill.
            restoringSession = true;
            coldConnectAttempt = false;
            // Fresh process: the episode budget field is still 0 — fund the recovery episode,
            // otherwise the first escalation to a scan sees an exhausted budget and dies.
            remainingFallbackBudget.set(SharedPrefUtils.getReconnectAttemptsCount(this));
            beginConnectionFlow();
            if (SharedPrefUtils.getKillSwitchEnabled(this)) {
                raiseBlockingTun();
            }
            startConnectionAttempt(SELECTED_SERVER_ID_AUTO);
            return isAlwaysOnStart ? START_STICKY : START_NOT_STICKY;
        }

        ConnectionState currentState = serviceStateMutableLiveData.getValue().getConnectionState();
        boolean isActiveState = currentState.isActiveState();
        boolean acceptConnect = !isActiveState || currentState == ConnectionState.BLOCKED;
        XLog.tag(TAG).i("Received command [action=%s, state=%s]", intent.getAction(), currentState);

        if (ACTION_CONNECT.equals(intent.getAction()) && acceptConnect) {
            restoringSession = false;
            restoreRetryCount.set(0);
            // Network Kill-switch episode is over: user pressed "Connect" to recover.
            isNetworkChangeInProgress = false;
            // Drop ALL pending restore work (grace runnable AND delayed retries) — a stale
            // retry firing into the new session would race it with the old server id.
            restoreHandler.removeCallbacksAndMessages(null);
            if (submittedConnectionAttempt != null && !submittedConnectionAttempt.isDone()) {
                XLog.tag(TAG).w("Ignoring CONNECT — connection attempt already in progress [state=%s]", currentState);
                return START_STICKY;
            }
            sessionEstablished = false;
            coldConnectAttempt = true;
            beginConnectionFlow();
            if (intent.getBooleanExtra(EXTRA_START_ON_BOOT, false)) {
                // Boot auto-start runs while Android is still switching between mobile and Wi-Fi.
                // Use the restore-retry policy so an early failure waits/retries instead of giving up.
                XLog.tag(TAG).i("Starting VPN on boot — using restore retry policy");
                restoringSession = true;
                coldConnectAttempt = false;
                remainingFallbackBudget.set(SharedPrefUtils.getReconnectAttemptsCount(this));
            }

            // Security gate (early): refuse to even start the foreground notification when there
            // are no servers AND no tokens in the DB. The downstream startConnectionAttempt has
            // the same gate, but running it here too avoids flashing a "Connecting..."
            // foreground notification for a few frames before disconnect() removes it.
            // SERVER_LIST_NULL_OR_EMPTY is in the "offer refresh token" set, so the user will be
            // routed to the Update Token flow rather than seeing a generic error.
            //
            // onStartCommand runs on the main thread, but AppDatabase does not allow main-thread
            // queries — bounce off a worker with a strict timeout.
            // Raise the blocking TUN before any DB work/notification: with kill-switch enabled
            // other apps must not have a direct-traffic window while the session is being set up.
            if (SharedPrefUtils.getKillSwitchEnabled(this)) {
                raiseBlockingTun();
            }

            boolean earlySessionEstablished = false;
            FutureTask<Boolean> earlyCheck = new FutureTask<>(() ->
                    appDatabase.serverDAO().getCountSync() > 0 && appDatabase.tokenDAO().getCount() > 0);
            executorService.execute(earlyCheck);
            try {
                earlySessionEstablished = earlyCheck.get(2, TimeUnit.SECONDS);
            } catch (Exception e) {
                XLog.tag(TAG).w("Early session check failed (%s) — falling through; startConnectionAttempt gate will re-check",
                        e.getClass().getSimpleName());
                earlySessionEstablished = true; // assume true; startConnectionAttempt gate will catch it
                earlyCheck.cancel(true);
            }
            if (!earlySessionEstablished) {
                XLog.tag(TAG).w("Refusing to start foreground notification — session not established");
                disconnect(new PVNClientException(ErrorCode.SERVER_LIST_NULL_OR_EMPTY));
                return START_NOT_STICKY;
            }

            startForegroundWithNotification(text(R.string.connecting));

            if (!NetworkUtils.isOnline(connectivityManager) || !NetworkUtils.isNetworkValidated(connectivityManager)) {
                XLog.tag(TAG).i("No internet or unvalidated network — entering WAITING_FOR_NETWORK state");
                remainingFallbackBudget.set(SharedPrefUtils.getReconnectAttemptsCount(this));
                enterWaitingForNetwork(intent.getIntExtra(SELECTED_SERVER, SELECTED_SERVER_ID_AUTO));
                return START_STICKY;
            }

            startConnectionAttempt(intent.getIntExtra(SELECTED_SERVER, SELECTED_SERVER_ID_AUTO));

        } else if (ACTION_DISCONNECT.equals(intent.getAction()) && isActiveState) {
            XLog.tag(TAG).i("User-initiated disconnect");

            // Network Kill-switch episode is over: user pressed "Disconnect" to clear it.
            isNetworkChangeInProgress = false;

            if (submittedConnectionAttempt != null && !submittedConnectionAttempt.isDone()) {
                submittedConnectionAttempt.cancel(true);
                submittedConnectionAttempt = null;
                XLog.tag(TAG).i("Canceled connection attempt");
            }

            disconnectExecutor.submit(() -> disconnect());
        } else if (ACTION_CONNECT.equals(intent.getAction())) {
            XLog.tag(TAG).w("Ignoring CONNECT — already in state [%s]", currentState);
        } else if (ACTION_DISCONNECT.equals(intent.getAction())) {
            XLog.tag(TAG).w("Ignoring DISCONNECT — service not active [%s]", currentState);
        }

        return START_STICKY;
    }

    private void setSelectedServer(Integer serverId) throws ExecutionException, InterruptedException {
        appDatabase.serverDAO().setSelected(serverId);
    }

    private void resetSelectedServer() throws ExecutionException, InterruptedException {
        appDatabase.serverDAO().resetSelected();
    }

    private ServerEntity getSelectedServer() throws ExecutionException, InterruptedException {
        return appDatabase.serverDAO().getSelected();
    }

    @Override
    public void onRevoke() {
        XLog.tag(TAG).i("VPN permission revoked — another VPN took over, disconnecting");
        pendingRevokeReason = DISCONNECT_REASON_VPN_REVOKED;
        disconnectExecutor.submit(() -> disconnect(null, pendingRevokeReason));
    }

    @Override
    public void onDestroy() {
        XLog.tag(TAG).i("Service destroyed [state=%s]", serviceStateMutableLiveData.getValue().getConnectionState());

        // Sync tile synchronously before cleanup — postValue inside disconnect() won't reach
        // the observer once it's removed below (both run on main thread).
        FptnTileService.getServiceStateMutableLiveData().setValue(ConnectionState.DISCONNECTED);
        notifyTileListeningState();

        // If revoked, post disconnect reason to UI synchronously before observer is removed
        if (pendingRevokeReason != null) {
            serviceStateMutableLiveData.setValue(FptnServiceState.builder()
                    .connectionState(ConnectionState.DISCONNECTED)
                    .disconnectReason(resolveDisconnectReason(this, pendingRevokeReason))
                    .disconnectReasonKey(pendingRevokeReason)
                    .build());
        }

        disconnect();
        releasePowerLock();
        if (keepDeviceAwakePrefListener != null) {
            getSharedPreferences(Constants.APPLICATION_SHARED_PREFERENCES, Context.MODE_PRIVATE)
                    .unregisterOnSharedPreferenceChangeListener(keepDeviceAwakePrefListener);
            keepDeviceAwakePrefListener = null;
        }

        restoreHandler.removeCallbacksAndMessages(null);
        networkLostCheckHandler.removeCallbacksAndMessages(null);
        executorService.shutdownNow();
        disconnectExecutor.shutdownNow();

        currentNotificationContent = null;
        currentErrorNotificationText = null;
        if (instance == this) {
            instance = null;
        }

        if (serviceStateObserver != null) {
            serviceStateMutableLiveData.removeObserver(serviceStateObserver);
            serviceStateObserver = null;
        }
    }


    private void evaluateActiveNetworkChange(FptnConnection currentConnection, NetworkCapabilities activeNetworkCapabilities) {
        // Variant A: Network Kill-switch takes PRIORITY over "Reconnect on network change".
        // Triggers on network type change even if the reconnect setting is disabled,
        // and immediately raises the blocking TUN WITHOUT attempting to reconnect.
        if (SharedPrefUtils.getKillSwitchOnNetworkChangeEnabled(FptnService.this)) {
            NetworkType activeNetworkType = NetworkUtils.getNetworkType(activeNetworkCapabilities);
            if (activeNetworkType != currentConnection.getCurrentNetworkType()) {
                isNetworkChangeInProgress = true;
                XLog.tag(TAG).i("Network type changed [%s -> %s] — Network Kill-switch triggering BLOCKED state",
                        currentConnection.getCurrentNetworkType(), activeNetworkType);
                disconnectExecutor.submit(() -> disconnect(null, DISCONNECT_REASON_NETWORK_CHANGE_BLOCKED));
                return;
            }
            // No network change detected — fall through to other checks.
        }

        boolean needReconnectByNetworkType = false;
        boolean reconnectOnChangeNetworkTypeEnabled = SharedPrefUtils.getReconnectOnChangeNetworkTypeEnabled(FptnService.this);
        if (reconnectOnChangeNetworkTypeEnabled) {
            NetworkType activeNetworkType = NetworkUtils.getNetworkType(activeNetworkCapabilities);
            needReconnectByNetworkType = activeNetworkType != currentConnection.getCurrentNetworkType();
            if (needReconnectByNetworkType) {
                XLog.tag(TAG).i("Network type changed [%s -> %s] — triggering reconnect",
                        currentConnection.getCurrentNetworkType(), activeNetworkType);
                currentConnection.setCurrentNetworkType(activeNetworkType);
            }
        }

        boolean needReconnectByIp = false;
        boolean reconnectOnChangeIPEnabled = SharedPrefUtils.getReconnectOnChangeIPEnabled(FptnService.this);
        if (reconnectOnChangeIPEnabled) {
            String currentIPAddress = NetworkUtils.getCurrentIPAddress();
            needReconnectByIp = !Objects.equals(currentIPAddress, currentConnection.getCurrentIPAddress());
            if (needReconnectByIp) {
                XLog.tag(TAG).i("External IP changed — triggering reconnect");
                currentConnection.setCurrentIPAddress(currentIPAddress);
            }
        }

        if (needReconnectByNetworkType || needReconnectByIp) {
            currentConnection.onNetworkChanged();
        }
    }

    private synchronized void registerNetworkCallback() {
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities networkCapabilities) {
                super.onCapabilitiesChanged(network, networkCapabilities);

                FptnConnection currentConnection = activeConnection.get();
                ConnectionState connectionState = Optional.ofNullable(serviceStateMutableLiveData.getValue())
                        .map(FptnServiceState::getConnectionState).orElse(null);
                if (currentConnection != null && connectionState == ConnectionState.CONNECTED) {
                    NetworkCapabilities activeNetworkCapabilities = NetworkUtils.getUnderlyingNetworkCapabilities(connectivityManager);
                    if (activeNetworkCapabilities != null && activeNetworkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        evaluateActiveNetworkChange(currentConnection, activeNetworkCapabilities);
                    }
                }
            }

            @Override
            public void onLost(@NonNull Network network) {
                super.onLost(network);
                // WiFi→mobile: onCapabilitiesChanged does NOT always fire for an already-validated
                // mobile network becoming the new default. Re-check after a short settle delay:
                // either raise the kill-switch (if enabled) or run the reconnect-on-change logic
                // against the new underlying network so the VPN does not sit on a dead socket.
                FptnConnection currentConnection = activeConnection.get();
                ConnectionState connectionState = Optional.ofNullable(serviceStateMutableLiveData.getValue())
                        .map(FptnServiceState::getConnectionState).orElse(null);
                if (currentConnection == null || connectionState != ConnectionState.CONNECTED) {
                    return;
                }
                boolean killSwitchOnNetworkChange = SharedPrefUtils.getKillSwitchOnNetworkChangeEnabled(FptnService.this);
                boolean reconnectOnChangeNetworkType = SharedPrefUtils.getReconnectOnChangeNetworkTypeEnabled(FptnService.this);
                boolean reconnectOnChangeIP = SharedPrefUtils.getReconnectOnChangeIPEnabled(FptnService.this);
                if (!killSwitchOnNetworkChange && !reconnectOnChangeNetworkType && !reconnectOnChangeIP) {
                    return;
                }
                XLog.tag(TAG).i("Network lost [network=%s] — re-checking active network", network);
                networkLostCheckHandler.removeCallbacksAndMessages(null);
                networkLostCheckHandler.postDelayed(() -> {
                    FptnConnection conn = activeConnection.get();
                    if (conn == null) return;
                    ConnectionState st = Optional.ofNullable(serviceStateMutableLiveData.getValue())
                            .map(FptnServiceState::getConnectionState).orElse(null);
                    if (st != ConnectionState.CONNECTED || isNetworkChangeInProgress) return;
                    NetworkCapabilities caps = NetworkUtils.getUnderlyingNetworkCapabilities(connectivityManager);
                    if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        if (!killSwitchOnNetworkChange) {
                            XLog.tag(TAG).i("No active underlying network after loss — forcing reconnect");
                            conn.onNetworkChanged();
                        }
                        return;
                    }
                    // When VPN is still the active default, its capabilities carry the
                    // underlying transport, so getNetworkType() still detects a switch
                    // (e.g. Wi-Fi -> Bluetooth when Bluetooth was already available).
                    evaluateActiveNetworkChange(conn, caps);
                }, 500L);
            }
        };

        connectivityManager.registerNetworkCallback(NetworkUtils.createNetworkRequest(), networkCallback);
    }

    private synchronized void unregisterNetworkCallback() {
        networkLostCheckHandler.removeCallbacksAndMessages(null);
        if (networkCallback != null) {
            connectivityManager.unregisterNetworkCallback(networkCallback);
            networkCallback = null;
        }
    }

    public void enterWaitingForNetwork(int serverId) {
        synchronized (disconnectLock) {
            if (!connectionRequested) {
                XLog.tag(TAG).i("Ignoring WAITING_FOR_NETWORK — connection flow already ended");
                return;
            }
            enterWaitingForNetworkLocked(serverId);
        }
    }

    private void enterWaitingForNetworkLocked(int serverId) {
        XLog.tag(TAG).i("Network offline — entering WAITING_FOR_NETWORK [pendingServerId=%d]", serverId);
        restoringSession = true;
        // A link that is up but unvalidated (dead uplink / captive portal) parks here too, and
        // the wait callback must then probe it slowly instead of resuming after the grace period.
        waitEnteredWithUnvalidatedNetwork =
                NetworkUtils.isOnline(connectivityManager) && !NetworkUtils.isNetworkValidated(connectivityManager);
        // A genuine network-loss episode gives the server a fresh set of retries once it returns.
        restoreRetryCount.set(0);
        // Drop ALL pending restore work: a delayed same-server retry firing while we sit in
        // WAITING_FOR_NETWORK would attempt offline and churn for nothing.
        restoreHandler.removeCallbacksAndMessages(null);

        String serverInfo = getActionConnectServerInfo(); // capture before teardown nulls the connection
        pendingServerId = serverId;
        releasePowerLock();
        updateNotificationWithMessage(text(R.string.waiting_for_network), raw(serverInfo));
        setActiveConnection(null);
        serviceStateMutableLiveData.postValue(FptnServiceState.builder()
                .connectionState(ConnectionState.WAITING_FOR_NETWORK)
                .serverInfo(serverInfo)
                .build());
        registerNetworkWaitCallback();
    }

    private synchronized void registerNetworkWaitCallback() {
        unregisterNetworkWaitCallback();
        waitProceeded.set(false);
        restoreHandler.removeCallbacks(proceedAfterGraceRunnable);
        networkWaitCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                NetworkCapabilities caps = connectivityManager.getNetworkCapabilities(network);
                if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    XLog.tag(TAG).i("Network available and validated — resuming connection");
                    proceedFromWait();
                } else if (waitEnteredWithUnvalidatedNetwork) {
                    // Registration-time callback for the same link that was already up (but never
                    // validated) when the wait began. Probe it slowly instead of hammering — the
                    // reconnect loop that parked here just failed on it moments ago.
                    XLog.tag(TAG).i("Link up but unvalidated — probing in %dms", UNVALIDATED_PROBE_DELAY_MS);
                    scheduleUnvalidatedProbe();
                } else {
                    // The link is up but Android hasn't validated it yet. Don't block on validation —
                    // it is frequently unreachable under censorship. Wait a short grace period for
                    // validation to arrive (onCapabilitiesChanged), then attempt anyway.
                    XLog.tag(TAG).i("Network available but not yet validated — attempting in up to %dms", VALIDATED_GRACE_PERIOD_MS);
                    restoreHandler.postDelayed(proceedAfterGraceRunnable, VALIDATED_GRACE_PERIOD_MS);
                }
            }

            @Override
            public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    XLog.tag(TAG).i("Network validated — resuming connection");
                    proceedFromWait();
                }
            }

            @Override
            public void onLost(@NonNull Network network) {
                super.onLost(network);
                // The dead link we were probing is gone entirely: whatever appears next is a
                // fresh network and gets the short grace period again.
                waitEnteredWithUnvalidatedNetwork = false;
                restoreHandler.removeCallbacks(proceedAfterGraceRunnable);
            }
        };
        connectivityManager.registerNetworkCallback(NetworkUtils.createNetworkRequest(), networkWaitCallback);
        XLog.tag(TAG).i("Waiting for network connectivity [pendingServerId=%d, unvalidatedLink=%b]",
                pendingServerId, waitEnteredWithUnvalidatedNetwork);
    }

    // Arms one slow probe of a persistently unvalidated link. The failure paths re-enter
    // WAITING_FOR_NETWORK after each failed probe, so the cadence becomes one attempt per
    // UNVALIDATED_PROBE_DELAY_MS until the network validates (instant resume) or dies.
    private void scheduleUnvalidatedProbe() {
        restoreHandler.removeCallbacks(proceedAfterGraceRunnable);
        restoreHandler.postDelayed(proceedAfterGraceRunnable, UNVALIDATED_PROBE_DELAY_MS);
    }

    // Resume a pending connection attempt once — guarded so the validated-now path and the
    // grace-period timeout can't both fire.
    private void proceedFromWait() {
        if (!connectionRequested) {
            return;
        }
        if (!waitProceeded.compareAndSet(false, true)) {
            return;
        }
        restoreHandler.removeCallbacks(proceedAfterGraceRunnable);
        unregisterNetworkWaitCallback();
        updateNotificationWithMessage(text(R.string.connecting), EMPTY_TEXT);
        startConnectionAttempt(pendingServerId);
    }

    // Sticky retry of the same server during a restore episode: schedule another attempt after
    // the configured delay instead of tearing the session down. Keeps restoringSession true so a
    // subsequent failure re-enters the restore logic (retry again, escalate, or wait for network).
    private void scheduleRestoreRetry(int failedServerId, int attempt) {
        String serverInfo = getActionConnectServerInfo(); // capture before teardown nulls the connection
        setActiveConnection(null);
        pendingServerId = failedServerId;
        int delaySeconds = Math.max(1, SharedPrefUtils.getDelayBetweenReconnect(this));

        String message = getString(R.string.try_number) + attempt;
        updateNotificationWithMessage(
                context -> context.getString(R.string.reconnection_to) + serverInfo,
                context -> context.getString(R.string.try_number) + attempt
        );
        serviceStateMutableLiveData.postValue(FptnServiceState.builder()
                .connectionState(ConnectionState.RECONNECTING)
                .exception(new PVNClientException(message))
                .serverInfo(serverInfo)
                .build());

        XLog.tag(TAG).i("Restore: retrying server %d in %ds [attempt %d]", failedServerId, delaySeconds, attempt);
        restoreHandler.postDelayed(() -> {
            if (restoringSession && connectionRequested) {
                startConnectionAttempt(failedServerId);
            }
        }, delaySeconds * 1000L);
    }

    private synchronized void unregisterNetworkWaitCallback() {
        if (networkWaitCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkWaitCallback);
            } catch (Exception e) {
                XLog.tag(TAG).w("Failed to unregister network-wait callback: %s", e.getMessage());
            }
            networkWaitCallback = null;
        }
    }

    private void beginConnectionFlow() {
        synchronized (connectionLock) {
            connectionRequested = true;
        }
    }

    private boolean isAttemptCurrent(long attemptEpoch) {
        synchronized (connectionLock) {
            return connectionRequested && attemptEpoch == connectionEpoch;
        }
    }

    private long currentConnectionEpoch() {
        synchronized (connectionLock) {
            return connectionEpoch;
        }
    }

    private void submitFallbackAttempt(long attemptEpoch) {
        synchronized (connectionLock) {
            if (!connectionRequested || attemptEpoch != connectionEpoch) {
                XLog.tag(TAG).i("Discarding fallback scan — connection flow ended");
                return;
            }
            submittedConnectionAttempt = executorService.submit(() -> handleFallbackToAllServers(attemptEpoch));
        }
    }

    private void startConnectionAttempt(int initialServerId) {
        final long attemptEpoch;
        synchronized (connectionLock) {
            if (!connectionRequested) {
                XLog.tag(TAG).i("Ignoring connection attempt — connection flow already ended");
                return;
            }
            attemptEpoch = connectionEpoch;
            submittedConnectionAttempt = executorService.submit(() -> {
                if (!isAttemptCurrent(attemptEpoch)) {
                    return;
                }
                try {
                    // Security gate: refuse to enter CONNECTING when there are no servers in the DB.
                    // This can happen when the user starts the VPN (e.g. from the Quick Settings tile)
                    // before signing in, or right after a logout that cleared the server table. Without
                    // this guard we would post the "Selecting the best server..." foreground notification,
                    // flip the static ConnectionState to CONNECTING, and let AppNavHost auto-route into
                    // Home — exposing the UI to an unauthenticated user.
                    int serverCount = appDatabase.serverDAO().getCountSync();
                    int tokenCount = appDatabase.tokenDAO().getCount();
                    if (!isAttemptCurrent(attemptEpoch)) {
                        return;
                    }
                    if (serverCount == 0 || tokenCount == 0) {
                        XLog.tag(TAG).w("Refusing to start connection — session not established (servers=%d, tokens=%d)",
                                serverCount, tokenCount);
                        // SERVER_LIST_NULL_OR_EMPTY is in the "offer refresh token" set, so the
                        // user will be routed to the Update Token / Telegram bot flow rather than
                        // seeing a generic error.
                        disconnect(new PVNClientException(ErrorCode.SERVER_LIST_NULL_OR_EMPTY));
                        return;
                    }

                    setConnectionState(ConnectionState.CONNECTING, null);

                    NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                    notificationManager.cancel(Constants.ERROR_CONNECTED_NOTIFICATION_ID);
                    SharedPrefUtils.clearLastErrorNotificationDescriptor(this);
                    lastErrorNotificationText = null;

                    String sniHostname = SharedPrefUtils.getSniHostname(getApplicationContext());
                    BypassCensorshipMethod bypassCensorshipMethod = SharedPrefUtils.getBypassCensorshipMethod(this);

                    SniSpoofingMode sniSpoofingMode = null;
                    if (bypassCensorshipMethod == BypassCensorshipMethod.SNI_REALITY) {
                        sniSpoofingMode = SharedPrefUtils.getSniSpoofingMode(this);
                    }

                    int serverId = initialServerId;
                    if (serverId == START_FROM_TILE_AUTO) {
                        XLog.tag(TAG).i("Connect requested from Quick Settings tile");
                        if (SharedPrefUtils.getResetSelectedServerEnabled(this)) {
                            serverId = SELECTED_SERVER_ID_AUTO;
                        } else {
                            ServerEntity server = getSelectedServer();
                            if (server != null) {
                                XLog.tag(TAG).i("Resuming previously selected server [id=%d]", server.getId());
                                serverId = server.getId();
                            } else {
                                XLog.tag(TAG).i("No previously selected server — using auto-select");
                                serverId = SELECTED_SERVER_ID_AUTO;
                            }
                        }
                    }

                    ServerEntity selectedServer = null;
                    if (serverId != SELECTED_SERVER_ID_AUTO) {
                        selectedServer = appDatabase.serverDAO().getById(serverId);
                        if (selectedServer == null) {
                            XLog.tag(TAG).w("Server [id=%d] no longer exists — falling back to auto-select", serverId);
                            serverId = SELECTED_SERVER_ID_AUTO;
                        }
                    }

                    if (serverId == SELECTED_SERVER_ID_AUTO) {
                        try {
                            XLog.tag(TAG).i("Auto-selecting fastest server via login");
                            updateNotificationWithMessage(text(R.string.connecting_auto), EMPTY_TEXT);
                            List<ServerEntity> serverEntities = appDatabase.serverDAO().getVisibleServerList(false);
                            if (SharedPrefUtils.getAutoFavoritesEnabled(this)) {
                                // Auto-favorites: restrict the login-test pool to starred servers. With no
                                // stars added the restriction cannot be honored — fail with a clear error
                                // instead of silently connecting outside the favorites (the fallback scan
                                // disconnects the same way). A non-empty pool failing the login test stays
                                // terminal — no retry over all servers (reconnect recovery is untouched).
                                List<ServerEntity> favoriteServers = appDatabase.serverDAO().getFavoriteVisibleServers();
                                if (favoriteServers.isEmpty()) {
                                    throw new PVNClientException(ErrorCode.NO_FAVORITE_SERVERS);
                                }
                                serverEntities = favoriteServers;
                            }
                            SpeedTestResult loginResult = SpeedTestUtils.findServerByLogin(serverEntities, sniHostname, bypassCensorshipMethod, sniSpoofingMode);
                            if (loginResult == null || Thread.currentThread().isInterrupted() || !isAttemptCurrent(attemptEpoch)) {
                                return;
                            }
                            ServerEntity server = loginResult.getServerEntity();
                            if (server == null) {
                                return;
                            }
                            XLog.tag(TAG).i("Auto-selected server [id=%d]", server.getId());
                            setSelectedServer(server.getId());
                            connect(server, sniHostname, loginResult.getAccessToken(), attemptEpoch);
                        } catch (PVNClientException e) {
                            if (!isAttemptCurrent(attemptEpoch)) {
                                return;
                            }
                            // During a reconnect episode a failed scan is not terminal: the network may
                            // have just come back and not be usable yet. Keep recovering — only a cold
                            // user-initiated connect is allowed to fail hard.
                            if (restoringSession) {
                                XLog.tag(TAG).w("Auto-select failed during reconnect [code=%s] — continuing recovery", e.errorCode);
                                if (!NetworkUtils.isOnline(connectivityManager) || !NetworkUtils.isNetworkValidated(connectivityManager)) {
                                    enterWaitingForNetwork(SELECTED_SERVER_ID_AUTO);
                                } else {
                                    submitFallbackAttempt(attemptEpoch);
                                }
                                return;
                            }
                            XLog.tag(TAG).e("Auto-select failed — all servers unreachable [code=%s]", e.errorCode);
                            disconnect(e);
                        }
                    } else {
                        XLog.tag(TAG).i("Connecting to server [id=%d]", serverId);
                        setSelectedServer(serverId);
                        connect(selectedServer, sniHostname, null, attemptEpoch);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException | RuntimeException | UnknownHostException e) {
                    if (Thread.currentThread().isInterrupted() || !isAttemptCurrent(attemptEpoch)) {
                        return;
                    }
                    XLog.tag(TAG).e("Unexpected error during connect setup [type=%s]", e.getClass().getSimpleName());
                    disconnect(new PVNClientException(e.getMessage()));
                }
            });
        }
    }

    private void switchState(ConnectionState connectionState, int reconnectCount) {
        switchState(connectionState, reconnectCount, null);
    }

    private void switchState(ConnectionState connectionState, int reconnectCount, String disconnectReason) {
        XLog.tag(TAG).i("State transition -> %s%s", connectionState,
                reconnectCount > 0 ? " [attempt " + reconnectCount + "]" : "");
        switch (connectionState) {
            case DISCONNECTED -> {
                if (activeConnection.get() != null) {
                    disconnect(null, disconnectReason);
                }
            }
            case CONNECTED -> {
                // Success fully closes the recovery episode: clear the restore flag, zero the
                // attempt counters, refill the budget and drop any pending restore work.
                restoringSession = false;
                restoreRetryCount.set(0);
                isNetworkChangeInProgress = false;
                remainingFallbackBudget.set(SharedPrefUtils.getReconnectAttemptsCount(this));
                restoreHandler.removeCallbacksAndMessages(null);
                sessionEstablished = true;
                coldConnectAttempt = false;
                SharedPrefUtils.saveConnectFailuresInRow(this, 0);
                closeBlockingTun();
                String serverInfo = getActionConnectServerInfo();
                updateNotificationWithMessage(context -> context.getString(R.string.connected_to) + serverInfo, EMPTY_TEXT);

                serviceStateMutableLiveData.postValue(FptnServiceState.builder()
                        .connectionState(ConnectionState.CONNECTED)
                        .serverInfo(serverInfo)
                        .build());

                RemoteExclusionListSync.syncIfDue(this);
            }
            case RECONNECTING -> {
                String serverInfo = getActionConnectServerInfo();
                String errorMessage = getString(R.string.try_number) + reconnectCount;
                updateNotificationWithMessage(
                        context -> context.getString(R.string.reconnection_to) + serverInfo,
                        context -> context.getString(R.string.try_number) + reconnectCount
                );

                setConnectionState(ConnectionState.RECONNECTING, new PVNClientException(errorMessage));
            }
        }
    }

    @NonNull
    public String getActionConnectServerInfo() {
        return Optional.ofNullable(activeConnection.get())
                .map(FptnConnection::getServerEntity)
                .map(ServerEntity::getServerInfo)
                .orElse("");
    }

    private void setConnectionState(ConnectionState connectionState, PVNClientException exception) {
        setConnectionState(connectionState, exception, null);
    }

    private void setConnectionState(ConnectionState connectionState, PVNClientException exception, String disconnectReason) {
        setConnectionState(connectionState, exception, disconnectReason, null);
    }

    private void setConnectionState(ConnectionState connectionState, PVNClientException exception,
                                    String disconnectReason, String disconnectReasonKey) {
        serviceStateMutableLiveData.postValue(FptnServiceState.builder()
                .connectionState(connectionState)
                .exception(exception)
                .disconnectReason(disconnectReason)
                .disconnectReasonKey(disconnectReasonKey)
                .build());
    }

    private void connect(ServerEntity serverEntity, String sniHostname, String preFetchedToken, long attemptEpoch) throws UnknownHostException {
        // A cold connect opens a new episode with the full configured budget. During a restore
        // episode the remaining budget carries over, so the configured attempts count is honoured
        // across same-server retries, scans and handoffs. <= 0 means uninitialised (fresh process
        // restarted by the OS mid-episode) — start a full episode then.
        if (!restoringSession || remainingFallbackBudget.get() <= 0) {
            remainingFallbackBudget.set(SharedPrefUtils.getReconnectAttemptsCount(this));
        }
        int budget = remainingFallbackBudget.get();
        boolean autoFallbackEnabled = SharedPrefUtils.getAutoFallbackEnabled(this);
        int fallbackThreshold = (autoFallbackEnabled && !serverEntity.IsAuto())
                ? Math.min(SharedPrefUtils.getAutoFallbackThreshold(this), budget) : 0;
        connectInternal(serverEntity, sniHostname, preFetchedToken, budget, fallbackThreshold, attemptEpoch);
    }

    private void connectWithRemainingAttempts(ServerEntity serverEntity, String sniHostname, String preFetchedToken, long attemptEpoch) throws UnknownHostException {
        // Handoff after a scan: continue the episode on the REMAINING budget. Resetting it here
        // (the old behaviour) made the drop→scan→handoff cycle unbounded for finite attempt
        // counts — the budget refilled to max on every handoff.
        int budget = Math.max(1, remainingFallbackBudget.get());
        boolean autoFallbackEnabled = SharedPrefUtils.getAutoFallbackEnabled(this);
        int fallbackThreshold = (autoFallbackEnabled && !serverEntity.IsAuto())
                ? Math.min(SharedPrefUtils.getAutoFallbackThreshold(this), budget) : 0;
        connectInternal(serverEntity, sniHostname, preFetchedToken, budget, fallbackThreshold, attemptEpoch);
    }

    private void connectInternal(ServerEntity serverEntity, String sniHostname, String preFetchedToken, int maxReconnectCount, int fallbackThreshold, long attemptEpoch) throws UnknownHostException {
        if (!isAttemptCurrent(attemptEpoch)) {
            XLog.tag(TAG).i("Connection attempt canceled before setup — discarding");
            return;
        }
        final long epoch = attemptEpoch;
        XLog.tag(TAG).i("Connecting to server [id=%d]", serverEntity.getId());
        updateNotificationWithMessage(context -> context.getString(R.string.connecting_to) + serverEntity.getServerInfo(), EMPTY_TEXT);

        acquirePowerLock();

        NetworkType networkType = NetworkType.UNKNOWN;
        String currentIPAddress = NetworkUtils.UNKNOWN_IP;

        boolean reconnectOnChangeIPEnabled = SharedPrefUtils.getReconnectOnChangeIPEnabled(this);
        boolean reconnectOnChangeNetworkTypeEnabled = SharedPrefUtils.getReconnectOnChangeNetworkTypeEnabled(this);
        boolean killSwitchOnNetworkChange = SharedPrefUtils.getKillSwitchOnNetworkChangeEnabled(this);
        // The network kill-switch shares this callback and needs the same monitoring:
        // without the registration it could never fire when every reconnect setting is
        // off, and without the baseline type below it would read UNKNOWN -> active as a
        // change and block right after connecting (works for Wi-Fi, cellular, Ethernet).
        if (reconnectOnChangeIPEnabled || reconnectOnChangeNetworkTypeEnabled || killSwitchOnNetworkChange) {
            registerNetworkCallback();

            if (reconnectOnChangeNetworkTypeEnabled || killSwitchOnNetworkChange) {
                networkType = NetworkUtils.getActiveNetworkType(connectivityManager);
            }

            if (reconnectOnChangeIPEnabled) {
                currentIPAddress = NetworkUtils.getCurrentIPAddress();
            }
        } else {
            XLog.tag(TAG).d("Network change monitoring disabled in settings");
        }
        int delayBetweenAttempts = SharedPrefUtils.getDelayBetweenReconnect(this);

        FptnConnection connection;

        BypassCensorshipMethod bypassCensorshipMethod = SharedPrefUtils.getBypassCensorshipMethod(this);

        SniSpoofingMode sniSpoofingMode = null;
        if (bypassCensorshipMethod == BypassCensorshipMethod.SNI_REALITY) {
            sniSpoofingMode = SharedPrefUtils.getSniSpoofingMode(this);
        }

        ConnectionStrategy connectionStrategy = SharedPrefUtils.getConnectionStrategy(this);
        XLog.tag(TAG).i("Connection params [bypass=%s, spoofingMode=%s, maxRetries=%d, fallbackThreshold=%d, retryDelay=%ds, watchIP=%b, watchNetwork=%b]",
                bypassCensorshipMethod,
                sniSpoofingMode,
                maxReconnectCount, fallbackThreshold, delayBetweenAttempts,
                reconnectOnChangeIPEnabled, reconnectOnChangeNetworkTypeEnabled);

        PerAppVpnMode perAppVpnMode = SharedPrefUtils.getPerAppVPNMode(this);
        AppRuleStore appRules = (perAppVpnMode == PerAppVpnMode.ONLY_ALLOWED
                || perAppVpnMode == PerAppVpnMode.EXCEPT_DISALLOWED)
                ? AppRuleStore.loadOrBuild(this) : null;

        boolean useDetectorDomains = !serverEntity.isCensured();
        boolean blacklistModeEnabled = SharedPrefUtils.getBlacklistModeEnabled(this);
        boolean blacklistDomainsEnabled = blacklistModeEnabled
                && SharedPrefUtils.getBlacklistDomainsRulesEnabled(this);
        boolean blockedIpEnabled = blacklistModeEnabled
                && SharedPrefUtils.getIpRoutingBlockedEnabled(this);
        boolean splitTunnelModeEnabled = SharedPrefUtils.getSplitTunnelModeEnabled(this);
        boolean splitTunnelDomainsEnabled = splitTunnelModeEnabled
                && SharedPrefUtils.getSplitTunnelDomainsRulesEnabled(this);
        boolean directIpEnabled = splitTunnelModeEnabled
                && SharedPrefUtils.getIpRoutingDirectEnabled(this);
        // The advanced rule engine (TLD zones, IDN, wildcards) is merged into the
        // main split-tunnel toggle — always on. The stored preference is only
        // kept for settings-backup compatibility with older releases.

        // Compiled, memory-mapped rule indexes: built once when the list changes
        // and reused across connections, so multi-million-rule lists neither
        // re-parse on every reconnect nor sit in the heap as strings.
        DomainListIndex connectionIndex = (useDetectorDomains && splitTunnelDomainsEnabled)
                ? DomainListIndex.loadOrBuild(this, DomainListStore.ListId.SPLIT_TUNNEL) : null;

        boolean adBlockEnabled = SharedPrefUtils.getAdBlockEnabled(this);
        // Advanced rule engine merged into the main blacklist toggle (see above).
        boolean blacklistAdvancedEnabled = true;
        DomainListIndex userBlacklist = blacklistDomainsEnabled
                ? DomainListIndex.loadOrBuild(this, DomainListStore.ListId.BLACKLIST) : null;
        ModePriority storedModePriority = SharedPrefUtils.getModePriority(this);
        ModePriority modePriority;
        if (blacklistModeEnabled && splitTunnelModeEnabled) {
            modePriority = storedModePriority;
        } else if (blacklistModeEnabled) {
            modePriority = ModePriority.BLACKLIST;
        } else if (splitTunnelModeEnabled) {
            modePriority = ModePriority.SPLIT_TUNNEL;
        } else {
            modePriority = ModePriority.BLACKLIST;
        }
        DomainBlocker domainBlocker = new DomainBlocker(this, adBlockEnabled, userBlacklist,
                useDetectorDomains && connectionIndex == null, blacklistAdvancedEnabled,
                connectionIndex, modePriority);

        IpRoutingIndex directIpIndex = loadIpRoutingIndex(directIpEnabled, IpRoutingStore.ListId.DIRECT);
        IpRoutingIndex blockedIpIndex = loadIpRoutingIndex(blockedIpEnabled, IpRoutingStore.ListId.BLOCKED);
        IpRoutingPolicy ipRoutingPolicy = new IpRoutingPolicy(directIpIndex, blockedIpIndex, modePriority);
        DomainCheckStrategy storedDomainCheckStrategy = SharedPrefUtils.getDomainCheckStrategy(this);
        DomainCheckStrategy domainCheckStrategy = (blockedIpEnabled || directIpEnabled)
                ? storedDomainCheckStrategy : DomainCheckStrategy.DOMAIN_ONLY;
        boolean udpBlockVpnEnabled = SharedPrefUtils.getUdpBlockVpnEnabled(this);
        boolean udpBlockSplitTunnelEnabled = splitTunnelModeEnabled
                && SharedPrefUtils.getUdpBlockSplitTunnelEnabled(this);
        TrafficPolicy trafficPolicy = new TrafficPolicy(domainBlocker, connectionIndex, ipRoutingPolicy,
                modePriority, domainCheckStrategy, udpBlockVpnEnabled, udpBlockSplitTunnelEnabled);
        XLog.tag(TAG).i("Routing policy [direct=%d, blocked=%d, modePriority=%s, domainCheck=%s, udpBlockVpn=%b, udpBlockSplitTunnel=%b]",
                ipRoutingPolicy.directIndex().ruleCount(),
                ipRoutingPolicy.blockedIndex().ruleCount(),
                modePriority, domainCheckStrategy,
                udpBlockVpnEnabled, udpBlockSplitTunnelEnabled);

        boolean customDnsVpnEnabled = SharedPrefUtils.getCustomDnsVpnEnabled(this);
        String customDnsIpv4 = customDnsVpnEnabled && SharedPrefUtils.getCustomDnsIpv4Enabled(this)
                ? SharedPrefUtils.getCustomDnsIpv4(this) : null;
        String customDnsIpv6 = customDnsVpnEnabled && SharedPrefUtils.getCustomDnsIpv6Enabled(this)
                ? SharedPrefUtils.getCustomDnsIpv6(this) : null;

        DnsServers preFetchedDnsServers = (cachedDnsServers != null && cachedDnsServersServerId == serverEntity.getId())
                ? cachedDnsServers : null;

        connection = new FptnConnection(
                this,
                nextConnectionId.getAndIncrement(),
                serverEntity,
                currentIPAddress,
                networkType,
                maxReconnectCount,
                fallbackThreshold,
                delayBetweenAttempts,
                sniHostname,
                bypassCensorshipMethod,
                sniSpoofingMode,
                connectionStrategy,
                perAppVpnMode,
                appRules,
                preFetchedToken,
                connectivityManager,
                trafficPolicy,
                bypassAddresses,
                customDnsIpv4,
                customDnsIpv6,
                preFetchedDnsServers
        );
        connection.setConfigureVpnIntent(launchMainActivityPendingIntent);
        boolean canceled;
        synchronized (connectionLock) {
            canceled = Thread.currentThread().isInterrupted() || !connectionRequested || epoch != connectionEpoch;
            if (!canceled) {
                setActiveConnection(connection);
                connection.start();
            }
        }
        if (canceled) {
            XLog.tag(TAG).i("Connection attempt canceled before start — discarding connection [id=%d]", connection.getConnectionId());
            connection.shutdown();
        }
    }

    private IpRoutingIndex loadIpRoutingIndex(boolean enabled, IpRoutingStore.ListId id) {
        if (!enabled) {
            return null;
        }
        try {
            return IpRoutingIndex.loadOrBuild(this, id);
        } catch (RuntimeException | OutOfMemoryError e) {
            XLog.tag(TAG).w("Failed to load IP routing list %s: %s", id.name(), e.getMessage());
            return null;
        }
    }

    private void handleFallbackToAllServers(long attemptEpoch) {
        if (!isAttemptCurrent(attemptEpoch)) {
            return;
        }
        XLog.tag(TAG).i("Fallback: initiating all-server scan after repeated failures");
        try {
            String lastServerInfo = getActionConnectServerInfo();
            setActiveConnection(null);

            String sniHostname = SharedPrefUtils.getSniHostname(getApplicationContext());
            BypassCensorshipMethod bypassCensorshipMethod = SharedPrefUtils.getBypassCensorshipMethod(this);
            SniSpoofingMode sniSpoofingMode = null;
            if (bypassCensorshipMethod == BypassCensorshipMethod.SNI_REALITY) {
                sniSpoofingMode = SharedPrefUtils.getSniSpoofingMode(this);
            }
            int fallbackThreshold = SharedPrefUtils.getAutoFallbackThreshold(this);
            int delayBetweenAttempts = SharedPrefUtils.getDelayBetweenReconnect(this);

            // Deduct the cost of reconnects that triggered this fallback (once)
            int remainingBudget = remainingFallbackBudget.addAndGet(-fallbackThreshold);
            if (remainingBudget <= 0) {
                XLog.tag(TAG).e("Fallback: reconnection budget exhausted");
                disconnect(new PVNClientException(ErrorCode.ALL_SERVERS_UNREACHABLE));
                return;
            }

            int maxReconnectCount = SharedPrefUtils.getReconnectAttemptsCount(this);
            while (!Thread.currentThread().isInterrupted() && isAttemptCurrent(attemptEpoch)) {
                // Offline, or the link is up but unvalidated (dead uplink / captive portal):
                // scanning every server each second is pointless and drains the battery (inviting
                // an OEM process kill). Park in WAITING_FOR_NETWORK and resume via the network
                // callback instead.
                if (!NetworkUtils.isOnline(connectivityManager) || !NetworkUtils.isNetworkValidated(connectivityManager)) {
                    XLog.tag(TAG).i("Fallback: network unusable [online=%b, validated=%b] — suspending scan, waiting",
                            NetworkUtils.isOnline(connectivityManager),
                            NetworkUtils.isNetworkValidated(connectivityManager));
                    enterWaitingForNetwork(SELECTED_SERVER_ID_AUTO);
                    return;
                }
                int currentAttempt = maxReconnectCount - remainingFallbackBudget.get() + 1;
                String errorMessage = getString(R.string.try_number_fallback) + currentAttempt;
                updateNotificationWithMessage(text(R.string.connecting_auto), context -> context.getString(R.string.try_number_fallback) + currentAttempt);
                serviceStateMutableLiveData.postValue(FptnServiceState.builder()
                        .connectionState(ConnectionState.RECONNECTING)
                        .exception(new PVNClientException(errorMessage))
                        .serverInfo(getString(R.string.connecting_auto))
                        .build());

                List<ServerEntity> serverEntities = appDatabase.serverDAO().getVisibleServerList(false);
                if (SharedPrefUtils.getAutoFallbackFavoritesEnabled(this)) {
                    // Fallback-favorites: restrict the scan pool to starred servers. With no
                    // stars added the restriction cannot be honored — disconnect with a clear
                    // error instead of silently switching outside the favorites (the cold
                    // auto-select fails the same way).
                    List<ServerEntity> favoriteServers = appDatabase.serverDAO().getFavoriteVisibleServers();
                    if (favoriteServers.isEmpty()) {
                        XLog.tag(TAG).e("Fallback: no favorite servers added — disconnecting");
                        disconnect(new PVNClientException(ErrorCode.NO_FAVORITE_SERVERS));
                        return;
                    }
                    serverEntities = favoriteServers;
                }
                try {
                    SpeedTestResult loginResult = SpeedTestUtils.findServerByLogin(serverEntities, sniHostname, bypassCensorshipMethod, sniSpoofingMode);
                    if (loginResult == null || Thread.currentThread().isInterrupted() || !isAttemptCurrent(attemptEpoch)) {
                        return;
                    }
                    ServerEntity server = loginResult.getServerEntity();
                    if (server == null) {
                        XLog.tag(TAG).e("Fallback: all-server scan found no reachable server");
                        if (isAttemptCurrent(attemptEpoch)) {
                            disconnect(new PVNClientException(ErrorCode.ALL_SERVERS_UNREACHABLE));
                        }
                        return;
                    }
                    XLog.tag(TAG).i("Fallback: selected [id=%d] with %d scan budget remaining",
                            server.getId(), remainingFallbackBudget.get());
                    setSelectedServer(server.getId());
                    // Handoff from scan to a full connection attempt. The login probe passed, but
                    // the full establish (TUN + DNS + WebSocket) can still fail. Keep the session
                    // in restore mode so that failure routes back into retry/fallback instead of a
                    // terminal disconnect — otherwise a single handoff miss kills the service even
                    // with unlimited reconnect attempts configured.
                    restoringSession = true;
                    restoreRetryCount.set(0);
                    connectWithRemainingAttempts(server, sniHostname, loginResult.getAccessToken(), attemptEpoch);
                    return;
                } catch (PVNClientException scanException) {
                    if (!isAttemptCurrent(attemptEpoch)) {
                        return;
                    }
                    int remaining = remainingFallbackBudget.addAndGet(-1);
                    XLog.tag(TAG).e("Fallback: scan failed [code=%s], remaining budget=%d — retrying after %ds",
                            scanException.errorCode, remaining, delayBetweenAttempts);
                    if (remaining <= 0) {
                        XLog.tag(TAG).e("Fallback: reconnection budget exhausted");
                        disconnect(new PVNClientException(ErrorCode.ALL_SERVERS_UNREACHABLE));
                        return;
                    }
                    Thread.sleep((long) delayBetweenAttempts * 1000L);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | RuntimeException | UnknownHostException e) {
            if (!isAttemptCurrent(attemptEpoch)) {
                return;
            }
            XLog.tag(TAG).e("Fallback: unexpected error [type=%s]", e.getClass().getSimpleName());
            disconnect(new PVNClientException(e.getMessage()));
        }
    }

    @SuppressLint("WakelockTimeout")
    private synchronized void acquirePowerLock() {
        // release previous power lock
        releasePowerLock();
        // we need this lock so our service gets not affected by Doze Mode
        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        try {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, FPTN_SERVICE_POWER_LOCK);
            if (SharedPrefUtils.getKeepDeviceAwake(this)) {
                wakeLock.acquire();
                XLog.tag(TAG).i("Power lock acquired [mode=keep-awake]");
            } else {
                wakeLock.acquire(5000);
            }
        } catch (Exception e) {
            XLog.tag(TAG).e("Can't acquire power lock!", e);
        }
    }

    private synchronized void releasePowerLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
            } catch (Exception e) {
                XLog.tag(TAG).e("Can't release power lock!", e);
            }
        }
    }

    private synchronized void handleKeepDeviceAwakePreferenceChanged() {
        boolean keepAwake = SharedPrefUtils.getKeepDeviceAwake(this);
        FptnServiceState current = serviceStateMutableLiveData.getValue();
        ConnectionState state = current != null ? current.getConnectionState() : ConnectionState.DISCONNECTED;
        boolean holdable = connectionRequested
                && state != ConnectionState.WAITING_FOR_NETWORK
                && state != ConnectionState.BLOCKED;
        if (keepAwake) {
            if (holdable) {
                acquirePowerLock();
            } else {
                releasePowerLock();
            }
        } else if (holdable && state != ConnectionState.CONNECTED) {
            acquirePowerLock();
        } else {
            releasePowerLock();
        }
    }

    private void notifyTileListeningState() {
        TileService.requestListeningState(this, new ComponentName(this, FptnTileService.class));
        // Delayed retry: the system may rate-limit or deduplicate rapid requestListeningState()
        // calls, causing a DISCONNECTED notification to be silently dropped. A second attempt
        // 500 ms later recovers from this without interfering with a new connection — the check
        // guards against calling when the user has already reconnected.
        final Context appCtx = getApplicationContext();
        final ComponentName tileName = new ComponentName(this, FptnTileService.class);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (FptnTileService.getServiceStateMutableLiveData().getValue() == ConnectionState.DISCONNECTED) {
                TileService.requestListeningState(appCtx, tileName);
            }
        }, 500);
    }

    private void setActiveConnection(FptnConnection connection) {
        setActiveConnection(connection, true);
    }

    private void setActiveConnection(FptnConnection connection, boolean blockTraffic) {
        synchronized (connectionLock) {
            FptnConnection oldConnection = activeConnection.getAndSet(connection);
            if (oldConnection != null) {
                XLog.tag(TAG).i("Tearing down previous connection [id=%d, blockTraffic=%b]",
                        oldConnection.getConnectionId(), blockTraffic);
                if (blockTraffic) {
                    raiseBlockingTun();
                }
                oldConnection.shutdown();
            }
        }
    }

    private synchronized void raiseBlockingTun() {
        if (blockingTun != null && blockingTun.getFileDescriptor().valid()) {
            // Already blocking. Re-establishing would replace the VPN interface and create a
            // short no-VPN window on Android, so keep the existing blocking TUN.
            return;
        }
        ParcelFileDescriptor previous = blockingTun;
        Builder builder = new Builder();
        builder.setConfigureIntent(launchMainActivityPendingIntent);
        builder.addAddress(TUN_ADDRESS.getIpV4Address(), IP_V4_PREFIX_LENGTH);
        builder.addAddress(TUN_ADDRESS.getIpV6Address(), IP_V6_PREFIX_LENGTH);
        // Unreachable DNS servers inside the blocking TUN: without them the system resolver
        // falls back to the underlying network's DNS and leaks queries while traffic is blocked.
        builder.addDnsServer("10.10.0.2");
        builder.addDnsServer("fd00::2");
        builder.addRoute(ALL_SUBNET.getIpV4Address(), ALL_SUBNET.getV4prefix());
        builder.addRoute(ALL_SUBNET.getIpV6Address(), ALL_SUBNET.getV6prefix());
        try {
            builder.addDisallowedApplication(getPackageName());
        } catch (PackageManager.NameNotFoundException e) {
            XLog.tag(TAG).w("Package not found, skipping [pkg=%s]", getPackageName());
        }
        blockingTun = builder.establish();
        if (blockingTun != null) {
            onOwnTunEstablished();
        }
        if (previous != null) {
            try {
                previous.close();
            } catch (IOException e) {
                XLog.tag(TAG).d("Unable to close previous blocking TUN", e);
            }
            onOwnTunClosed();
        }
        if (blockingTun == null) {
            XLog.tag(TAG).e("Can't raise blocking TUN — VPN permission revoked");
        } else {
            XLog.tag(TAG).i("Blocking TUN raised [fd=%s]", blockingTun);
        }
    }

    synchronized void onBlockingTunReplacedByRealTun() {
        // The real VPN interface has just replaced the blocking one. Drop the stale fd now so
        // that a later kill-switch trigger does not mistake it for an active blocking TUN.
        closeBlockingTun();
    }

    private synchronized void closeBlockingTun() {
        if (blockingTun == null) {
            return;
        }
        try {
            blockingTun.close();
        } catch (IOException e) {
            XLog.tag(TAG).d("Unable to close blocking TUN", e);
        }
        blockingTun = null;
        onOwnTunClosed();
    }

    private synchronized boolean hasBlockingTun() {
        return blockingTun != null;
    }

    private void disconnect() {
        disconnect(null, null);
    }

    private void disconnect(PVNClientException exception) {
        disconnect(exception, null);
    }

    public static String resolveDisconnectReason(Context context, String key) {
        if (key == null) return null;
        switch (key) {
            case DISCONNECT_REASON_SYSTEM_REVOKED:    return context.getString(R.string.disconnect_reason_system_revoked);
            case DISCONNECT_REASON_CLOSED_UNEXPECTEDLY: return context.getString(R.string.disconnect_reason_closed_unexpectedly);
            case DISCONNECT_REASON_UNEXPECTED_ERROR:  return context.getString(R.string.disconnect_reason_unexpected_error);
            case DISCONNECT_REASON_NETWORK_CHANGE_BLOCKED: return context.getString(R.string.disconnect_reason_network_change_blocked);
            case DISCONNECT_REASON_VPN_CONFLICT: return context.getString(R.string.disconnect_reason_vpn_conflict);
            case DISCONNECT_REASON_VPN_REVOKED: return context.getString(R.string.disconnect_reason_vpn_revoked);
            default: return key;
        }
    }

    private void disconnect(PVNClientException exception, String disconnectReasonKey) {
        synchronized (disconnectLock) {
            disconnectLocked(exception, disconnectReasonKey);
        }
    }

    private void disconnectLocked(PVNClientException exception, String disconnectReasonKey) {
        synchronized (connectionLock) {
            connectionEpoch++;
            connectionRequested = false;
        }
        final boolean hadSession = activeConnection.get() != null
                || sessionEstablished
                || restoringSession;

        // Cancel any pending restore work so a scheduled retry can't resurrect a torn-down session.
        restoringSession = false;
        restoreRetryCount.set(0);
        restoreHandler.removeCallbacksAndMessages(null);
        // Stop an in-flight scan/connect task too — otherwise it can outlive this disconnect
        // and re-establish a session nobody asked for. Self-cancel (when disconnect runs inside
        // that very task) is harmless: nothing below blocks on the interrupt flag.
        Future<?> pendingAttempt = submittedConnectionAttempt;
        if (pendingAttempt != null && !pendingAttempt.isDone()) {
            pendingAttempt.cancel(true);
        }
        String disconnectReason = resolveDisconnectReason(this, disconnectReasonKey);
        if (exception == null && disconnectReason == null) {
            XLog.tag(TAG).w("DISCONNECT REASON: user action");
        } else if (disconnectReason != null) {
            XLog.tag(TAG).w("DISCONNECT REASON: %s", disconnectReason);
        } else {
            XLog.tag(TAG).w("DISCONNECT REASON: error [code=%s]", exception.errorCode);
        }
        boolean involuntary = exception != null
                || DISCONNECT_REASON_CLOSED_UNEXPECTEDLY.equals(disconnectReasonKey)
                || DISCONNECT_REASON_UNEXPECTED_ERROR.equals(disconnectReasonKey)
                || isNetworkChangeInProgress;
        boolean blockTraffic = involuntary && SharedPrefUtils.getKillSwitchEnabled(this);
        // Explicitly raise the blocking TUN for Kill Switch if needed.
        // Must happen before setActiveConnection: activeConnection may already be null
        // (e.g., a failed auto-select before any connection object was created).
        if (blockTraffic) {
            raiseBlockingTun();
        }
        // stop and null existed connection
        setActiveConnection(null, blockTraffic);
        boolean killSwitchHold = blockTraffic && hasBlockingTun();
        ConnectionState finalState = killSwitchHold ? ConnectionState.BLOCKED : ConnectionState.DISCONNECTED;
        String errorText = null;
        NotificationText errorNotificationText = null;
        if (exception != null) {
            if (exception.errorCode != ErrorCode.UNKNOWN_ERROR) {
                String errorCodeValue = exception.errorCode.getValue();
                SharedPrefUtils.saveLastErrorNotificationDescriptor(this, ERROR_DESCRIPTOR_RESOURCE_PREFIX + errorCodeValue);
                errorText = getStringResourceByName(this, errorCodeValue);
                errorNotificationText = context -> getStringResourceByName(context, errorCodeValue);
            } else {
                String exceptionMessage = exception.errorMessage;
                SharedPrefUtils.saveLastErrorNotificationDescriptor(this,
                        exceptionMessage != null ? ERROR_DESCRIPTOR_RAW_PREFIX + exceptionMessage : null);
                errorText = exceptionMessage;
                errorNotificationText = context -> exceptionMessage;
            }
        }
        if (killSwitchHold) {
            NotificationText reasonText;
            if (exception != null) {
                if (exception.errorCode != ErrorCode.UNKNOWN_ERROR) {
                    String errorCodeValue = exception.errorCode.getValue();
                    reasonText = context -> {
                        String localized = getStringResourceByName(context, errorCodeValue);
                        return localized != null ? localized : (disconnectReason != null ? disconnectReason : "");
                    };
                } else {
                    String exceptionMessage = exception.errorMessage;
                    reasonText = context -> exceptionMessage != null ? exceptionMessage : "";
                }
            } else {
                String reasonKey = disconnectReasonKey;
                reasonText = context -> {
                    String localized = resolveDisconnectReason(context, reasonKey);
                    return localized != null ? localized : "";
                };
            }
            updateNotificationWithMessage(text(R.string.kill_switch_blocked), reasonText);
        } else {
            closeBlockingTun();
            // remove service from foreground - and remove notification
            stopForeground(STOP_FOREGROUND_REMOVE);
            // sometimes need to remove notification explicitly
            removeForegroundNotification();
        }
        if (exception != null && coldConnectAttempt && !sessionEstablished
                && ErrorCode.Companion.isServerUnreachable(exception.errorCode)) {
            coldConnectAttempt = false;
            int failuresInRow = SharedPrefUtils.getConnectFailuresInRow(this) + 1;
            SharedPrefUtils.saveConnectFailuresInRow(this, failuresInRow);
            XLog.tag(TAG).w("Connect from scratch failed [code=%s, failuresInRow=%d]",
                    exception.errorCode, failuresInRow);
        }

        if (errorText != null) {
            showErrorNotification(errorNotificationText);
        }

        // Release wakelock
        releasePowerLock();

        // unregister network callbacks
        unregisterNetworkWaitCallback();
        unregisterNetworkCallback();

        final boolean needResetServer = hadSession
                && (SharedPrefUtils.getResetSelectedServerEnabled(this)
                || (SharedPrefUtils.getResetSelectedServerOnExceptionEnabled(this) && exception != null));

        if (needResetServer) {
            XLog.tag(TAG).i("DISCONNECT DEBUG: Resetting server in DB and SharedPreferences");
            try {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    // WARNING: disconnect() may be called from the service's onDestroy(),
                    // which runs on the MAIN thread. Directly accessing Room on the main
                    // thread throws IllegalStateException: "Cannot access database on the main thread"
                    // on newer Android versions (13+/14+/16), causing a RuntimeException and app crash.
                    // Therefore, execute the database operation on a background thread and wait for it to finish.
                    final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                    final java.util.concurrent.atomic.AtomicReference<Exception> errorRef = new java.util.concurrent.atomic.AtomicReference<>();

                    executorService.submit(() -> {
                        try {
                            appDatabase.serverDAO().resetSelected();
                        } catch (Exception e) {
                            errorRef.set(e);
                        } finally {
                            latch.countDown();
                        }
                    });

                    // Wait for the background database request to complete (with a timeout to avoid waiting indefinitely).
                    // 300 ms is a good compromise: it is enough for the resetSelected() SQL query to complete on 99% of devices,
                    // while the delay is barely noticeable to the user. If the database operation hasn't finished in time, that's fine;
                    // the UI will display the server, which will be reset slightly later in the background.
                    latch.await(300, java.util.concurrent.TimeUnit.MILLISECONDS);

                    SharedPrefUtils.saveLastSelectedServerId(this, Constants.SELECTED_SERVER_ID_AUTO);
                    if (errorRef.get() != null) {
                        XLog.tag(TAG).e("Failed to reset selected server [type=%s]", errorRef.get().getClass().getSimpleName());
                    } else {
                        XLog.tag(TAG).i("DISCONNECT DEBUG: Reset completed successfully");
                    }
                } else {
                    appDatabase.serverDAO().resetSelected();
                    SharedPrefUtils.saveLastSelectedServerId(this, Constants.SELECTED_SERVER_ID_AUTO);
                    XLog.tag(TAG).i("DISCONNECT DEBUG: Reset completed successfully");
                }
            } catch (Exception e) {
                XLog.tag(TAG).e("Failed to reset selected server [type=%s]", e.getClass().getSimpleName());
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
        } else {
            XLog.tag(TAG).i("DISCONNECT DEBUG: Skipping server reset (preserving current selection)");
        }

        // NOW update the UI with the state. The database and SharedPreferences are already cleared!
        setConnectionState(finalState, exception, disconnectReason, disconnectReasonKey);

        // Reset the session flag AT THE VERY END so that raiseBlockingTun() above can complete.
        // This also prevents the server from being reset in the database again if disconnect() is called repeatedly
        // (for example, when the user presses "Disconnect" after the Kill Switch has been triggered).
        sessionEstablished = false;

        if (!killSwitchHold) {
            // stop service
            stopSelf();
        }
    }

    private void removeForegroundNotification() {
        currentNotificationContent = null;
        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        notificationManager.cancel(Constants.MAIN_CONNECTED_NOTIFICATION_ID);
    }

    private void startForegroundWithNotification(NotificationText title) {
        currentNotificationContent = new NotificationContent(title, EMPTY_TEXT);
        Context context = getLocalizedContext();
        Notification notification = createNotification(context, title.resolve(context), "");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(Constants.MAIN_CONNECTED_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED);
        } else {
            startForeground(Constants.MAIN_CONNECTED_NOTIFICATION_ID, notification);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (manager != null) {
                    manager.cancel(Constants.MAIN_CONNECTED_NOTIFICATION_ID);
                    manager.notify(Constants.MAIN_CONNECTED_NOTIFICATION_ID, notification);
                }
            } catch (Exception e) {
                XLog.tag(TAG).w("Failed to suppress notification animation: %s", e.getMessage());
            }
        }
    }

    private void updateNotificationWithMessage(NotificationText title, NotificationText message) {
        NotificationContent content = new NotificationContent(title, message);
        currentNotificationContent = content;
        renderMainNotification(content);
    }

    private Notification createNotification(Context context, String title, String message) {
        // In Api level 24 an above, there is no icon in design!!!
        Notification.Action actionDisconnect = new Notification.Action.Builder(null, context.getString(R.string.disconnect_action), disconnectPendingIntent)
                .build();
        Notification.Builder builder = NotificationUtils.createNotificationBuilder(context, Constants.MAIN_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_logo)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setVisibility(Notification.VISIBILITY_PUBLIC) // Show this notification in its entirety on all lockscreens and while screen sharing.
                .setOnlyAlertOnce(true) // so when data is updated don't make sound and alert in android 8.0+
                .setAutoCancel(false) // for not remove notification after press it
                .setOngoing(true) // user can't close notification (works only when screen locked)
                .addAction(actionDisconnect)
                .setContentIntent(launchMainActivityPendingIntent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_DEFERRED); // foreground service notification behavior
        }
        return builder.build();
    }

    private void showReconnectionFailedNotification() {
        notifyReconnectionFailedNotification(getLocalizedContext(), launchMainActivityPendingIntent);
    }

    private static void notifyReconnectionFailedNotification(Context context, PendingIntent launchIntent) {
        Notification notification = NotificationUtils.createNotificationBuilder(context, Constants.MAIN_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_logo)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentTitle(context.getString(R.string.reconnecting_failed))
                .setContentIntent(launchIntent)
                .setAutoCancel(true) // if you tap on notification - opens activity and notification dismissed
                .build();

        NotificationManager notificationManager = (NotificationManager) context.getSystemService(
                NOTIFICATION_SERVICE);
        notificationManager.notify(Constants.INFO_NOTIFICATION_NOTIFICATION_ID, notification);
    }

    private void showErrorNotification(NotificationText messageText) {
        currentErrorNotificationText = messageText;
        lastErrorNotificationText = messageText;
        notifyErrorNotification(getLocalizedContext(), messageText, reconnectPendingIntent);
    }

    private static void notifyErrorNotification(Context context, NotificationText messageText, PendingIntent reconnectIntent) {
        Notification.Action actionDisconnect = new Notification.Action.Builder(null, context.getString(R.string.reconnect_action), reconnectIntent)
                .build();
        Notification notification = NotificationUtils.createNotificationBuilder(context, Constants.ERROR_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_logo)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentTitle(context.getString(R.string.error))
                .setContentText(messageText.resolve(context))
                .setAutoCancel(true) // if you tap on notification - opens activity and notification dismissed
                .setContentIntent(createLaunchMainActivityPendingIntent(context))
                .addAction(actionDisconnect)
                .build();

        NotificationManager notificationManager = (NotificationManager) context.getSystemService(
                NOTIFICATION_SERVICE);
        notificationManager.notify(Constants.ERROR_CONNECTED_NOTIFICATION_ID, notification);
    }

}
