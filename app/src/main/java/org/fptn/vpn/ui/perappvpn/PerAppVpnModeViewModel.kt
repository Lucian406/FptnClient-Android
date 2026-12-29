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

package org.fptn.vpn.ui.perappvpn

import android.app.Application
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.fptn.vpn.enums.PerAppSortMode
import org.fptn.vpn.enums.PerAppVpnMode
import org.fptn.vpn.utils.AppExclusion
import org.fptn.vpn.utils.AppRuleStore
import org.fptn.vpn.utils.SharedPrefUtils

class PerAppVpnModeViewModel(application: Application) : AndroidViewModel(application) {

    val perAppVpnModeMutableLiveData =
        MutableLiveData(SharedPrefUtils.getPerAppVPNMode(application))

    val perAppSortModeMutableLiveData =
        MutableLiveData(SharedPrefUtils.getPerAppSortMode(application))

    val appListMutableLiveData = MutableLiveData<List<AppInfo>>(emptyList())

    private var allLoadedApps: List<AppInfo> = emptyList()

    var showSystemApps: Boolean = SharedPrefUtils.getShowSystemApps(application)
        private set

    fun setPerAppVpnMode(perAppVpnMode: PerAppVpnMode) {
        perAppVpnModeMutableLiveData.postValue(perAppVpnMode)
        SharedPrefUtils.savePerAppVPNMode(getApplication(), perAppVpnMode)
    }

    fun setPerAppSortMode(sortMode: PerAppSortMode) {
        perAppSortModeMutableLiveData.postValue(sortMode)
        SharedPrefUtils.savePerAppSortMode(getApplication(), sortMode)
    }

    fun setShowSystemApps(show: Boolean) {
        showSystemApps = show
        SharedPrefUtils.saveShowSystemApps(getApplication(), show)
        appListMutableLiveData.postValue(allLoadedApps.filter { showSystemApps || !it.isSystemApp })
    }

    fun loadInstalledApps(pm: PackageManager) {
        viewModelScope.launch(Dispatchers.IO) {
            val application = getApplication<Application>()
            val rules = AppRuleStore.loadOrBuild(application)
            val thisAppPackageName = application.packageName
            val exclusion = AppExclusion(application)
            val packages = application.packageManager.getInstalledApplications(PackageManager.GET_META_DATA)

            val apps = packages
                .filterNot { it.packageName.equals(thisAppPackageName, ignoreCase = true) }
                .map { appInfo ->
                    val flags = rules.getFlags(appInfo.packageName)
                    AppInfo(appInfo.packageName).apply {
                        label = appInfo.loadLabel(pm).toString()
                        isSystemApp = pm.getLaunchIntentForPackage(appInfo.packageName) == null
                        isForcedExcluded = exclusion.isExcluded(appInfo.packageName)
                        isAllowed = (flags and AppRuleStore.FLAG_ALLOWED) != 0
                        isDisallowed = (flags and AppRuleStore.FLAG_DISALLOWED) != 0
                    }
                }
                .sortedWith { a, b -> a.label.compareTo(b.label, ignoreCase = true) }

            allLoadedApps = apps
            appListMutableLiveData.postValue(apps.filter { showSystemApps || !it.isSystemApp })
        }
    }

    fun saveAppRule(app: AppInfo) {
        val perAppVpnMode = perAppVpnModeMutableLiveData.value
        // save app rule only if selected mode
        if (perAppVpnMode == PerAppVpnMode.EXCEPT_DISALLOWED || perAppVpnMode == PerAppVpnMode.ONLY_ALLOWED) {
            val application = getApplication<Application>()
            val allowed = app.isAllowed
            val disallowed = app.isDisallowed
            viewModelScope.launch(Dispatchers.IO) {
                AppRuleStore.setRule(application, app.packageName, allowed, disallowed)
            }
        }
    }
}
