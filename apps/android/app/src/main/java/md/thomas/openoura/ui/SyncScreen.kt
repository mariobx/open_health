package md.thomas.openoura.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import md.thomas.openoura.ble.BlePermissions
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.diag.Diagnostics
import md.thomas.openoura.homelab.AppUpdateCheck
import md.thomas.openoura.homelab.AppUpdater
import md.thomas.openoura.homelab.ManziSync
import md.thomas.openoura.homelab.normalizeAndValidateHubUrl
import md.thomas.openoura.store.RingKeyStore
import md.thomas.openoura.store.isValidRingKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pairing instructions, the 32-hex ring-key field, the sync control and a copyable
 * diagnostics transcript. Port of `SyncView` in apps/ios/OuraApp/OuraApp.swift.
 */
@Composable
fun SyncScreen(
    ring: RingSync,
    onBack: () -> Unit,
    onSynced: () -> Unit,
    showHeader: Boolean = true,
) {
    val colors = Obs.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(RingKeyStore.load(context) ?: "") }
    var showDiagnostics by remember { mutableStateOf(false) }
    var permissionNote by remember { mutableStateOf<String?>(null) }
    var hubUrl by remember { mutableStateOf(ManziSync.serverUrl(context)) }
    var hubUser by remember { mutableStateOf(ManziSync.hubUsername(context)) }
    var hubPass by remember { mutableStateOf(ManziSync.hubPassword(context)) }
    var showHubPass by remember { mutableStateOf(false) }
    var hubAutoPush by remember { mutableStateOf(ManziSync.autoPushEnabled(context)) }
    var hubBusy by remember { mutableStateOf(false) }
    var hubAction by remember { mutableStateOf<String?>(null) }
    var hubStatus by remember { mutableStateOf(ManziSync.lastStatus(context)) }
    var hubLastSyncAtMs by remember { mutableStateOf(ManziSync.lastSyncAtMs(context)) }
    val currentAppVersion = remember { AppUpdater.currentVersion(context) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf("") }
    var updateCheck by remember { mutableStateOf<AppUpdateCheck?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Only the Bluetooth grants gate the sync; a denied POST_NOTIFICATIONS just hides the
        // ongoing notification, so check the live grant state rather than the returned map.
        if (BlePermissions.granted(context)) {
            permissionNote = null
            if (isValidRingKey(key)) ring.sync()
        } else {
            permissionNote = BlePermissions.rationale()
        }
    }

    // A completed sync should refresh what is on screen behind this sheet.
    LaunchedEffect(ring.lastSummary) {
        if (ring.lastSummary != null) {
            onSynced()
            hubStatus = ManziSync.lastStatus(context)
            hubLastSyncAtMs = ManziSync.lastSyncAtMs(context)
        }
    }

    Sheet("Sync", onBack, showHeader = showHeader) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                "Place ring on charger for first pairing; only one phone can connect at a time.",
                fontFamily = Obs.prose,
                fontSize = 14.sp,
                color = colors.ink2,
            )

            Rule("ring auth key")
            BasicTextField(
                value = key,
                onValueChange = {
                    key = it.trim()
                    // Persist as soon as it is a valid key, not only after a successful
                    // sync — so a typed key survives an app restart even if the first
                    // sync attempt fails or is interrupted. Stored Keystore-encrypted.
                    if (isValidRingKey(key)) RingKeyStore.save(context, key)
                },
                singleLine = true,
                textStyle = TextStyle(fontFamily = Obs.mono, fontSize = 14.sp, color = colors.ink),
                cursorBrush = SolidColor(colors.ink),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.rule.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            )
            Text(
                if (key.isEmpty()) "32 hex characters, exported from the phone that onboarded this ring."
                else if (isValidRingKey(key)) "Looks like a valid key."
                else "A ring key is 32 hex characters. This one has ${key.length}.",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = if (key.isEmpty() || isValidRingKey(key)) colors.muted else colors.bad,
            )

            ActionRow(if (ring.busy) "Syncing…" else "Connect & Sync") {
                if (ring.busy) return@ActionRow
                // Ask for any missing Bluetooth grants and — on API 33+ — notification
                // permission so the ongoing sync notification is visible. The sync starts
                // from the launcher callback once Bluetooth is granted.
                val toRequest = syncPermissionsToRequest(context)
                if (toRequest.isNotEmpty()) {
                    permissionLauncher.launch(toRequest)
                } else {
                    ring.sync()
                }
            }
            permissionNote?.let {
                Text(it, fontFamily = Obs.prose, fontSize = 13.sp, color = colors.bad)
            }
            if (ring.status.isNotEmpty()) {
                Text(ring.status, fontFamily = Obs.mono, fontSize = 12.sp, color = colors.ink2)
            }
            ring.lastSummary?.let { report ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ObsStat("serial", report.serial)
                    ObsStat("events synced", "${report.eventsSynced}")
                    ObsStat("newly inserted", "${report.inserted}")
                    ObsStat("next cursor", "${report.nextCursor}")
                }
            }

            Rule("homelab sync (hub)")
            val validHubUrl = normalizeAndValidateHubUrl(hubUrl)
            val hubDisabled = hubBusy || ring.busy
            BasicTextField(
                value = hubUrl,
                onValueChange = {
                    hubUrl = it
                    ManziSync.setServerUrl(context, it)
                },
                singleLine = true,
                textStyle = TextStyle(fontFamily = Obs.mono, fontSize = 14.sp, color = colors.ink),
                cursorBrush = SolidColor(colors.ink),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.rule.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            )
            Text(
                if (validHubUrl != null) "Homelab hub URL saved ($validHubUrl)."
                else "Enter an https:// hub URL (e.g. https://oura.pakbania.nyc).",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = if (validHubUrl != null) colors.muted else colors.bad,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "hub user",
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        color = colors.ink2,
                        modifier = Modifier.width(68.dp),
                    )
                    BasicTextField(
                        value = hubUser,
                        onValueChange = { hubUser = it },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = Obs.mono, fontSize = 14.sp, color = colors.ink),
                        cursorBrush = SolidColor(colors.ink),
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Text,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .background(colors.rule.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "hub pass",
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        color = colors.ink2,
                        modifier = Modifier.width(68.dp),
                    )
                    BasicTextField(
                        value = hubPass,
                        onValueChange = { hubPass = it },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = Obs.mono, fontSize = 14.sp, color = colors.ink),
                        cursorBrush = SolidColor(colors.ink),
                        visualTransformation = if (showHubPass) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Password,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .background(colors.rule.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                    )
                    ActionRowInline(if (showHubPass) "hide" else "show") {
                        showHubPass = !showHubPass
                    }
                    ActionRowInline("save") {
                        val u = hubUser
                        val p = hubPass
                        scope.launch(Dispatchers.IO) {
                            ManziSync.saveHubCredentials(context, u, p)
                        }
                    }
                }
                val hasHubAuth = hubUser.isNotBlank() && hubPass.isNotEmpty()
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (hasHubAuth) "Hub login saved (encrypted in Android Keystore)."
                        else "Optional: leave blank if hub auth is off.",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                        modifier = Modifier.weight(1f),
                    )
                    if (hubUser.isNotEmpty() || hubPass.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        ActionRowInline("clear auth") {
                            hubUser = ""
                            hubPass = ""
                            showHubPass = false
                            ManziSync.clearHubCredentials(context)
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "auto push after ring sync",
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = colors.ink2,
                )
                Segmented(
                    options = listOf("off", "on"),
                    selectedIndex = if (hubAutoPush) 1 else 0,
                    onSelect = {
                        hubAutoPush = it == 1
                        ManziSync.setAutoPushEnabled(context, hubAutoPush)
                    },
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.alpha(if (hubDisabled) 0.45f else 1f)) {
                    ActionRow(if (hubAction == "key") "Importing auth key…" else "Import auth key from Hub") {
                        if (hubDisabled) return@ActionRow
                        if (ManziSync.setServerUrl(context, hubUrl) == null) {
                            hubStatus = "enter a valid hub URL first"
                            return@ActionRow
                        }
                        scope.launch {
                            hubBusy = true
                            hubAction = "key"
                            hubStatus = "fetching ring auth key from hub…"
                            val res = withContext(Dispatchers.IO) { ManziSync.importKeyFromHub(context) }
                            res.onSuccess { msg ->
                                key = RingKeyStore.load(context) ?: key
                                hubStatus = msg
                                hubLastSyncAtMs = ManziSync.lastSyncAtMs(context)
                            }.onFailure { err ->
                                hubStatus = err.message ?: "failed to import auth key from hub"
                            }
                            hubBusy = false
                            hubAction = null
                        }
                    }
                }
                Box(Modifier.alpha(if (hubDisabled) 0.45f else 1f)) {
                    ActionRow(if (hubAction == "pull") "Pulling database…" else "Pull database from Hub") {
                        if (hubDisabled) return@ActionRow
                        if (ManziSync.setServerUrl(context, hubUrl) == null) {
                            hubStatus = "enter a valid hub URL first"
                            return@ActionRow
                        }
                        scope.launch {
                            hubBusy = true
                            hubAction = "pull"
                            hubStatus = "pulling database from hub…"
                            val res = withContext(Dispatchers.IO) { ManziSync.pullDatabaseFromHub(context) }
                            res.onSuccess {
                                hubStatus = ManziSync.lastStatus(context)
                                hubLastSyncAtMs = ManziSync.lastSyncAtMs(context)
                                onSynced()
                            }.onFailure { err ->
                                hubStatus = err.message ?: "failed to pull database from hub"
                            }
                            hubBusy = false
                            hubAction = null
                        }
                    }
                }
                Box(Modifier.alpha(if (hubDisabled) 0.45f else 1f)) {
                    ActionRow(if (hubAction == "push") "Pushing database…" else "Push database to Hub") {
                        if (hubDisabled) return@ActionRow
                        if (ManziSync.setServerUrl(context, hubUrl) == null) {
                            hubStatus = "enter a valid hub URL first"
                            return@ActionRow
                        }
                        scope.launch {
                            hubBusy = true
                            hubAction = "push"
                            hubStatus = "pushing database to hub…"
                            val res = withContext(Dispatchers.IO) { ManziSync.pushDatabaseToHub(context) }
                            res.onSuccess {
                                hubStatus = ManziSync.lastStatus(context)
                                hubLastSyncAtMs = ManziSync.lastSyncAtMs(context)
                            }.onFailure { err ->
                                hubStatus = err.message ?: "failed to push database to hub"
                            }
                            hubBusy = false
                            hubAction = null
                        }
                    }
                }
            }
            if (hubStatus.isNotEmpty()) {
                Text(hubStatus, fontFamily = Obs.mono, fontSize = 12.sp, color = colors.ink2)
            }
            hubLastSyncAtMs?.let { ts ->
                val formatted = remember(ts) {
                    SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(ts))
                }
                ObsStat("last hub sync", formatted)
            }

            Rule("app update")
            ObsStat("installed", "${currentAppVersion.first} (#${currentAppVersion.second})")
            val updateDisabled = updateBusy || hubBusy
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.alpha(if (updateDisabled) 0.45f else 1f)) {
                    ActionRow(if (updateBusy) "Working…" else "Check for update") {
                        if (updateDisabled) return@ActionRow
                        if (ManziSync.setServerUrl(context, hubUrl) == null) {
                            updateStatus = "enter a valid hub URL first"
                            return@ActionRow
                        }
                        scope.launch {
                            updateBusy = true
                            updateStatus = "checking hub /app/version.json…"
                            val res = withContext(Dispatchers.IO) { AppUpdater.checkForUpdate(context) }
                            res.onSuccess { check ->
                                updateCheck = check
                                updateStatus = if (check.updateAvailable) {
                                    "update available: ${check.remote.versionName} (#${check.remote.versionCode}). Tap Download & install."
                                } else {
                                    "up to date (${check.remote.versionName}, #${check.remote.versionCode})"
                                }
                            }.onFailure { err ->
                                updateStatus = err.message ?: "update check failed"
                            }
                            updateBusy = false
                        }
                    }
                }
                updateCheck?.let { check ->
                    val label = if (check.updateAvailable) {
                        "Download & install ${check.remote.versionName}"
                    } else {
                        "Reinstall ${check.remote.versionName} from Hub"
                    }
                    Box(Modifier.alpha(if (updateDisabled) 0.45f else 1f)) {
                        ActionRow(label) {
                            if (updateDisabled) return@ActionRow
                            scope.launch {
                                updateBusy = true
                                updateStatus = "downloading verified APK…"
                                var lastPct = -1
                                var lastTickMs = 0L
                                val res = withContext(Dispatchers.IO) {
                                    AppUpdater.downloadAndVerifyApk(context, check.remote) { done, total ->
                                        val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else -1
                                        val nowMs = System.currentTimeMillis()
                                        if ((pct >= 0 && pct != lastPct) || nowMs - lastTickMs >= 100L) {
                                            lastPct = pct
                                            lastTickMs = nowMs
                                            val labelPct = if (pct >= 0) " ($pct%)" else ""
                                            scope.launch { updateStatus = "downloading APK$labelPct…" }
                                        }
                                    }
                                }
                                res.onSuccess { apkFile ->
                                    updateStatus = "SHA-256 verified. Opening Android installer…"
                                    AppUpdater.launchInstaller(context, apkFile).onFailure { err ->
                                        updateStatus = err.message ?: "could not open installer"
                                    }
                                }.onFailure { err ->
                                    updateStatus = err.message ?: "APK download failed"
                                }
                                updateBusy = false
                            }
                        }
                    }
                }
            }
            if (updateStatus.isNotEmpty()) {
                Text(updateStatus, fontFamily = Obs.mono, fontSize = 12.sp, color = colors.ink2)
            }

            Rule("danger zone")
            ActionRow("Reset local sync database") { ring.resetLocalDatabase() }
            Text(
                "Deletes local DB only; ring history stays intact.",
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = colors.muted,
            )

            Rule("diagnostics")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Segmented(
                    options = listOf("hide", "show"),
                    selectedIndex = if (showDiagnostics) 1 else 0,
                    onSelect = { showDiagnostics = it == 1 },
                )
                Spacer(Modifier.weight(1f))
                ActionRowInline("copy all") { copyDiagnostics(context) }
            }
            if (showDiagnostics) {
                val crashes = remember { Diagnostics.previousCrashes(context) }
                if (crashes.isNotEmpty()) {
                    Text(
                        "${crashes.size} previous crash log(s) retained; 'copy all' includes them.",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.bad,
                    )
                }
                Text(
                    Diagnostics.transcript().takeLast(20_000),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                        .background(colors.rule.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
                        .padding(10.dp)
                        .verticalScroll(rememberScrollState()),
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.ink2,
                )
            }
        }
    }
}

@Composable
private fun ActionRowInline(label: String, onClick: () -> Unit) {
    val colors = Obs.colors
    Text(
        label,
        modifier = Modifier
            .clickable(onClick = onClick)
            .background(colors.rule.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        fontFamily = Obs.mono,
        fontSize = 12.sp,
        color = colors.ink,
    )
}

/**
 * The permissions to ask for before a manual sync: any missing Bluetooth grants, plus
 * POST_NOTIFICATIONS on API 33+ so the ongoing sync notification can show. The notification
 * grant is best-effort — a denial doesn't stop the sync, only hides its notification.
 */
private fun syncPermissionsToRequest(context: Context): Array<String> {
    val ble = BlePermissions.missing(context)
    val notif = if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
    return (ble + notif).toTypedArray()
}

private fun copyDiagnostics(context: Context) {
    Diagnostics.flush()
    val crashes = Diagnostics.previousCrashes(context).joinToString("\n\n") {
        "── ${it.name} ──\n${it.readText()}"
    }
    val text = buildString {
        append(Diagnostics.transcript())
        if (crashes.isNotEmpty()) {
            append("\n\n══ previous crashes ══\n")
            append(crashes)
        }
    }
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("open oura diagnostics", text))
}
