package com.simplechat.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

internal object AppUpdateInstaller {
    fun directory(context: Context) = File(context.cacheDir, "updates")

    @Suppress("DEPRECATION") // API 26–27 only expose GET_SIGNATURES.
    fun verify(context: Context, file: File, versionName: String) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val update = pm.getPackageArchiveInfo(file.absolutePath, flags)
        if (update == null || update.packageName != context.packageName || update.versionName != versionName ||
            PackageInfoCompat.getLongVersionCode(update) <= PackageInfoCompat.getLongVersionCode(installed) ||
            !matchesSigningIdentity(installed, update)
        ) {
            throw SecurityException("Invalid application update")
        }
    }

    @Suppress("DEPRECATION")
    private fun matchesSigningIdentity(installed: PackageInfo, update: PackageInfo): Boolean {
        if (Build.VERSION.SDK_INT < 28) {
            val current = installed.signatures.orEmpty().toSet()
            return current.isNotEmpty() && current == update.signatures.orEmpty().toSet()
        }
        val current = installed.signingInfo?.apkContentsSigners.orEmpty().toSet()
        val next = update.signingInfo ?: return false
        if (current.isEmpty()) return false
        if (current == next.apkContentsSigners.orEmpty().toSet()) return true
        // A single signer may have rotated through an Android-verified signing lineage.
        return current.size == 1 && !next.hasMultipleSigners() &&
            current.single() in next.signingCertificateHistory.orEmpty()
    }

    fun permissionIntent(context: Context): Intent? {
        if (context.packageManager.canRequestPackageInstalls()) return null
        return Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
    }

    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }
}
