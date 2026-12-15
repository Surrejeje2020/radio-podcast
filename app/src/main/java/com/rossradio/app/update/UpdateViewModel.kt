package com.rossradio.app.update

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rossradio.app.RossRadioApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

data class UpdateState(
    /** A newer build, once found. */
    val available: UpdateInfo? = null,
    /** Show the "new version" dialog (automatic checks respect "Later"). */
    val showDialog: Boolean = false,
    val checking: Boolean = false,
    /** Download progress 0..1 while downloading, else null. */
    val progress: Float? = null,
    /** Short status for Settings or the dialog ("You have the latest version."). */
    val message: String? = null,
    /** Set when Android first needs the "install unknown apps" permission. */
    val needsPermission: Boolean = false,
)

class UpdateViewModel(app: Application) : AndroidViewModel(app) {

    private val updater = Updater(app, (app as RossRadioApplication).http)
    private val prefs = app.getSharedPreferences("rossradio", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var downloaded: File? = null

    /** Quiet check at launch: only speaks up when there is something new and not snoozed. */
    fun checkAtLaunch() {
        if (System.currentTimeMillis() - prefs.getLong(KEY_LAST_CHECK, 0) < 3 * 60 * 60 * 1000L) return
        viewModelScope.launch {
            val info = runCatching { updater.check() }.getOrNull()
            prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
            if (info == null) return@launch
            val snoozedBuild = prefs.getInt(KEY_SNOOZED_BUILD, 0)
            val snoozedAt = prefs.getLong(KEY_SNOOZED_AT, 0)
            val snoozed = snoozedBuild == info.build && System.currentTimeMillis() - snoozedAt < 24 * 60 * 60 * 1000L
            _state.value = _state.value.copy(available = info, showDialog = !snoozed)
        }
    }

    /** "Check for updates" in Settings. */
    fun checkNow() {
        viewModelScope.launch {
            _state.value = _state.value.copy(checking = true, message = null)
            val result = runCatching { updater.check() }
            prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
            val info = result.getOrNull()
            _state.value = _state.value.copy(
                checking = false,
                available = info,
                showDialog = info != null,
                message = when {
                    result.isFailure -> "Couldn't check (${result.exceptionOrNull()?.message ?: "error"})."
                    info == null -> "You have the latest version."
                    else -> null
                },
            )
        }
    }

    fun later() {
        val info = _state.value.available
        if (info != null) {
            prefs.edit().putInt(KEY_SNOOZED_BUILD, info.build).putLong(KEY_SNOOZED_AT, System.currentTimeMillis()).apply()
        }
        _state.value = _state.value.copy(showDialog = false, needsPermission = false)
    }

    /** Downloads (once) and opens the installer, asking for the install permission first if needed. */
    fun install() {
        val info = _state.value.available ?: return
        if (!updater.canInstall()) {
            _state.value = _state.value.copy(needsPermission = true)
            updater.openInstallPermission()
            return
        }
        _state.value = _state.value.copy(needsPermission = false)
        downloaded?.takeIf { it.exists() }?.let { updater.install(it); return }
        if (_state.value.progress != null) return
        viewModelScope.launch {
            _state.value = _state.value.copy(progress = 0f, message = null)
            val result = runCatching { updater.download(info) { p -> _state.value = _state.value.copy(progress = p) } }
            _state.value = _state.value.copy(progress = null)
            result.onSuccess {
                downloaded = it
                updater.install(it)
            }.onFailure {
                _state.value = _state.value.copy(message = "Download failed (${it.message ?: "error"}). Try again.")
            }
        }
    }

    private companion object {
        const val KEY_LAST_CHECK = "update_last_check"
        const val KEY_SNOOZED_BUILD = "update_snoozed_build"
        const val KEY_SNOOZED_AT = "update_snoozed_at"
    }
}
