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

package org.fptn.vpn.ui.home;

import static org.fptn.vpn.utils.ResourcesUtils.getStringResourceByName;

import android.app.Application;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.R;
import org.fptn.vpn.database.AppDatabase;
import org.fptn.vpn.database.entity.ServerEntity;
import org.fptn.vpn.enums.ConnectionState;
import org.fptn.vpn.enums.NetworkType;
import org.fptn.vpn.services.vpn.FptnService;
import org.fptn.vpn.services.vpn.FptnServiceState;
import org.fptn.vpn.ui.common.AppLanguageState;

import org.fptn.vpn.utils.AppLocaleUtils;
import org.fptn.vpn.utils.NetworkUtils;
import org.fptn.vpn.utils.SharedPrefUtils;
import org.fptn.vpn.utils.TimeUtils;
import org.fptn.vpn.vpnclient.exception.ErrorCode;
import org.fptn.vpn.vpnclient.exception.PVNClientException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import kotlin.Pair;
import kotlin.Triple;
import lombok.Getter;

public class HomeActivityViewModel extends AndroidViewModel {
    private static final String TAG = HomeActivityViewModel.class.getSimpleName();

    @Getter
    private final MutableLiveData<FptnServiceState> serviceStateMutableLiveData = new MutableLiveData<>(FptnServiceState.INITIAL);

    /* Only for show on views */
    @Getter
    private final MutableLiveData<String> timerTextLiveData = new MutableLiveData<>(getApplication().getString(R.string.zero_time));
    @Getter
    private final MutableLiveData<String> downloadSpeedAsStringLiveData = new MutableLiveData<>(getApplication().getString(R.string.zero_speed));
    @Getter
    private final MutableLiveData<String> uploadSpeedAsStringLiveData = new MutableLiveData<>(getApplication().getString(R.string.zero_speed));
    @Getter
    private final MutableLiveData<String> errorTextLiveData = new MutableLiveData<>("");
    @Getter
    private final MutableLiveData<String> statusTextLiveData = new MutableLiveData<>();
    @Getter
    private final MutableLiveData<List<ServerEntity>> serverDtoListLiveData = new MutableLiveData<>(List.of());
    @Getter
    private final MutableLiveData<String> connectedServerInfoLiveData = new MutableLiveData<>();
    @Getter
    private final MutableLiveData<String> downloadTrafficLiveData = new MutableLiveData<>("0 B");
    @Getter
    private final MutableLiveData<String> uploadTrafficLiveData = new MutableLiveData<>("0 B");
    @Getter
    private final MutableLiveData<long[]> speedSampleLiveData = new MutableLiveData<>();

    // Written out explicitly (instead of relying on Lombok's @Getter) for the LiveData fields
    // the Compose HomeScreen needs: Kotlin's Java-interop stub generation runs before the
    // Lombok annotation processor, so Kotlin call sites can't see Lombok-generated accessors.
    public MutableLiveData<FptnServiceState> getServiceStateMutableLiveData() {
        return serviceStateMutableLiveData;
    }

    public MutableLiveData<String> getTimerTextLiveData() {
        return timerTextLiveData;
    }

    public MutableLiveData<String> getDownloadSpeedAsStringLiveData() {
        return downloadSpeedAsStringLiveData;
    }

    public MutableLiveData<String> getUploadSpeedAsStringLiveData() {
        return uploadSpeedAsStringLiveData;
    }

    public MutableLiveData<String> getStatusTextLiveData() {
        return statusTextLiveData;
    }

    public MutableLiveData<List<ServerEntity>> getServerDtoListLiveData() {
        return serverDtoListLiveData;
    }

    public MutableLiveData<String> getConnectedServerInfoLiveData() {
        return connectedServerInfoLiveData;
    }

    public MutableLiveData<String> getDownloadTrafficLiveData() {
        return downloadTrafficLiveData;
    }

    public MutableLiveData<String> getUploadTrafficLiveData() {
        return uploadTrafficLiveData;
    }

