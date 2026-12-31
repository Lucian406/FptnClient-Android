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

package org.fptn.vpn.ui.bypassmethod;

import android.app.Application;
import android.net.Uri;
import android.util.Pair;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import com.elvishew.xlog.XLog;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import org.fptn.vpn.R;
import org.fptn.vpn.database.AppDatabase;
import org.fptn.vpn.database.entity.ServerEntity;
import org.fptn.vpn.enums.BypassCensorshipMethod;
import org.fptn.vpn.enums.ConnectionStrategy;
import org.fptn.vpn.enums.SniSpoofingMode;
import org.fptn.vpn.services.snichecker.SniCheckerService;
import org.fptn.vpn.services.snichecker.SniCheckerServiceState;
import org.fptn.vpn.services.snichecker.SniImportError;
import org.fptn.vpn.services.snichecker.SniFilter;
import org.fptn.vpn.services.snichecker.SniStore;
import org.fptn.vpn.ui.home.HomeActivityViewModel;
import org.fptn.vpn.utils.AppLocaleUtils;
import org.fptn.vpn.utils.SharedPrefUtils;
import org.fptn.vpn.vpnclient.exception.PVNClientException;

import java.io.FileNotFoundException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class BypassMethodsViewModel extends AndroidViewModel {
    private final String TAG = this.getClass().getSimpleName();

    private final MutableLiveData<String> sniMutableLiveData;
    private final MutableLiveData<BypassCensorshipMethod> bypassCensorshipMethodMutableLiveData;
    private final MutableLiveData<Integer> sniCountLiveData = new MutableLiveData<>(0);

    private final MutableLiveData<Boolean> sniImportingLiveData = new MutableLiveData<>(false);

    private final MutableLiveData<SniStore.ImportResult> sniImportResultLiveData = new MutableLiveData<>();

    private final MutableLiveData<SniCheckerServiceState> serviceState = new MutableLiveData<>(SniCheckerServiceState.INACTIVE);

    private final MutableLiveData<String> currentCheckingSniInfo = new MutableLiveData<>("");

    private final MutableLiveData<Pair<Integer, Integer>> currentProgress = new MutableLiveData<>(Pair.create(0, 1));

    private final MutableLiveData<ServerEntity> selectedServer = new MutableLiveData<>(ServerEntity.AUTO);

    private final MutableLiveData<SniSpoofingMode> sniSpoofingModeMutableLiveData;

    private final MutableLiveData<ConnectionStrategy> connectionStrategyMutableLiveData;

    private final MutableLiveData<String> foundedSniEvent = new MutableLiveData<>();

    private final AppDatabase appDatabase = AppDatabase.getInstance(getApplication());
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();

    // Observers registered on the currently bound SniCheckerService's LiveData by
    // subscribeService(); kept here so unsubscribe() can remove them instead of leaking a new
    // set on every rebind.
    private SniCheckerService subscribedService;
    private Observer<SniCheckerServiceState> serviceServiceStateObserver;
    private Observer<ServerEntity> selectedServerObserver;
    private Observer<String> currentSniInfoObserver;
    private Observer<Pair<Integer, Integer>> currentProgressObserver;
    private Observer<String> foundedSniObserver;

    public BypassMethodsViewModel(@NonNull Application application) {
        super(application);

        sniMutableLiveData = new MutableLiveData<>(SharedPrefUtils.getSniHostname(application));
        bypassCensorshipMethodMutableLiveData = new MutableLiveData<>(SharedPrefUtils.getBypassCensorshipMethod(application));
        sniSpoofingModeMutableLiveData = new MutableLiveData<>(SharedPrefUtils.getSniSpoofingMode(application));
        connectionStrategyMutableLiveData = new MutableLiveData<>(SharedPrefUtils.getConnectionStrategy(application));

        refreshSniCount();
    }

    // Written out explicitly (instead of Lombok's @Getter) because Kotlin's Java-interop
    // stub generation runs before the Lombok annotation processor, so Kotlin/Compose call
    // sites can't see a Lombok-generated getter here.
    public MutableLiveData<String> getSniMutableLiveData() {
        return sniMutableLiveData;
    }

    public MutableLiveData<BypassCensorshipMethod> getBypassCensorshipMethodMutableLiveData() {
        return bypassCensorshipMethodMutableLiveData;
    }

    public MutableLiveData<Integer> getSniCountLiveData() {
        return sniCountLiveData;
    }

    public MutableLiveData<Boolean> getSniImportingLiveData() {
        return sniImportingLiveData;
    }

    public MutableLiveData<SniStore.ImportResult> getSniImportResultLiveData() {
        return sniImportResultLiveData;
    }

    public void clearSniImportResult() {
        sniImportResultLiveData.postValue(null);
    }

    public MutableLiveData<SniCheckerServiceState> getServiceState() {
        return serviceState;
    }

    public MutableLiveData<String> getCurrentCheckingSniInfo() {
        return currentCheckingSniInfo;
    }

    public MutableLiveData<Pair<Integer, Integer>> getCurrentProgress() {
        return currentProgress;
    }

    public MutableLiveData<ServerEntity> getSelectedServer() {
        return selectedServer;
    }

    public MutableLiveData<SniSpoofingMode> getSniSpoofingModeMutableLiveData() {
        return sniSpoofingModeMutableLiveData;
    }

    public MutableLiveData<ConnectionStrategy> getConnectionStrategyMutableLiveData() {
        return connectionStrategyMutableLiveData;
    }

    public MutableLiveData<String> getFoundedSniEvent() {
        return foundedSniEvent;
    }

    public String getCurrentSni() {
        return sniMutableLiveData.getValue();
    }

    public void refreshCurrentSni() {
        sniMutableLiveData.postValue(SharedPrefUtils.getSniHostname(getApplication()));
    }

    public void setNewSni(String sni) {
        sniMutableLiveData.postValue(sni);
        SharedPrefUtils.saveSniHostname(getApplication(), sni);
    }

    public void resetToDefault() {
        setNewSni(AppLocaleUtils.localizedContext(getApplication()).getString(R.string.default_sni));
    }

    public void setBypassMethod(BypassCensorshipMethod bypassMethod) {
        bypassCensorshipMethodMutableLiveData.postValue(bypassMethod);
        SharedPrefUtils.saveBypassCensorshipMethod(getApplication(), bypassMethod);
    }

    public void setSniSpoofingMode(SniSpoofingMode sniSpoofingMode) {
        sniSpoofingModeMutableLiveData.postValue(sniSpoofingMode);
        SharedPrefUtils.saveSniSpoofingMode(getApplication(), sniSpoofingMode);
    }

    public void setConnectionStrategy(ConnectionStrategy connectionStrategy) {
        connectionStrategyMutableLiveData.postValue(connectionStrategy);
        SharedPrefUtils.saveConnectionStrategy(getApplication(), connectionStrategy);
    }

    public void validateAndSetSni(String newSni) {
        if (SniFilter.isGeoDirective(newSni)) {
            XLog.tag(TAG).w("Refusing to save geo directive as SNI [value=%s]", newSni);
            return;
        }
        String cleanedNewSni = newSni
                .trim()
                .replaceAll("(?i)^https?://", "")
                .replaceAll("(?i)^ftp://", "")
                .replaceAll("/.*$", "")
                .replaceAll(":.*$", "")
                .replaceAll("(?i)^www\\.", "")
                .replaceAll("[^a-zA-Zа-яА-Я0-9.-]", "")
                .replaceAll("^\\.+|\\.+$", "")
                .toLowerCase(java.util.Locale.ROOT);
        if (!cleanedNewSni.isBlank() && !SniFilter.isGeoDirective(cleanedNewSni)) {
            setNewSni(cleanedNewSni);
        }
    }

    public void refreshSniCount() {
        executorService.submit(() -> {
            SniStore.ensureMigrated(getApplication());
            int sniCount = SniStore.getCount(getApplication());
            sniCountLiveData.postValue(sniCount);
        });
    }

    /**
     * Servers for the SNI auto-select picker, in the ORIGINAL server order (the token
     * delivery order the rest of the app reads via getVisibleServerList()) — not the
     * home screen's favorites-first display order. lastPingedServers is a snapshot of
     * the home dropdown list (AUTO head + favorites floated), so reusing it here leaked
     * that display order into this dialog. Ping values are still worth keeping: copy
     * them from the last ping cycle by (host, port), the way
     * HomeActivityViewModel.refreshServerListFromDB() does.
     */
    public ListenableFuture<List<ServerEntity>> getAllServers() {
        return Futures.submit(() -> {
            List<ServerEntity> servers = new ArrayList<>(appDatabase.serverDAO().getVisibleServerList());
            List<ServerEntity> pinged = HomeActivityViewModel.lastPingedServers;
            if (pinged != null) {
                for (ServerEntity loaded : servers) {
                    for (ServerEntity pingedServer : pinged) {
                        if (loaded.getHost().equals(pingedServer.getHost())
                                && loaded.getPort() == pingedServer.getPort()) {
                            loaded.setPingMs(pingedServer.getPingMs());
                            break;
                        }
                    }
                }
            }
            return servers;
        }, executorService);
    }

    public void deleteAllSni() {
        executorService.submit(() -> {
            SniStore.clear(getApplication());
            sniCountLiveData.postValue(0);
        });
    }

    /**
     * Loads the bundled default SNI lists on first run only: once the user has loaded their
     * own list from a .txt/.sni file, re-entering the screen must not re-insert the defaults
     * on top of it. Use [resetToDefaultSni] to bring the defaults back explicitly.
     */
    public void loadDefaultSniIfEmpty() {
        executorService.submit(() -> {
            SniStore.ensureMigrated(getApplication());
            int count = SniStore.getCount(getApplication());
            if (count > 0) {
                sniCountLiveData.postValue(count);
                return;
            }
            try {
                loadDefaultSni();
            } catch (PVNClientException e) {
                XLog.tag(TAG).w("Failed to load default SNI list: %s", e.errorMessage);
            }
        });
    }

    /**
     * Replaces the SNI list with the sites from a .txt/.sni file. The file is streamed into
     * a temp file and atomically swapped in on a background thread, so a multi-million-line
     * list uses constant memory and a failed import leaves the previous list untouched.
     */
    public void importSniFile(Uri uri) {
        sniImportingLiveData.postValue(true);
        executorService.submit(() -> {
            SniStore.ImportResult result;
            InputStream inputStream = null;
            try {
                inputStream = getApplication().getContentResolver().openInputStream(uri);
                if (inputStream == null) {
                    result = new SniStore.ImportResult(0, SniImportError.FILE_NOT_READABLE);
                } else {
                    result = SniStore.importFromStream(getApplication(), inputStream, true);
                }
            } catch (SecurityException | FileNotFoundException e) {
                result = new SniStore.ImportResult(0, SniImportError.FILE_NOT_READABLE);
            } catch (Throwable t) {
                XLog.tag(TAG).e("Failed to import SNI file: %s", t.getMessage());
                result = new SniStore.ImportResult(0, SniImportError.IO_ERROR);
            } finally {
                closeQuietly(inputStream);
            }
            sniImportingLiveData.postValue(false);
            if (result.isSuccess()) {
                XLog.tag(TAG).i("SNI list replaced from file [count=%d]", result.count);
                sniCountLiveData.postValue(result.count);
            } else {
                XLog.tag(TAG).w("SNI import failed [error=%s]", result.error);
            }
            sniImportResultLiveData.postValue(result);
        });
    }

    /**
     * Drops the current SNI list (e.g. one loaded from a file) and restores the bundled
     * default lists, all unchecked.
     */
    public void resetToDefaultSni() {
        executorService.submit(() -> {
            try {
                loadDefaultSni();
            } catch (PVNClientException e) {
                XLog.tag(TAG).w("Failed to load default SNI list: %s", e.errorMessage);
            }
        });
    }

    public void subscribeService(SniCheckerService service) {
        // Guard against leaking a duplicate set of observers if a new service connection comes
        // in (e.g. rebind) before the previous one was unsubscribed.
        unsubscribe();
        subscribedService = service;

        serviceServiceStateObserver = state -> {
            serviceState.postValue(state);
            if (state != SniCheckerServiceState.INACTIVE) {
                bypassCensorshipMethodMutableLiveData.postValue(service.getBypassCensorshipMethod());
            }
        };
        service.getServiceState().observeForever(serviceServiceStateObserver);

        selectedServerObserver = selectedServer::postValue;
        service.getSelectedServer().observeForever(selectedServerObserver);

        currentSniInfoObserver = currentCheckingSniInfo::postValue;
        service.getCurrentSniInfo().observeForever(currentSniInfoObserver);

        currentProgressObserver = currentProgress::postValue;
        service.getCurrentProgress().observeForever(currentProgressObserver);

        foundedSniObserver = sni -> {
            if (sni != null) {
                foundedSniEvent.postValue(sni);
            }
        };
        service.getFoundedSniLiveData().observeForever(foundedSniObserver);
    }

    public void unsubscribe() {
        if (subscribedService == null) {
            return;
        }
        subscribedService.getServiceState().removeObserver(serviceServiceStateObserver);
        subscribedService.getSelectedServer().removeObserver(selectedServerObserver);
        subscribedService.getCurrentSniInfo().removeObserver(currentSniInfoObserver);
        subscribedService.getCurrentProgress().removeObserver(currentProgressObserver);
        subscribedService.getFoundedSniLiveData().removeObserver(foundedSniObserver);
        subscribedService = null;
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        unsubscribe();
        executorService.shutdown();
    }

    public void loadDefaultSni() throws PVNClientException {
        InputStream global = null;
        InputStream russia = null;
        try {
            global = getApplication().getResources().openRawResource(R.raw.global);
            russia = getApplication().getResources().openRawResource(R.raw.russia);
            SniStore.ImportResult result = SniStore.importFromStreams(
                    getApplication(), Arrays.asList(global, russia), false);
            if (!result.isSuccess()) {
                XLog.tag(TAG).e("Failed to load default SNI lists [error=%s]", result.error);
                throw new PVNClientException("Error: Could not read the file.");
            }
            XLog.tag(TAG).i("Default SNI entries loaded [count=%d]", result.count);
            sniCountLiveData.postValue(result.count);
        } catch (PVNClientException e) {
            throw e;
        } catch (Exception e) {
            XLog.tag(TAG).e("Failed to read default SNI files: %s", e.getMessage());
            throw new PVNClientException("Error: Could not read the file.");
        } finally {
            closeQuietly(global);
            closeQuietly(russia);
        }
    }

    private static void closeQuietly(InputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (Exception ignored) {
            }
        }
    }
}
