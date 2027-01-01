package com.simplechat.app.ui.settings

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.simplechat.app.R
import com.simplechat.app.net.NetworkRouting
import java.io.IOException
import kotlinx.coroutines.launch

@Composable
internal fun GatewayLanSwitch() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val network by NetworkRouting.flow.collectAsState(initial = null)
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    fun save(enabled: Boolean) {
        val prefs = network ?: return
        saving = true
        error = null
        scope.launch {
            try {
                NetworkRouting.save(prefs.copy(allowLanHttp = enabled))
            } catch (_: IOException) {
                error = R.string.err_route_save_failed
            } finally {
                saving = false
            }
        }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) save(true) else error = R.string.mcp_lan_denied
    }
    SettingsCard {
        SettingsSwitchRow(
            label = stringResource(R.string.net_allow_lan_http),
            hint = stringResource(error ?: R.string.net_allow_lan_http_hint),
            collapseLongHint = false,
            checked = network?.allowLanHttp == true,
            enabled = network != null && !saving,
            onCheckedChange = { enabled ->
                val permission = "android.permission.ACCESS_LOCAL_NETWORK"
                if (enabled && Build.VERSION.SDK_INT >= 37 &&
                    context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
                ) request.launch(permission) else save(enabled)
            },
        )
    }
}
