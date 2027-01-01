package com.openband.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.io.File
import java.security.MessageDigest

/** The certificate of the published versions. tools/publish-update.sh checks for the same one. */
private const val SIGNER = "82b155f0a2ba30ca29dcd707437162963611506d4e2f0bfabadeceb3ddacc479"

/** False for an app somebody built from the source, because their key is another one. */
internal fun isPublishedBuild(context: Context, signer: String = SIGNER): Boolean {
    val signers = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        .signingInfo?.apkContentsSigners.orEmpty()
    return signers.any { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } == signer }
}

/** Hands [apk] to Android, which refuses anything not signed with the key of the installed app. */
internal fun installOverThisApp(context: Context, apk: File) {
    val installer = context.packageManager.packageInstaller
    // Left over from attempts nobody finished. They take up space.
    installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }

    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(context.packageName)
        setSize(apk.length())
        setInstallReason(PackageManager.INSTALL_REASON_USER)
        // The person has just tapped Update. Android may still ask, and does for the first one.
        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
    }
    val id = installer.createSession(params)
    installer.openSession(id).use { session ->
        session.openWrite("app", 0, apk.length()).use { out ->
            apk.inputStream().use { it.copyTo(out) }
            session.fsync(out)
        }
        // Mutable, because Android adds its answer to the intent.
        val answer = PendingIntent.getBroadcast(
            context, id, Intent(context, InstallReceiver::class.java),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session.commit(answer.intentSender)
    }
}

/** Android's answer to an installation. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updates = (context.applicationContext as OpenBandApplication).updates
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val question = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            if (question != null) updates.ask(question) else updates.installFailed(UpdateProblem.NOT_INSTALLED)
            return
        }
        if (status == PackageInstaller.STATUS_SUCCESS) return
        Log.w("OpenBand", "Update not installed: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        updates.installFailed(
            when (status) {
                PackageInstaller.STATUS_FAILURE_ABORTED -> null // The person said no.
                PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateProblem.BLOCKED
                PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateProblem.NO_SPACE
                else -> UpdateProblem.NOT_INSTALLED
            },
        )
    }
}

/** An update closes the app, so this says when it is ready again. :band's own receiver resumes the recording. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val updates = (context.applicationContext as OpenBandApplication).updates
        File(context.cacheDir, "update.apk").delete()
        UpdateNotification.show(context, "Updated to version ${updates.installedName}", "Tap to open the app.", openPage = false)
    }
}

internal object UpdateNotification {
    const val OPEN_UPDATES = "open_updates"
    private const val CHANNEL = "updates"
    private const val ID = 0x0BD8

    fun show(context: Context, title: String, text: String, openPage: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java)
        // Low, so that it makes no sound at night.
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_LOW))
        val open = Intent(context, MainActivity::class.java).putExtra(OPEN_UPDATES, openPage)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        // Without the permission Android drops it silently.
        manager.notify(
            ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(com.openband.app.band.R.drawable.band_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(PendingIntent.getActivity(context, ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .build(),
        )
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)
}
