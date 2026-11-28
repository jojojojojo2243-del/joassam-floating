package com.joassam.floating

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 스스로 업데이트: 깃허브 Releases에 더 높은 빌드가 올라오면 받아 두었다가 설치한다.
 * (설치 자체는 안드로이드 규칙상 처음 한 번은 "설치" 확인이 필요하고, 그 뒤로는 조용히 업데이트되는 폰이 많다)
 */
object Updater {
    // 플로팅 앱 저장소 (공개 저장소여야 휴대폰이 읽을 수 있어요)
    const val REPO = "jojojojojo2243-del/joassam-floating"
    private const val PREFS = "joassam_updater"

    fun currentCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun apk(ctx: Context) = File(ctx.cacheDir, "update.apk")

    /** 받아 둔 새 버전 번호 (없으면 0) */
    fun readyCode(ctx: Context): Long {
        val c = prefs(ctx).getLong("ready_code", 0)
        if (c == prefs(ctx).getLong("fail_code", -1)) return 0
        return if (c > currentCode(ctx) && apk(ctx).exists() && apk(ctx).length() > 100000) c else 0
    }

    /** 새 버전이 있으면 내려받아 둔다. 결과 문장을 onDone으로 돌려준다. (백그라운드 스레드에서 실행) */
    fun checkAndDownload(ctx: Context, force: Boolean, onDone: ((String) -> Unit)? = null) {
        val app = ctx.applicationContext
        val p = prefs(app)
        if (!force && System.currentTimeMillis() - p.getLong("last_check", 0) < 60 * 60 * 1000) { onDone?.invoke(""); return }
        Thread { onDone?.invoke(checkSync(app)) }.start()
    }

