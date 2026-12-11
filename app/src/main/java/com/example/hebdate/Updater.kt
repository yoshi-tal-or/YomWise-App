package com.example.hebdate

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Build
import android.view.View
import android.widget.RemoteViews

object Updater {
    const val ACTION = "com.example.hebdate.UPDATE"
    private const val CH = "date_v2"
    private const val OLD_CH = "hebdate"

    fun lines(p: Prefs, i: Info): List<String> = listOfNotNull(
        i.omer.takeIf { p.showOmer && it.isNotBlank() },
        i.parsha.takeIf { p.showParsha && it.isNotBlank() },
        i.chag.takeIf { p.showChag && it.isNotBlank() },
        i.daf.takeIf { p.showDaf && it.isNotBlank() },
        i.candle.takeIf { p.showCandle && it.isNotBlank() },
        i.nextZman.takeIf { p.showZman && it.isNotBlank() }
    )

    fun refresh(ctx: Context) {
        val p = Prefs(ctx)
        val info = try { Calc.compute(p) } catch (e: Exception) { null }
        if (info == null) {
            schedule(ctx, System.currentTimeMillis() + 15 * 60 * 1000L)
            return
        }
        try { notification(ctx, p, info) } catch (e: Exception) { }
        try { widgets(ctx, p, info) } catch (e: Exception) { }
        schedule(ctx, info.nextChange)
    }

    private fun openApp(ctx: Context): PendingIntent =
        PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun notification(ctx: Context, p: Prefs, i: Info) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!p.notifOn) { nm.cancel(1); return }
        // Android never lets an app raise an existing channel's importance, so this is a new channel
        nm.deleteNotificationChannel(OLD_CH)
        val ch = NotificationChannel(CH, "YomWise date", NotificationManager.IMPORTANCE_DEFAULT)
        ch.setShowBadge(false)
        ch.setSound(null, null)
        ch.enableVibration(false)
        ch.enableLights(false)
        nm.createNotificationChannel(ch)

        val del = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, UpdateReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val he = p.hebrew
        fun r(t: String) = if (he && t.isNotEmpty()) "\u200F" + t else t
        val body = lines(p, i)
        val bmp = IconMaker.make(i.iconDay, i.iconMonth, p.stackedIcon)
        // Custom views so the text direction and alignment can be forced (Hebrew: right to left)
        val small = RemoteViews(ctx.packageName, if (he) R.layout.notif_small else R.layout.notif_small_ltr)
        small.setTextViewText(R.id.n_title, r(i.title))
        small.setTextViewText(R.id.n_text, r(body.firstOrNull() ?: ""))
        small.setViewVisibility(R.id.n_text, if (body.isEmpty()) View.GONE else View.VISIBLE)
        val big = RemoteViews(ctx.packageName, if (he) R.layout.notif_big else R.layout.notif_big_ltr)
        big.setTextViewText(R.id.n_title, r(i.title))
        big.setTextViewText(R.id.n_text, body.joinToString("\n") { r(it) })
        if (p.notifText != 0) {
            val c = if (p.notifText == 1) 0xFFFFFFFF.toInt() else 0xFF1A1A1A.toInt()
            for (rv in listOf(small, big)) {
                rv.setTextColor(R.id.n_title, c)
                rv.setTextColor(R.id.n_text, c)
            }
        }
        big.setViewVisibility(R.id.n_text, if (body.isEmpty()) View.GONE else View.VISIBLE)
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(Icon.createWithBitmap(bmp))
            .setLargeIcon(largeIcon(ctx))
            .setContentTitle(r(i.title))
            .setContentText(r(body.firstOrNull() ?: ""))
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openApp(ctx))
            .setDeleteIntent(del)
            .build()
        nm.notify(1, n)
    }

    private fun largeIcon(ctx: Context): Bitmap {
        val src = BitmapFactory.decodeResource(ctx.resources, R.drawable.yw_logo_round)
        return Bitmap.createScaledBitmap(src, 192, 192, true)
    }

    private fun widgets(ctx: Context, p: Prefs, i: Info) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val he = p.hebrew
        val specs = listOf(
            Triple(DateWidget::class.java, if (he) R.layout.widget else R.layout.widget_ltr, false),
            Triple(DateWidget3x2::class.java, if (he) R.layout.widget_3x2 else R.layout.widget_3x2_ltr, false),
            Triple(DateWidget2x2::class.java, if (he) R.layout.widget_2x2 else R.layout.widget_2x2_ltr, false),
            Triple(DateWidget4x1::class.java, if (he) R.layout.widget_4x1 else R.layout.widget_4x1_ltr, true)
        )
        for ((cls, layout, compact) in specs) {
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, cls))
            if (ids.isEmpty()) continue
            val rv = RemoteViews(ctx.packageName, layout)
            rv.setTextViewText(R.id.w_title, i.title)
            if (compact) {
                val text = lines(p, i).take(2).joinToString("  ·  ")
                rv.setTextViewText(R.id.w_compact, text)
                rv.setViewVisibility(R.id.w_compact, if (text.isBlank()) View.GONE else View.VISIBLE)
            } else {
                fun line(id: Int, show: Boolean, text: String) {
                    rv.setTextViewText(id, text)
                    rv.setViewVisibility(id, if (show && text.isNotBlank()) View.VISIBLE else View.GONE)
                }
                line(R.id.w_omer, p.showOmer, i.omer)
                line(R.id.w_parsha, p.showParsha, i.parsha)
                line(R.id.w_chag, p.showChag, i.chag)
                line(R.id.w_daf, p.showDaf, i.daf)
                line(R.id.w_candle, p.showCandle, i.candle)
                line(R.id.w_zman, p.showZman, i.nextZman)
            }
            if (p.widgetTap) rv.setOnClickPendingIntent(R.id.root, openApp(ctx))
            mgr.updateAppWidget(ids, rv)
        }
    }

    private fun schedule(ctx: Context, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, 2, Intent(ctx, UpdateReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        try {
            if (canExact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }
}
