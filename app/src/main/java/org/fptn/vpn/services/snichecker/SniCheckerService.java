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

package org.fptn.vpn.services.snichecker;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ServiceInfo;
import android.content.res.Resources;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Pair;

import androidx.lifecycle.MutableLiveData;

import com.elvishew.xlog.XLog;

import org.fptn.vpn.R;
import org.fptn.vpn.core.common.Constants;
import org.fptn.vpn.database.AppDatabase;
import org.fptn.vpn.database.entity.ServerEntity;
import org.fptn.vpn.enums.BypassCensorshipMethod;
import org.fptn.vpn.enums.ConnectionState;
import org.fptn.vpn.enums.SniSpoofingMode;
import org.fptn.vpn.services.tile.FptnTileService;
import org.fptn.vpn.ui.MainActivity;
import org.fptn.vpn.ui.navigation.AppRoute;
import org.fptn.vpn.utils.AppLocaleUtils;
import org.fptn.vpn.utils.NotificationUtils;
import org.fptn.vpn.utils.SharedPrefUtils;

import java.io.BufferedReader;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import lombok.Getter;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
public class SniCheckerService extends Service {
    private static final String TAG = SniCheckerService.class.getSimpleName();
    private static volatile SniCheckerService instance;

    public static final String SELECTED_SERVER = "SELECTED_SERVER";
    public static final String RESET_CHECKED_EXTRA = "RESET_CHECKED";
    public static final String BYPASS_METHOD = "BYPASS_METHOD";

    public static final String ACTION_START = "SniCheckerService:START";
    public static final String ACTION_STOP = "SniCheckerService:STOP";
    public static final String ACTION_PAUSE = "SniCheckerService:PAUSE";
    public static final String ACTION_RESUME = "SniCheckerService:RESUME";
    public static final String ACTION_BIND = "SniCheckerService:BIND";
    public static final String SNI_CHECKER_POWER_LOCK = "SniCheckerService::POWER_LOCK";

    private static final long PAUSE_POLL_MILLIS = 100;
    private static final long UI_UPDATE_INTERVAL_MS = 250;
    private static final long PERSIST_INTERVAL_MS = 1000;
    private static final int PERSIST_EVERY_CHECKS = 10;

    @Getter
    private static final MutableLiveData<SniCheckerServiceState> staticServiceState = new MutableLiveData<>(SniCheckerServiceState.INACTIVE);

    /** Non-Lombok accessor so Kotlin (Compose) code can read the static service state. */
    public static SniCheckerServiceState getStaticState() {
        return staticServiceState.getValue();
    }

    /** Non-Lombok accessor so Kotlin (Compose) code can observe the static service state LiveData. */
    public static MutableLiveData<SniCheckerServiceState> getStaticServiceStateLiveData() {
        return staticServiceState;
    }

    @Getter
    private final MutableLiveData<SniCheckerServiceState> serviceState = new MutableLiveData<>(SniCheckerServiceState.INACTIVE);

    @Getter
    private final MutableLiveData<String> currentSniInfo = new MutableLiveData<>();

    @Getter
    private String foundedSni = null;

    @Getter
    private final MutableLiveData<String> foundedSniLiveData = new MutableLiveData<>();

    @Getter
    private final MutableLiveData<Pair<Integer, Integer>> currentProgress = new MutableLiveData<>();

    @Getter
    private final MutableLiveData<ServerEntity> selectedServer = new MutableLiveData<>(ServerEntity.AUTO);

    @Getter
    private BypassCensorshipMethod bypassCensorshipMethod = BypassCensorshipMethod.SNI_REALITY;

    // Pending Intent for launch byPassMethodActivity when notification tapped
    private PendingIntent launchActivityPendingIntent;

    // Pending Intent to stop sni checking from notification
    private PendingIntent stopPendingIntent;

    // Pending Intents to pause / resume sni checking from notification
    private PendingIntent pausePendingIntent;
    private PendingIntent resumePendingIntent;

    // Last progress reported by the worker, so the paused notification (and the resumed one)
    // can show where the scan stopped without waiting for the next checked SNI.
    private volatile String lastCheckedSni = "";
    private volatile int lastProgressNum = 0;
    private volatile int lastProgressMax = 0;