    /** 확인·내려받기를 지금 이 스레드에서 (알람에서 씀) */
    fun checkSync(ctx: Context): String {
        val app = ctx.applicationContext
        val p = prefs(app)
        run {
            var msg = ""
            try {
                p.edit().putLong("last_check", System.currentTimeMillis()).apply()
                val json = JSONObject(httpGet("https://api.github.com/repos/$REPO/releases/latest"))
                val tag = json.optString("tag_name", "")
                val latest = Regex("(\\d+)$").find(tag)?.value?.toLongOrNull() ?: 0L
                var url = ""
                val assets = json.optJSONArray("assets")
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) { url = a.optString("browser_download_url"); break }
                }
                val mine = currentCode(app)
                if (url.isEmpty()) {
                    msg = "내려받을 파일이 없어요"
                } else if (p.getString("seen_tag", "") == tag && readyCode(app) == 0L) {
                    msg = "최신 버전이에요 (빌드 $mine)"
                } else if (readyCode(app) > 0L && p.getString("seen_tag", "") == tag) {
                    msg = "새 버전(빌드 ${readyCode(app)})을 받아 두었어요"
                } else {
                    val tmp = File(app.cacheDir, "update.part")
                    download(url, tmp)
                    // 파일 안에 적힌 진짜 버전 번호로 비교 (이름표가 아니라) → 같은 버전을 계속 설치하려는 반복 방지
                    val info = app.packageManager.getPackageArchiveInfo(tmp.absolutePath, 0)
                    val code = if (info == null) 0L else if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
                    p.edit().putString("seen_tag", tag).apply()
                    if (code > mine) {
                        apk(app).delete()
                        tmp.renameTo(apk(app))
                        p.edit().putLong("ready_code", code).apply()
                        msg = "새 버전(빌드 $code)을 받았어요"
                    } else {
                        tmp.delete(); apk(app).delete()
                        p.edit().remove("ready_code").apply()
                        msg = "최신 버전이에요 (빌드 $mine)"
                    }
                }
            } catch (e: Exception) {
                msg = "업데이트 확인 실패: " + (e.message ?: "인터넷을 확인해 주세요")
            }
            return msg
        }
    }

    // ---------- v3.1 자동 업데이트: 관리자가 새 버전을 올리면 폰이 알아서 받아 조용히 설치 ----------
    const val ACTION_UPDATE = "com.joassam.floating.UPDATE"

    /** 2시간마다 확인 알람 (정확할 필요 없음 → 배터리 부담 적음) */
    fun scheduleAuto(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val i = Intent(app, DeliveryReceiver::class.java)
        i.action = ACTION_UPDATE
        // 이미 예약돼 있으면 그대로 둠 (앱을 열 때마다 2시간씩 밀리지 않게)
        if (!force && PendingIntent.getBroadcast(app, 2701, i, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) != null) return
        val pi = PendingIntent.getBroadcast(app, 2701, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 2 * 60 * 60 * 1000L, pi) } catch (e: Exception) {}
    }

    /** 지금 설치해도 되는 때인지: 앱 화면을 보고 있지 않고, 플로팅으로 주문을 받는 중이 아닐 때 (밤 0~6시는 플로팅이 켜져 있어도 설치) */
    fun quietNow(hour: Int, appVisible: Boolean, bubbleOn: Boolean): Boolean =
        !appVisible && (!bubbleOn || hour in 0..5)

    /** 알람에서: 확인 → 받기 → 조용할 때 설치 */
    fun autoRun(ctx: Context) {
        val app = ctx.applicationContext
        try { checkSync(app) } catch (e: Exception) {}
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (readyCode(app) > 0L && quietNow(h, MainActivity.visible, BubbleService.instance != null) && allowedNow(app, false)) installIfReady(app)
    }

    // ---------- v3.3: 설치 확인 창 처리 (취소했는데 계속 '업데이트를 못 했어요'가 뜨던 문제) ----------
    /** 지금 이 버전을 설치하러 가도 되는지 (화면을 보고 있는지 여부 포함) */
    fun allowedNow(ctx: Context, foreground: Boolean): Boolean {
        val p = prefs(ctx)
        return AppLogic.updateAllowed(System.currentTimeMillis(), readyCode(ctx), p.getLong("aborted_code", 0), p.getLong("aborted_at", 0), p.getLong("notified_code", 0), foreground)
    }

    /** 사용자가 설치 확인 창을 닫음 → 이 버전은 백그라운드에서 다시 묻지 않음 (조용히) */
    fun markAborted(ctx: Context) {
        val p = prefs(ctx)
        p.edit().putLong("aborted_code", p.getLong("ready_code", 0)).putLong("aborted_at", System.currentTimeMillis()).apply()
    }

    /** 화면 밖이라 확인 창을 못 띄울 때: '눌러서 설치' 알림을 한 번만 */
    fun notifyConfirm(ctx: Context, confirm: Intent) {
        val app = ctx.applicationContext
        val p = prefs(app)
        val code = p.getLong("ready_code", 0)
        p.edit().putLong("notified_code", code).apply()
        try {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("update") == null) {
                nm.createNotificationChannel(android.app.NotificationChannel("update", "앱 업데이트", android.app.NotificationManager.IMPORTANCE_DEFAULT))
            }
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = PendingIntent.getActivity(app, 2702, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = android.app.Notification.Builder(app, "update")
                .setContentTitle("조아저씨쌈 앱 새 버전")
                .setContentText("눌러서 설치하세요 (한 번만 허락하면 다음부터는 저절로 돼요)")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(2702, n)
        } catch (e: Exception) {}
    }

    fun clearNotify(ctx: Context) {
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).cancel(2702) } catch (e: Exception) {}
    }

    /** 방금(30분 안에) 설치를 시도했으면 true → 같은 확인 창이 계속 뜨지 않게 */
    fun triedRecently(ctx: Context): Boolean =
        System.currentTimeMillis() - prefs(ctx).getLong("last_install_try", 0) < 30 * 60 * 1000

    fun markFailed(ctx: Context) {
        val p = prefs(ctx)
        p.edit().putLong("fail_code", p.getLong("ready_code", 0)).apply()
    }

    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** 받아 둔 새 버전이 있으면 설치를 시작한다. 시작했으면 true */
    fun installIfReady(ctx: Context): Boolean {
        val app = ctx.applicationContext
        if (readyCode(app) == 0L || !canInstall(app)) return false
        return try {
            val pi = app.packageManager.packageInstaller
            // v3.3: 예전에 시작만 하고 끝나지 않은 설치는 정리 (쌓이면 '설치가 중간에 취소됨'이 나중에 한꺼번에 뜸)
            try { for (old in pi.mySessions) { try { pi.abandonSession(old.sessionId) } catch (e: Exception) {} } } catch (e: Exception) {}
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val id = pi.createSession(params)
            pi.openSession(id).use { s ->
                apk(app).inputStream().use { input ->
                    s.openWrite("update", 0, apk(app).length()).use { out ->
                        input.copyTo(out); s.fsync(out)
                    }
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(app, id, Intent(app, UpdateReceiver::class.java), flags)
                s.commit(pending.intentSender)
            }
            prefs(app).edit().putLong("last_install_try", System.currentTimeMillis()).apply()
            true
        } catch (e: Exception) { false }
    }

    private fun httpGet(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "joassam-floating")
        if (c.responseCode != 200) throw Exception("서버 응답 " + c.responseCode)
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun download(u: String, to: File) {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 60000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "joassam-floating")
        if (c.responseCode != 200) throw Exception("내려받기 응답 " + c.responseCode)
        c.inputStream.use { i -> to.outputStream().use { o -> i.copyTo(o) } }
    }
}

/** 설치 진행 상태를 받는다. 확인 창이 필요하면 띄운다. */
class UpdateReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
        if (status == PackageInstaller.STATUS_SUCCESS) { Updater.clearNotify(ctx); return }
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            // v3.3: 확인 창을 닫았거나 시간이 지나 취소된 것 → 오류 안내 없이 조용히, 이 버전은 백그라운드에서 다시 묻지 않음
            Updater.markAborted(ctx)
            return
        }
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
            Updater.markFailed(ctx)
            // 진짜 실패(파일 문제 등)는 앱을 보고 있을 때만 한 번 알림
            if (MainActivity.visible || SettingsActivity.visible) android.widget.Toast.makeText(ctx, "업데이트를 못 했어요 (" + why.take(60) + "). 설정 → 업데이트 확인에서 다시 받아 주세요", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
        if (confirm != null) {
            if (MainActivity.visible || SettingsActivity.visible) {
                // 앱 화면을 보고 있을 때만 바로 확인 창
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(confirm) } catch (_: Exception) { Updater.notifyConfirm(ctx, confirm) }
            } else {
                // 화면 밖에서는 확인 창을 못 띄움(안드로이드 규칙) → '눌러서 설치' 알림
                Updater.notifyConfirm(ctx, confirm)
            }
        }
    }
}
