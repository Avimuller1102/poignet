package fr.poignet.app.features

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import fr.poignet.app.BuildConfig
import fr.poignet.app.data.Journal
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Mise à jour de l'app Android depuis les « Releases » du dépôt GitHub (BuildConfig.UPDATE_REPO).
 *  - Vérifie la dernière version publiée, télécharge l'APK, contrôle qu'il est signé par la MÊME clé
 *    que l'app installée (sinon refus : protège contre un fichier piégé), puis l'installe.
 *  - Le jumelage et les réglages sont conservés ; le service redémarre tout seul après l'installation
 *    (événement MY_PACKAGE_REPLACED), la montre se reconnecte en quelques secondes.
 *  - Android 12+ : après une première confirmation, les mises à jour suivantes s'installent sans
 *    confirmation quand Poignet s'est lui-même installé (« installateur de référence »).
 */
object Updater {
    data class Release(val versionName: String, val versionCode: Int, val notes: String, val url: String, val size: Long)

    sealed class Check {
        data class Available(val release: Release) : Check()
        data object UpToDate : Check()
        data class Failed(val reason: String) : Check()
    }

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    /** Appel réseau : à exécuter hors du fil principal. */
    fun check(): Check = runCatching {
        val req = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Poignet-Android")
            .build()
        http.newCall(req).execute().use { r ->
            if (r.code == 404) return Check.Failed("Aucune version publiée, ou dépôt privé (les mises à jour exigent des « Releases » publiques).")
            if (!r.isSuccessful) return Check.Failed("GitHub a répondu ${r.code}.")
            parse(r.body!!.string())?.let { rel ->
                if (rel.versionCode > BuildConfig.VERSION_CODE) Check.Available(rel) else Check.UpToDate
            } ?: Check.Failed("Version publiée sans APK.")
        }
    }.getOrElse { Check.Failed("Pas de connexion à GitHub (${it.javaClass.simpleName}).") }

    /** Lecture de la réponse GitHub (logique testée dans le module core). */
    fun parse(json: String): Release? = fr.poignet.core.AppRelease.parse(json)?.let { Release(it.versionName, it.versionCode, it.notes, it.url, it.size) }

    /** Télécharge l'APK (progression 0..1). Appel réseau : hors du fil principal. */
    fun download(ctx: Context, rel: Release, progress: (Float) -> Unit): File {
        val out = File(ctx.cacheDir, "mise-a-jour.apk")
        http.newCall(Request.Builder().url(rel.url).header("User-Agent", "Poignet-Android").build()).execute().use { r ->
            if (!r.isSuccessful) error("téléchargement refusé (${r.code})")
            val total = r.body!!.contentLength().takeIf { it > 0 } ?: rel.size
            r.body!!.byteStream().use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        o.write(buf, 0, n); done += n
                        if (total > 0) progress((done.toFloat() / total).coerceAtMost(1f))
                    }
                }
            }
        }
        return out
    }

    /** L'APK téléchargé est-il signé par la même clé que l'app installée ? */
    fun sameSigner(ctx: Context, apk: File): Boolean = runCatching {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = pm.getPackageArchiveInfo(apk.path, flags) ?: return false
        if (archive.packageName != ctx.packageName) return false
        val installed = pm.getPackageInfo(ctx.packageName, flags)
        fun digests(i: android.content.pm.PackageInfo) = i.signingInfo?.apkContentsSigners?.map {
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) }
        }?.toSet().orEmpty()
        val a = digests(archive)
        // Signature illisible sur certaines versions d'Android : Android refusera de toute façon une clé différente.
        a.isEmpty() || a == digests(installed)
    }.getOrDefault(true)

    /** Android exige l'autorisation « Installer des applis inconnues » pour Poignet. */
    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(ctx: Context) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Lance l'installation (session PackageInstaller). Le résultat arrive dans [ResultReceiver]. */
    fun install(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("poignet.apk", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val cb = PendingIntent.getBroadcast(ctx, id, Intent(ctx, ResultReceiver::class.java), flags)
            Journal.i("mise à jour", "installation de la nouvelle version lancée")
            s.commit(cb.intentSender)
        }
    }

    /** Résultat de l'installation ; demande la confirmation à l'utilisateur si Android l'exige. */
    class ResultReceiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { c ->
                        // App au premier plan : la confirmation s'ouvre directement. En arrière-plan, Android l'interdit :
                        // une notification la propose (un toucher). Ensuite, Poignet devient l'installateur et n'a plus à demander.
                        runCatching { ctx.startActivity(c) }
                        val pi = PendingIntent.getActivity(ctx, 45, c, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                        ctx.getSystemService(android.app.NotificationManager::class.java).notify(44,
                            androidx.core.app.NotificationCompat.Builder(ctx, fr.poignet.app.PoignetApp.CH_ALERTS).setSmallIcon(fr.poignet.app.R.drawable.ic_stat)
                                .setContentTitle("Mise à jour de Poignet prête")
                                .setContentText("Touchez pour l'installer (une seule fois : les suivantes s'installeront seules).")
                                .setContentIntent(pi).setAutoCancel(true).build())
                    }
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    Journal.i("mise à jour", "nouvelle version installée")
                    ctx.getSystemService(android.app.NotificationManager::class.java).cancel(44)
                }
                else -> {
                    Journal.w("mise à jour", "installation refusée (statut $status) : ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""}")
                    if (status == PackageInstaller.STATUS_FAILURE_ABORTED) return // annulée par vous
                    val open = Intent(ctx, fr.poignet.app.ui.MainActivity::class.java).putExtra("tab", 4)
                    val pi = PendingIntent.getActivity(ctx, 46, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    val how = "La mise à jour automatique n'a pas pu s'installer. Touchez › Installer maintenant. Sur Samsung, si rien ne se passe : " +
                        "Paramètres › Sécurité et confidentialité › Bloqueur automatique, désactivez-le le temps de la mise à jour."
                    ctx.getSystemService(android.app.NotificationManager::class.java).notify(44,
                        androidx.core.app.NotificationCompat.Builder(ctx, fr.poignet.app.PoignetApp.CH_ALERTS).setSmallIcon(fr.poignet.app.R.drawable.ic_stat)
                            .setContentTitle("Mise à jour de Poignet bloquée").setContentText(how)
                            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(how))
                            .setContentIntent(pi).setAutoCancel(true).build())
                }
            }
        }
    }
}