    private final ExecutorService executorService = Executors.newSingleThreadExecutor();

    private final AppDatabase appDatabase = AppDatabase.getInstance(getApplication());

    private PowerManager.WakeLock wakeLock;

    private volatile boolean destroyed = false;
    private volatile Context localizedContext;
    private static volatile Boolean lastResultFound;
    private static volatile String lastResultSni;

    /* Just in case we need to bind! */
    public static void bindService(Context context, ServiceConnection connection) {
        Intent intent = new Intent(context, SniCheckerService.class);
        intent.setAction(ACTION_BIND);
        context.bindService(intent, connection, BIND_AUTO_CREATE);
    }

    private final IBinder binder = new LocalBinder();

    public class LocalBinder extends Binder {
        public SniCheckerService getService() {
            return SniCheckerService.this;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }
    /* JUST in case END */

    public static void refreshForLanguageChange(Context context) {
        SniCheckerService service = instance;
        if (service != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                service.refreshLocalizedNotification();
            } else {
                new Handler(Looper.getMainLooper()).post(service::refreshLocalizedNotification);
            }
            return;
        }
        Context app = context.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> {
            Boolean found = lastResultFound;
            String sni = lastResultSni;
            if (found == null && SharedPrefUtils.hasLastSniResultNotification(app)) {
                found = SharedPrefUtils.getLastSniResultFound(app);
                sni = SharedPrefUtils.getLastSniResultSni(app);
            }
            if (found == null
                    || !NotificationUtils.isNotificationActive(app, Constants.SNI_CHECKER_NOTIFICATION_ID)) {
                return;
            }
            Notification notification = buildResultNotification(
                    AppLocaleUtils.localizedContext(app),
                    found,
                    sni,
                    createLaunchActivityPendingIntent(app));
            NotificationManager notificationManager = (NotificationManager) app.getSystemService(NOTIFICATION_SERVICE);
            notificationManager.notify(Constants.SNI_CHECKER_NOTIFICATION_ID, notification);
        });
    }

    private static PendingIntent createLaunchActivityPendingIntent(Context context) {
        return PendingIntent.getActivity(context, 0,
                MainActivity.intentForRoute(context, AppRoute.BYPASS_METHODS),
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

    private void refreshLocalizedNotification() {
        localizedContext = AppLocaleUtils.localizedContext(getBaseContext());
        SniCheckerServiceState state = serviceState.getValue();
        if (state == SniCheckerServiceState.ACTIVE) {
            updateNotificationWithProgress(lastCheckedSni, lastProgressNum, lastProgressMax);
        } else if (state == SniCheckerServiceState.PAUSED) {
            updateNotificationPaused();
        } else if (lastResultFound != null
                && NotificationUtils.isNotificationActive(this, Constants.SNI_CHECKER_NOTIFICATION_ID)) {
            Notification notification = buildResultNotification(
                    getLocalizedContext(), lastResultFound, lastResultSni, launchActivityPendingIntent);
            NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            notificationManager.notify(Constants.SNI_CHECKER_NOTIFICATION_ID, notification);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        localizedContext = AppLocaleUtils.localizedContext(getBaseContext());

        // Configure notification channels
        NotificationUtils.configureNotificationChannels(this);

        // Pending Intent for launch byPassMethodActivity when notification tapped
        launchActivityPendingIntent = createLaunchActivityPendingIntent(this);

        // Pending Intent to stop sni checking from notification
        stopPendingIntent = PendingIntent.getService(this, 0,
                new Intent(this, SniCheckerService.class)
                        .setAction(SniCheckerService.ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);

        // Pending Intents to pause / resume sni checking from notification
        pausePendingIntent = PendingIntent.getService(this, 0,
                new Intent(this, SniCheckerService.class)
                        .setAction(SniCheckerService.ACTION_PAUSE),
                PendingIntent.FLAG_IMMUTABLE);
        resumePendingIntent = PendingIntent.getService(this, 0,
                new Intent(this, SniCheckerService.class)
                        .setAction(SniCheckerService.ACTION_RESUME),
                PendingIntent.FLAG_IMMUTABLE);


        serviceState.observeForever(staticServiceState::postValue);
    }

    public synchronized static void startChecking(Context context,
                                                  ServerEntity serverEntity,
                                                  boolean resetChecked,
                                                  BypassCensorshipMethod bypassCensorshipMethodMutableLiveData) {
        ConnectionState vpnState = FptnTileService.getServiceStateMutableLiveData().getValue();
        if (vpnState != null && vpnState.isActiveState()) {
            XLog.tag(TAG).w("Refusing to start SNI check — VPN is active");
            return;
        }
        Intent intent = new Intent(context, SniCheckerService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(RESET_CHECKED_EXTRA, resetChecked);
        intent.putExtra(BYPASS_METHOD, bypassCensorshipMethodMutableLiveData.name());
        if (serverEntity != null) {
            intent.putExtra(SELECTED_SERVER, serverEntity.getId());
            context.startService(intent);
        } else {
            XLog.tag(TAG).e("Cannot start SNI check — no server selected");
        }
    }

    public synchronized static void stopChecking(Context context) {
        // No-op if the SNI checker isn't actually running — otherwise sending ACTION_STOP would
        // start the service just to immediately call stopCheckingProcess(), which would show
        // "SNI not found" notifications for a search that never happened (e.g. on logout).
        if (getStaticState() == SniCheckerServiceState.INACTIVE) {
            XLog.tag(TAG).i("stopChecking: service not active — nothing to do");
            return;
        }
        Intent intent = new Intent(context, SniCheckerService.class);
        intent.setAction(ACTION_STOP);
        context.startService(intent);
    }

    public synchronized static void pauseChecking(Context context) {
        // The service itself validates the exact transition (ACTIVE -> PAUSED); here we only
        // skip the startService round-trip when nothing is running at all.
        if (getStaticState() == SniCheckerServiceState.INACTIVE) {
            XLog.tag(TAG).i("pauseChecking: service not active — nothing to do");
            return;
        }
        Intent intent = new Intent(context, SniCheckerService.class);
        intent.setAction(ACTION_PAUSE);
        context.startService(intent);
    }

    public synchronized static void resumeChecking(Context context) {
        // Same as pauseChecking: the service validates PAUSED -> ACTIVE itself, so a quick
        // pause/resume tap never gets dropped by a stale static state.
        if (getStaticState() == SniCheckerServiceState.INACTIVE) {
            XLog.tag(TAG).i("resumeChecking: service not active — nothing to do");
            return;
        }
        Intent intent = new Intent(context, SniCheckerService.class);
        intent.setAction(ACTION_RESUME);
        context.startService(intent);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        XLog.tag(TAG).d("onStartCommand [action=%s]", intent != null ? intent.getAction() : "null");
        if (intent != null) {
            String intentAction = intent.getAction();

            if (ACTION_START.equalsIgnoreCase(intentAction)) {
                // Security gate (early): refuse to start if there are no servers AND no tokens in
                // the DB. This can happen when ACTION_START arrives right after a logout cleared
                // the tables — serverDAO().getById(serverId) would return null, the worker would
                // "abort SNI check" silently, and stopCheckingProcess() (with the now-ACTIVE state)
                // would post a misleading "SNI not found" notification. Bounce off a worker with a
                // 2s timeout — onStartCommand runs on the main thread, and AppDatabase forbids
                // main-thread queries.
                boolean earlySessionEstablished = false;
                FutureTask<Boolean> earlyCheck = new FutureTask<>(() ->
                        appDatabase.serverDAO().getCountSync() > 0 && appDatabase.tokenDAO().getCount() > 0);
                executorService.execute(earlyCheck);
                try {
                    earlySessionEstablished = earlyCheck.get(2, TimeUnit.SECONDS);
                } catch (Exception e) {
                    XLog.tag(TAG).w("Early session check failed (%s) — aborting SNI start",
                            e.getClass().getSimpleName());
                    earlyCheck.cancel(true);
                    stopSelf();
                    return START_NOT_STICKY;
                }
                if (!earlySessionEstablished) {
                    XLog.tag(TAG).w("Refusing to start SNI check — session not established");
                    stopSelf();
                    return START_NOT_STICKY;
                }

                lastResultFound = null;
                lastResultSni = null;
                SharedPrefUtils.clearLastSniResultNotification(this);
                startForegroundWithNotification(getString(R.string.sni_searching_title));
                XLog.tag(TAG).i("SNI check started");

                // read params from intent
                bypassCensorshipMethod = BypassCensorshipMethod.valueOf(intent.getStringExtra(BYPASS_METHOD));
                boolean resetChecked = intent.getBooleanExtra(RESET_CHECKED_EXTRA, false);
                int serverId = intent.getIntExtra(SELECTED_SERVER, Constants.SELECTED_SERVER_ID_AUTO);

                // setValue (not postValue) — onStartCommand runs on the main thread, and the
                // worker launched below checks serviceState.getValue() == ACTIVE in its while loop.
                // postValue would deliver ACTIVE asynchronously via the main looper; on a very fast
                // device the worker could enter the loop before the postValue was dispatched, see
                // INACTIVE, skip the loop entirely, fall through to stopCheckingProcess() and post
                // a misleading "SNI not found" notification. setValue updates the underlying
                // volatile field synchronously so the worker observes ACTIVE immediately.
                serviceState.setValue(SniCheckerServiceState.ACTIVE);

                executorService.submit(() -> {
                    try {
                        SniStore.ensureMigrated(getApplicationContext());
                        ServerEntity serverEntity = appDatabase.serverDAO().getById(serverId);
                        if (serverEntity == null) {
                            XLog.tag(TAG).e("Server not found [id=%d] — aborting SNI check", serverId);
                            return;
                        }
                        SniSpoofingMode sniSpoofingMode = SharedPrefUtils.getSniSpoofingMode(getApplicationContext());
                        SniChecker sniChecker = new SniChecker(serverEntity, bypassCensorshipMethod, sniSpoofingMode);
                        try {
                            selectedServer.postValue(serverEntity);
                            acquirePowerLock();
                            foundedSni = null;

                            int total = SniStore.getCount(getApplicationContext());
                            int checked = SniStore.getCheckedCount(getApplicationContext());
                            if (total == 0 || resetChecked || checked >= total) {
                                XLog.tag(TAG).i("Resetting SNI check state [reset=%b, checked=%d, total=%d]",
                                        resetChecked, checked, total);
                                SniStore.resetChecked(getApplicationContext());
                                checked = 0;
                            }
                            int runTotal = total - checked;
                            int currentNum = 0;
                            long lastUiUpdate = 0L;
                            long lastPersist = SystemClock.elapsedRealtime();
                            boolean pausedPersisted = false;

                            try (BufferedReader reader = SniStore.openReader(getApplicationContext(), checked)) {
                                while (!destroyed
                                        && serviceState.getValue() != SniCheckerServiceState.INACTIVE
                                        && foundedSni == null) {
                                    if (serviceState.getValue() == SniCheckerServiceState.PAUSED) {
                                        if (!pausedPersisted) {
                                            pausedPersisted = true;
                                            SniStore.setCheckedCount(getApplicationContext(), checked);
                                        }
                                        try {
                                            Thread.sleep(PAUSE_POLL_MILLIS);
                                        } catch (InterruptedException e) {
                                            Thread.currentThread().interrupt();
                                            break;
                                        }
                                        continue;
                                    }
                                    pausedPersisted = false;

                                    String currentSni = reader.readLine();
                                    if (currentSni == null) {
                                        break;
                                    }
                                    if (currentSni.isEmpty()) {
                                        checked++;
                                        continue;
                                    }
                                    if (SniFilter.isGeoDirective(currentSni)) {
                                        XLog.tag(TAG).w("Skipping geo directive in SNI list [line=%s]", currentSni);
                                        checked++;
                                        continue;
                                    }
                                    currentNum++;
                                    checked++;

                                    long now = SystemClock.elapsedRealtime();
                                    lastCheckedSni = currentSni;
                                    lastProgressNum = currentNum;
                                    lastProgressMax = runTotal;
                                    if (lastUiUpdate == 0L || now - lastUiUpdate >= UI_UPDATE_INTERVAL_MS) {
                                        lastUiUpdate = now;
                                        currentSniInfo.postValue(currentSni);
                                        currentProgress.postValue(new Pair<>(currentNum, runTotal));
                                        updateNotificationWithProgress(currentSni, currentNum, runTotal);
                                    }

                                    boolean valid = sniChecker.checkSni(currentSni);
                                    if (valid) {
                                        XLog.tag(TAG).i("Found valid SNI [sni=%s, checked=%d/%d]",
                                                currentSni, currentNum, runTotal);
                                        foundedSni = currentSni;
                                    }
                                    if (foundedSni != null
                                            || currentNum % PERSIST_EVERY_CHECKS == 0
                                            || now - lastPersist >= PERSIST_INTERVAL_MS) {
                                        lastPersist = now;
                                        SniStore.setCheckedCount(getApplicationContext(), checked);
                                    }
                                }
                            }
                            SniStore.setCheckedCount(getApplicationContext(), checked);
                            if (currentNum > 0) {
                                currentProgress.postValue(new Pair<>(currentNum, runTotal));
                            }
                        } finally {
                            sniChecker.close();
                        }
                    } catch (Exception e) {
                        XLog.tag(TAG).e("SNI check worker failed: %s", e.getMessage());
                    } finally {
                        releasePowerLock();
                        stopCheckingProcess();
                    }
                });

            } else if (ACTION_PAUSE.equalsIgnoreCase(intentAction)) {
                pauseCheckingProcess();
            } else if (ACTION_RESUME.equalsIgnoreCase(intentAction)) {
                resumeCheckingProcess();
            } else if (ACTION_STOP.equalsIgnoreCase(intentAction)) {
                stopCheckingProcess();
            }
        }

        // if it stops - it stops
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        serviceState.setValue(SniCheckerServiceState.INACTIVE);
        releasePowerLock();
        executorService.shutdownNow();
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    private void pauseCheckingProcess() {
        if (serviceState.getValue() != SniCheckerServiceState.ACTIVE) {
            return;
        }
        serviceState.setValue(SniCheckerServiceState.PAUSED);
        releasePowerLock();
        updateNotificationPaused();
        XLog.tag(TAG).i("SNI check paused [progress=%d/%d]", lastProgressNum, lastProgressMax);
    }

    private void resumeCheckingProcess() {
        if (serviceState.getValue() != SniCheckerServiceState.PAUSED) {
            return;
        }
        serviceState.setValue(SniCheckerServiceState.ACTIVE);
        acquirePowerLock();
        updateNotificationWithProgress(lastCheckedSni, lastProgressNum, lastProgressMax);
        XLog.tag(TAG).i("SNI check resumed [progress=%d/%d]", lastProgressNum, lastProgressMax);
    }

    private void stopCheckingProcess() {
        // Release wakelock
        releasePowerLock();
        if (destroyed) {
            return;
        }

        // Only post result notifications if a search was actually running. ACTION_STOP can reach
        // the service even when the checker was never started (e.g. logout calls stopChecking()
        // defensively) — in that case foundedSni is null simply because no search ever ran, not
        // because the search ran out of candidates. Showing "SNI not found" then is misleading.
        // A paused search is still a running search: stopping it reports the result the same way.
        boolean wasActive = serviceState.getValue() != SniCheckerServiceState.INACTIVE;

        if (foundedSni != null) {
            //todo: does need add save action to notification?
            SharedPrefUtils.saveSniHostname(this, foundedSni);

            foundedSniLiveData.postValue(foundedSni);

            if (wasActive) {
                showResultNotification(true);
            }
        } else if (wasActive) {
            // Single localized notification (the hardcoded English duplicate was removed).
            showResultNotification(false);
        }
        serviceState.postValue(SniCheckerServiceState.INACTIVE);

        stopForeground(STOP_FOREGROUND_REMOVE);
    }

    private synchronized void acquirePowerLock() {
        // release previous power lock
        releasePowerLock();
        // we need this lock so our service gets not affected by Doze Mode
        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        try {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, SNI_CHECKER_POWER_LOCK);
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        } catch (Exception e) {
            XLog.tag(TAG).e("Failed to acquire WakeLock: %s", e.getMessage());
        }
    }

    private synchronized void releasePowerLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
            } catch (Exception e) {
                XLog.tag(TAG).e("Failed to release WakeLock: %s", e.getMessage());
            }
        }
    }

    private void startForegroundWithNotification(String title) {
        Notification notification = createNotificationInProgress(title, "");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(Constants.SNI_CHECKER_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(Constants.SNI_CHECKER_NOTIFICATION_ID, notification);
        }
    }

    private Notification createNotificationInProgress(String title, String message) {
        return createNotification(title, message, false).build();
    }

    private void updateNotificationWithProgress(String sni, int progress, int max) {
        NotificationManager notificationManager = (NotificationManager) getSystemService(
                NOTIFICATION_SERVICE);
        Notification.Builder builder = max > 0
                ? createNotification(getString(R.string.sni_checking_title, sni), getString(R.string.sni_checking_progress, progress, max), false)
                : createNotification(getString(R.string.sni_searching_title), "", false);
        if (max > 0) {
            builder.setProgress(max, progress, false);
        }

        Notification notification = builder.build();
        notificationManager.notify(Constants.SNI_CHECKER_NOTIFICATION_ID, notification);
    }

    private void updateNotificationPaused() {
        NotificationManager notificationManager = (NotificationManager) getSystemService(
                NOTIFICATION_SERVICE);
        String message = lastProgressMax > 0
                ? getString(R.string.sni_checking_paused_message, lastProgressNum, lastProgressMax)
                : getString(R.string.sni_checking_paused_label);
        Notification.Builder builder = createNotification(
                getString(R.string.sni_checking_paused_title),
                message,
                true);
        if (lastProgressMax > 0) {
            builder.setProgress(lastProgressMax, lastProgressNum, false);
        }

        Notification notification = builder.build();
        notificationManager.notify(Constants.SNI_CHECKER_NOTIFICATION_ID, notification);
    }

    private Notification.Builder createNotification(String title, String message, boolean paused) {
        // In Api level 24 an above, there is no icon in design!!!
        Notification.Action pauseResumeAction = paused
                ? new Notification.Action.Builder(null, getString(R.string.resume_sni_checking_button_label), resumePendingIntent).build()
                : new Notification.Action.Builder(null, getString(R.string.pause_sni_checking_button_label), pausePendingIntent).build();
        Notification.Action actionStopChecking = new Notification.Action.Builder(null, getString(R.string.stop_sni_checking_button_label), stopPendingIntent)
                .build();
        Notification.Builder builder = NotificationUtils.createNotificationBuilder(getLocalizedContext(), Constants.SNI_CHECKER_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_sql_server_24)
                .setContentTitle(title)
                .setContentText(message)
                .setVisibility(Notification.VISIBILITY_PUBLIC) // Show this notification in its entirety on all lockscreens and while screen sharing.
                .setOnlyAlertOnce(true) // so when data is updated don't make sound and alert in android 8.0+
                .setAutoCancel(false) // for not remove notification after press it
                .setOngoing(true) // user can't close notification (works only when screen locked)
                .addAction(pauseResumeAction)
                .addAction(actionStopChecking)
                .setContentIntent(launchActivityPendingIntent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE); // foreground service notification behavior
        }
        return builder;
    }

    private void showResultNotification(boolean found) {
        String sni = found ? foundedSni : null;
        lastResultFound = found;
        lastResultSni = sni;
        SharedPrefUtils.saveLastSniResultNotification(this, found, sni);
        Notification notification = buildResultNotification(
                getLocalizedContext(), found, sni, launchActivityPendingIntent);
        NotificationManager notificationManager = (NotificationManager) getSystemService(
                NOTIFICATION_SERVICE);
        notificationManager.notify(Constants.SNI_CHECKER_NOTIFICATION_ID, notification);
    }

    private static Notification buildResultNotification(Context context, boolean found, String sni,
                                                         PendingIntent launchIntent) {
        String title = context.getString(found ? R.string.sni_found_title : R.string.sni_not_found_title);
        String message = found
                ? context.getString(R.string.sni_found_message) + sni
                : context.getString(R.string.sni_not_found_message);
        return NotificationUtils.createNotificationBuilder(context, Constants.SNI_CHECKER_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_logo)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentTitle(title)
                .setContentText(message)
                .setAutoCancel(true) // if you tap on notification - opens activity and notification dismissed
                .setContentIntent(launchIntent)
                .setActions()
                .build();
    }

}
