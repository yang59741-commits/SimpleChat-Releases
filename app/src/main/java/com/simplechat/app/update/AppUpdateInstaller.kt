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
import java.security.PublicKey
import java.security.cert.CertificateFactory

internal object AppUpdateInstaller {
    fun directory(context: Context) = File(context.cacheDir, "updates")

    @Suppress("DEPRECATION") // API 26–27 only expose GET_SIGNATURES.
    private val signingFlags: Int
        get() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    fun signingKey(context: Context): PublicKey {
        val installed = context.packageManager.getPackageInfo(context.packageName, signingFlags)
        val signatures = if (Build.VERSION.SDK_INT >= 28) installed.signingInfo?.apkContentsSigners else installed.signatures
        val signer = signatures?.singleOrNull() ?: throw UpdateFailure(UpdateFailure.Reason.INVALID_SIGNATURE)
        return CertificateFactory.getInstance("X.509").generateCertificate(signer.toByteArray().inputStream()).publicKey
    }

    @Suppress("DEPRECATION")
    fun verify(context: Context, file: File, release: AppRelease) {
        val pm = context.packageManager
        val installed = pm.getPackageInfo(context.packageName, signingFlags)
        val update = pm.getPackageArchiveInfo(file.absolutePath, signingFlags)
        if (update == null || update.packageName != context.packageName || update.versionName != release.versionName ||
            (release.versionCode != null && PackageInfoCompat.getLongVersionCode(update) != release.versionCode.toLong()) ||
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