    public MutableLiveData<long[]> getSpeedSampleLiveData() {
        return speedSampleLiveData;
    }

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    // One pool for all ping-cycle batches — do not create new pools for each cycle.
    // Previously, 5 pools of 8 threads were created for each ping cycle, resulting in ~40 threads.
    private final ExecutorService batchPingExecutor = Executors.newFixedThreadPool(BATCH_SIZE);
    private final AppDatabase appDatabase = AppDatabase.getInstance(getApplication());

    // observers
    private final Observer<FptnServiceState> serviceStateObserver;
    private volatile FptnServiceState lastServiceState = FptnServiceState.INITIAL;
    private volatile PVNClientException lastException;
    private final Runnable languageChangeListener = this::refreshLocalizedTexts;

    // Observers registered on the currently bound FptnService's LiveData by subscribeService();
    // kept here so unsubscribe() can remove them instead of leaking a new set on every rebind.
    private FptnService subscribedService;
    private Observer<Triple<String, String, Long>> speedAndDurationObserver;
    private Observer<Pair<Long, Long>> trafficBytesObserver;
    private Observer<long[]> rawSpeedBpsObserver;
    private Observer<FptnServiceState> serviceServiceStateObserver;

    // for pingers
    public static volatile List<ServerEntity> lastPingedServers = null;
    private final ConnectivityManager connectivityManager;
    private final ExecutorService pingExecutorService = Executors.newSingleThreadExecutor();
    private volatile boolean isPingCheckingActive = false;
    private final AtomicLong pingRunId = new AtomicLong(0);
    private final AtomicLong pingRefreshGeneration = new AtomicLong(0);
    private java.util.concurrent.Future<?> pingFuture = null;
    public static final int PING_DELAY_MILLIS = 1000;
    public static final int BATCH_SIZE = 8;
    private static final long PING_CYCLE_INTERVAL_MILLIS = 5 * 60 * 1000L;
    private volatile long lastPingCycleTime = 0L;
    private volatile NetworkType lastNetworkType = NetworkType.UNKNOWN;
    private volatile boolean lastNetworkOnline = false;
    private volatile boolean lastNetworkValidated = false;
    private volatile Network lastDefaultNetwork = null;
    private ConnectivityManager.NetworkCallback networkCallback = null;

    public HomeActivityViewModel(@NonNull Application application) {
        super(application);

        statusTextLiveData.setValue(localizedContext().getString(R.string.disconnected));
        connectivityManager = (ConnectivityManager) application.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivityManager != null) {
            lastDefaultNetwork = connectivityManager.getActiveNetwork();
            lastNetworkType = NetworkUtils.getActiveNetworkType(connectivityManager);
            lastNetworkOnline = NetworkUtils.isOnline(connectivityManager);
            lastNetworkValidated = NetworkUtils.isNetworkValidated(connectivityManager);
            registerNetworkCallback();
        }

        serviceStateObserver = fptnServiceState -> {
            if (fptnServiceState != null) {
                lastServiceState = fptnServiceState;
                lastException = fptnServiceState.getException();
                ConnectionState connectionState = fptnServiceState.getConnectionState();
                String label = resolveStatusText(fptnServiceState);
                if (label != null) {
                    statusTextLiveData.postValue(label);
                }
                if (connectionState == ConnectionState.DISCONNECTED) {
                    resetErrorMessage();
                    refreshServerListFromDB();
                }

                PVNClientException exception = fptnServiceState.getException();
                if (exception != null && connectionState != ConnectionState.BLOCKED) {
                    handlePVNClientException(exception);
                }
            }
        };
        serviceStateMutableLiveData.observeForever(serviceStateObserver);
        AppLanguageState.INSTANCE.addLanguageChangeListener(languageChangeListener);
    }

    private Context localizedContext() {
        return AppLocaleUtils.localizedContext(getApplication());
    }

    private String resolveStatusText(FptnServiceState state) {
        Context context = localizedContext();
        return switch (state.getConnectionState()) {
            case DISCONNECTED -> {
                String reason = resolveDisconnectReasonText(state);
                yield (reason != null && !reason.isEmpty())
                        ? reason
                        : context.getString(R.string.disconnected);
            }
            case WAITING_FOR_NETWORK -> context.getString(R.string.waiting_for_network);
            case CONNECTING -> context.getString(R.string.connecting);
            case CONNECTED -> context.getString(R.string.connected);
            case BLOCKED -> context.getString(R.string.kill_switch_blocked);
            case RECONNECTING -> null;
        };
    }

    private String resolveDisconnectReasonText(FptnServiceState state) {
        String key = state.getDisconnectReasonKey();
        if (key != null && !key.isEmpty()) {
            return FptnService.resolveDisconnectReason(localizedContext(), key);
        }
        return state.getDisconnectReason();
    }

    private void refreshLocalizedTexts() {
        FptnServiceState state = lastServiceState;
        if (state == null) {
            return;
        }
        String label = resolveStatusText(state);
        PVNClientException exception = lastException;
        if (exception != null && state.getConnectionState() != ConnectionState.BLOCKED) {
            label = localizedExceptionMessage(exception);
        }
        if (label != null) {
            statusTextLiveData.postValue(label);
        }
    }

    private void registerNetworkCallback() {
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                handleNetworkChanged(network, connectivityManager.getNetworkCapabilities(network));
            }

            @Override
            public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities networkCapabilities) {
                handleNetworkChanged(network, networkCapabilities);
            }

            @Override
            public void onLost(@NonNull Network network) {
                handleNetworkLost(network);
            }
        };
        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback);
        } catch (RuntimeException e) {
            XLog.tag(TAG).e("Failed to register network callback: %s", e.getMessage());
            networkCallback = null;
        }
    }

    private synchronized void handleNetworkChanged(Network network, NetworkCapabilities capabilities) {
        NetworkType newType = capabilities != null
                ? NetworkUtils.getNetworkType(capabilities)
                : NetworkType.UNKNOWN;
        boolean online = NetworkUtils.isOnline(connectivityManager);
        boolean validated = NetworkUtils.isNetworkValidated(connectivityManager);
        boolean typeChanged = newType != NetworkType.UNKNOWN
                && lastNetworkType != NetworkType.UNKNOWN
                && newType != lastNetworkType;
        boolean firstKnownType = lastNetworkType == NetworkType.UNKNOWN && newType != NetworkType.UNKNOWN;
        boolean networkRestored = (online && !lastNetworkOnline) || (validated && !lastNetworkValidated);
        boolean networkSwitched = network != null
                && lastDefaultNetwork != null
                && !network.equals(lastDefaultNetwork);

        lastDefaultNetwork = network;
        if (newType != NetworkType.UNKNOWN) {
            lastNetworkType = newType;
        }
        lastNetworkOnline = online;
        lastNetworkValidated = validated;

        if (typeChanged || firstKnownType || networkRestored || networkSwitched) {
            XLog.tag(TAG).i(
                    "Network changed [type=%s, online=%b, validated=%b] — resetting ping cycle",
                    newType, online, validated);
            requestPingRefresh();
        }
    }

    private synchronized void handleNetworkLost(Network network) {
        if (lastDefaultNetwork != null && !lastDefaultNetwork.equals(network)) {
            return;
        }
        lastDefaultNetwork = null;
        lastNetworkType = NetworkType.UNKNOWN;
        lastNetworkOnline = false;
        lastNetworkValidated = false;
        XLog.tag(TAG).i("Default network lost — resetting ping cycle");
        requestPingRefresh();
    }

    private void requestPingRefresh() {
        pingRefreshGeneration.incrementAndGet();
        lastPingCycleTime = 0L;
    }

    public void startCheckingPing() {
        // Prevent multiple loops from starting
        if (isPingCheckingActive) return;
        isPingCheckingActive = true;

        XLog.tag(TAG).i("Ping check loop started");

        // Save the Future so that stopCheckingPing() can actually interrupt the thread.
        // Without this, the thread continues running until the next flag check,
        // and a new startCheckingPing() call starts a parallel thread, causing a leak.
        // Each run also gets its own id: a stopped run may still be finishing a batch
        // (CompletableFuture.join() is uninterruptible), and once it does wake up it must
        // neither keep looping nor clear the active flag of a newer run started meanwhile.
        final long runId = pingRunId.incrementAndGet();
        pingFuture = pingExecutorService.submit(() -> {
            while (isPingCheckingActive && pingRunId.get() == runId) {
                List<ServerEntity> servers = serverDtoListLiveData.getValue();
                if (servers == null || servers.isEmpty()) {
                    try {
                        Thread.sleep(PING_DELAY_MILLIS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    continue;
                }

                long now = System.currentTimeMillis();
                if (lastPingCycleTime != 0 && now - lastPingCycleTime < PING_CYCLE_INTERVAL_MILLIS) {
                    try {
                        Thread.sleep(PING_DELAY_MILLIS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    continue;
                }
                long cycleGeneration = pingRefreshGeneration.get();
                lastPingCycleTime = now;

                XLog.tag(TAG).d("Ping cycle triggered [servers=%d]", servers.size());

                if (pingRefreshGeneration.get() != cycleGeneration) {
                    lastPingCycleTime = 0L;
                    continue;
                }

                // Check is internet connection available
                if (NetworkUtils.isOnline(connectivityManager)) {
                    // Filter out AUTO and create a working list to avoid concurrent modification issues
                    List<ServerEntity> targets = new ArrayList<>();
                    for (ServerEntity s : servers) {
                        if (s != ServerEntity.AUTO) {
                            targets.add(s);
                        }
                    }

                    // Process in batches
                    for (int i = 0; i < targets.size(); i += BATCH_SIZE) {
                        if (pingRefreshGeneration.get() != cycleGeneration) {
                            XLog.tag(TAG).d("Ping cycle superseded by network change");
                            lastPingCycleTime = 0L;
                            break;
                        }
                        // Calculate the end of the current batch
                        int end = Math.min(i + BATCH_SIZE, targets.size());
                        List<ServerEntity> batch = targets.subList(i, end);

                        // Reuse the shared batchPingExecutor instead of creating a new pool for each batch.
                        // Do not call shutdown(); the pool lives as long as the ViewModel.
                        try {
                            List<CompletableFuture<Void>> futures = new ArrayList<>();

                            for (ServerEntity server : batch) {
                                futures.add(CompletableFuture.runAsync(() -> {
                                    long startTime = System.currentTimeMillis();
                                    try (Socket socket = new Socket()) {
                                        // Connect with a timeout
                                        socket.connect(new InetSocketAddress(server.getHost(), server.getPort()), 5000);
                                        server.setPingMs(System.currentTimeMillis() - startTime);

                                        XLog.tag(TAG).d("Ping result [server=%s, ms=%d]", server.getServerInfo(), server.getPingMs());
                                    } catch (IOException e) {
                                        server.setPingMs(-1);
                                    }
                                }, batchPingExecutor));
                            }

                            // Wait for the current batch to finish before starting the next
                            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
                        } finally {
                            // No shutdown — the pool is reused for subsequent batches
                        }

                        if (pingRefreshGeneration.get() != cycleGeneration) {
                            XLog.tag(TAG).d("Ping cycle results discarded after network change");
                            lastPingCycleTime = 0L;
                            break;
                        }

                        // Update the UI with new ping values.
                        // Do NOT re-post the snapshot list itself: favorite/selected/sort may
                        // have changed mid-cycle (e.g. a star toggled while pings are loading),
                        // and re-posting these (stale) entities would revert the UI.
                        // refreshServerListFromDB() re-reads the DB and copies pings from
                        // lastPingedServers, so ping results survive with fresh row state.
                        lastPingedServers = new ArrayList<>(servers);
                        refreshServerListFromDB();

                        // Wait before taking the next batch
                        try {
                            Thread.sleep(PING_DELAY_MILLIS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            // The cycle was cut short: let the next start run a full cycle
                            // instead of waiting out the 5-minute interval with the servers
                            // from the remaining batches still unpinged.
                            lastPingCycleTime = 0;
                            return;
                        }
                        if (pingRefreshGeneration.get() != cycleGeneration) {
                            lastPingCycleTime = 0L;
                            break;
                        }
                    }
                    if (pingRefreshGeneration.get() != cycleGeneration) {
                        lastPingCycleTime = 0L;
                    }
                } else {
                    if (pingRefreshGeneration.get() != cycleGeneration) {
                        lastPingCycleTime = 0L;
                        continue;
                    }
                    XLog.tag(TAG).w("No active internet connection — skipping ping cycle");
                    for (ServerEntity server : servers) {
                        server.setPingMs(-1);
                    }
                    lastPingedServers = new ArrayList<>(servers);
                    refreshServerListFromDB();
                    if (pingRefreshGeneration.get() != cycleGeneration) {
                        lastPingCycleTime = 0L;
                    }
                }
            }
        });
    }

    public void stopCheckingPing() {
        isPingCheckingActive = false;
        pingRunId.incrementAndGet();
        // Actually cancel the task and interrupt the thread.
        // cancel(true) sends an interrupt signal — the thread will exit Thread.sleep()
        // and socket.connect() immediately instead of waiting for the next iteration.
        if (pingFuture != null) {
            pingFuture.cancel(true);
            pingFuture = null;
        }
    }

    public void refreshServerListFromDB() {
        executorService.submit(() -> {
            // One-time migration: recalculate countryCode for all servers in the database.
            // This is needed for servers saved before the CountryFlags.kt update, as their countryCode
            // in the database may be empty or outdated (e.g., Turkey → null instead of TR).
            // Runs in the background without blocking the user.
            try {
                List<ServerEntity> existing = appDatabase.serverDAO().getServerList();
                for (ServerEntity server : existing) {
                    String freshCode = org.fptn.vpn.utils.CountryFlags.getCountryCodeFromHostName(server.getName());
                    if (freshCode != null && !freshCode.isEmpty() && !freshCode.equals(server.getCountryCode())) {
                        appDatabase.serverDAO().updateCountryCode(server.getId(), freshCode);
                    }
                }
            } catch (Exception e) {
                android.util.Log.w("HomeActivityViewModel", "Failed to migrate country codes: " + e.getMessage());
            }

            List<ServerEntity> serverList = new ArrayList<>();
            serverList.add(ServerEntity.AUTO);
            // Favorites-first is a display mode: with the feature disabled the dropdown
            // must show the plain server order, not the floated one. The favorite flags
            // stay in the DB, so re-enabling brings the floated order back.
            if (SharedPrefUtils.getFavoritesEnabled(getApplication())) {
                serverList.addAll(appDatabase.serverDAO().getServersForDisplay());
            } else {
                serverList.addAll(appDatabase.serverDAO().getVisibleServerList());
            }

            // copy previous pings
            if (lastPingedServers != null) {
                for (ServerEntity loaded : serverList) {
                    for (ServerEntity pinged : lastPingedServers) {
                        if (loaded.getHost().equals(pinged.getHost()) && loaded.getPort() == pinged.getPort()) {
                            loaded.setPingMs(pinged.getPingMs());
                            break;
                        }
                    }
                }
            }
            serverDtoListLiveData.postValue(serverList);
        });
    }

        public void saveSelectedServerToDatabase(int serverId) {
        executorService.submit(() -> {
            try {
                appDatabase.serverDAO().setSelected(serverId);
                XLog.tag(TAG).d("Saved selected server to database [id=%d]", serverId);
            } catch (Exception e) {
                XLog.tag(TAG).e("Failed to save selected server: %s", e.getMessage());
            }
        });
    }

    public void toggleFavorite(int serverId) {
        executorService.submit(() -> {
            try {
                appDatabase.serverDAO().toggleFavorite(serverId);
                XLog.tag(TAG).d("Toggled favorite for server [id=%d]", serverId);
                refreshServerListFromDB();
            } catch (Exception e) {
                XLog.tag(TAG).e("Failed to toggle favorite for server [id=%d]: %s", serverId, e.getMessage());
            }
        });
    }

    private String localizedExceptionMessage(PVNClientException exception) {
        ErrorCode errorCode = exception.errorCode;
        if (errorCode != ErrorCode.UNKNOWN_ERROR) {
            return getStringResourceByName(localizedContext(), errorCode.getValue());
        }
        return exception.errorMessage;
    }

    private void handlePVNClientException(PVNClientException exception) {
        ErrorCode errorCode = exception.errorCode;
        if (errorCode != ErrorCode.UNKNOWN_ERROR) {
            String msg = localizedExceptionMessage(exception);
            XLog.tag(TAG).e("VPN error [code=%s]: %s", errorCode, msg);
            statusTextLiveData.postValue(msg);
        } else {
            statusTextLiveData.postValue(exception.errorMessage);
        }
    }

    public void resetErrorMessage() {
        errorTextLiveData.postValue("");
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        AppLanguageState.INSTANCE.removeLanguageChangeListener(languageChangeListener);

        // Stop the ping loop first and interrupt the thread.
        isPingCheckingActive = false;
        pingRunId.incrementAndGet();
        if (pingFuture != null) {
            pingFuture.cancel(true);
            pingFuture = null;
        }
        if (networkCallback != null && connectivityManager != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (IllegalArgumentException e) {
                XLog.tag(TAG).w("Network callback already unregistered: %s", e.getMessage());
            }
            networkCallback = null;
        }

        serviceStateMutableLiveData.removeObserver(serviceStateObserver);
        unsubscribe();
        executorService.shutdown();
        pingExecutorService.shutdown();
        batchPingExecutor.shutdown();   //clean up the batch executor
    }

    public void subscribeService(FptnService service) {
        // Guard against leaking a duplicate set of observers if a new service connection comes
        // in (e.g. rebind) before the previous one was unsubscribed.
        unsubscribe();
        subscribedService = service;

        speedAndDurationObserver = speedAndDuration -> {
            if (speedAndDuration != null) {
                downloadSpeedAsStringLiveData.postValue(speedAndDuration.getFirst());
                uploadSpeedAsStringLiveData.postValue(speedAndDuration.getSecond());
                timerTextLiveData.postValue(TimeUtils.getTime(speedAndDuration.getThird()));
            }
        };
        service.getSpeedAndDurationMutableLiveData().observeForever(speedAndDurationObserver);

        trafficBytesObserver = traffic -> {
            if (traffic != null) {
                downloadTrafficLiveData.postValue(formatBytes(traffic.getFirst()));
                uploadTrafficLiveData.postValue(formatBytes(traffic.getSecond()));
            }
        };
        service.getTrafficBytesLiveData().observeForever(trafficBytesObserver);

        rawSpeedBpsObserver = bps -> {
            if (bps != null) {
                speedSampleLiveData.postValue(bps);
            }
        };
        service.getRawSpeedBpsLiveData().observeForever(rawSpeedBpsObserver);

        serviceServiceStateObserver = serverState -> {
            serviceStateMutableLiveData.postValue(serverState);

            Optional.ofNullable(serverState).map(FptnServiceState::getConnectionState)
                    .filter(ConnectionState::isActiveState)
                    .ifPresent(state -> {
                        String info = serverState.getServerInfo() != null
                                ? serverState.getServerInfo()
                                : service.getActionConnectServerInfo();
                        connectedServerInfoLiveData.postValue(info);
                    });
        };
        service.getServiceStateMutableLiveData().observeForever(serviceServiceStateObserver);
    }

    public void unsubscribe() {
        if (subscribedService == null) {
            return;
        }
        subscribedService.getSpeedAndDurationMutableLiveData().removeObserver(speedAndDurationObserver);
        subscribedService.getTrafficBytesLiveData().removeObserver(trafficBytesObserver);
        subscribedService.getRawSpeedBpsLiveData().removeObserver(rawSpeedBpsObserver);
        subscribedService.getServiceStateMutableLiveData().removeObserver(serviceServiceStateObserver);
        subscribedService = null;
    }

    private static String formatBytes(long bytes) {
        if (bytes >= 1_000_000_000L) {
            return String.format("%.2f GB", bytes / 1_000_000_000.0);
        } else if (bytes >= 1_000_000L) {
            return String.format("%.2f MB", bytes / 1_000_000.0);
        } else if (bytes >= 1_000L) {
            return String.format("%.2f KB", bytes / 1_000.0);
        } else {
            return bytes + " B";
        }
    }
}
