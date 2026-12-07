package com.bumki.frontal

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 결제 직후 알림: 카드 승인·결제 알림(문자 알림 포함)이 오면
 * "💳 9,800원 · 이번 달 쓸 돈 98만원 남음"을 바로 띄워요.
 * 금액은 앱이 마지막으로 보낸 생활비 요약(w_money)에서 어림해 계산하고,
 * 앱을 열면 정확한 값으로 다시 맞춰져요.
 */
object PayAlert {
    private const val PREFS = "frontal"
    private const val KEY_MONEY = "w_money"
    private const val KEY_RECENT = "pay_alert_recent"
    private const val CHANNEL = "pay_alert"
    private const val NOTI_ID = 7_310

    private val PAY = Regex("승인|결제|사용|매출")
    private val NOT_PAY = Regex("취소|입금|환불|거절|한도초과|잔액부족|실패")
    private val AMOUNT = Regex("([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)\\s*원")
    private val NOT_AMOUNT_BEFORE = Regex("(누적|잔액|한도|이용가능|가능|총)\\s*:?\\s*$")

    fun check(ctx: Context, body: String, postTime: Long) {
        if (!PAY.containsMatchIn(body) || NOT_PAY.containsMatchIn(body)) return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val m = runCatching { JSONObject(prefs.getString(KEY_MONEY, null) ?: return) }.getOrNull() ?: return
        if (!m.optBoolean("payAlert", true)) return
        val budget = m.optLong("budget", 0L)
        if (budget <= 0) return
        val amount = amountOf(body) ?: return
        if (amount < 100) return

        // 같은 결제가 문자·앱 알림으로 두 번 오면 한 번만 (15분 안 같은 금액)
        val recent = runCatching { JSONArray(prefs.getString(KEY_RECENT, "[]")) }.getOrDefault(JSONArray())
        val keep = JSONArray()
        var dup = false
        for (i in 0 until recent.length()) {
            val o = recent.optJSONObject(i) ?: continue
            val t = o.optLong("t")
            if (postTime - t > 15 * 60_000L) continue
            keep.put(o)
            if (o.optLong("a") == amount) dup = true
        }
        if (dup) { prefs.edit().putString(KEY_RECENT, keep.toString()).apply(); return }
        keep.put(JSONObject().put("a", amount).put("t", postTime))
        prefs.edit().putString(KEY_RECENT, keep.toString()).apply()

        // 어림 계산: 이번 달이 아니면 새로 시작
        val ym = LocalDate.now().toString().substring(0, 7)
        val same = m.optString("ym") == ym
        val used = (if (same) m.optLong("used", 0L) else 0L) + amount
        val fixedLeft = if (same) m.optLong("fixedLeft", 0L) else 0L
        m.put("ym", ym).put("used", used)
        prefs.edit().putString(KEY_MONEY, m.toString()).apply()
        runCatching { MoneyEngWidget.updateAll(ctx, keepMoney = true) }

        val left = budget - used - fixedLeft
        val pct = Math.round(used * 100.0 / budget)
        val ratio = left.toDouble() / budget
        val title = if (left >= 0) "💳 ${MoneyEngWidget.won(amount)} · 이번 달 쓸 돈 ${MoneyEngWidget.won(left)} 남음"
        else "💳 ${MoneyEngWidget.won(amount)} · 예산을 ${MoneyEngWidget.won(-left)} 넘었어요"
        val mood = when { left < 0 -> "🔴 예산 초과"; ratio <= 0.2 -> "🔴 위험 · 꼭 필요한 것만"; ratio <= 0.5 -> "🟡 주의"; else -> "🟢 넉넉" }
        val text = "$mood · 생활비 ${MoneyEngWidget.won(budget)} 중 ${pct}% 사용" +
            (if (fixedLeft > 0) " · 나갈 고정비 ${MoneyEngWidget.won(fixedLeft)} 미리 뺌" else "")
        notify(ctx, title, text)
    }

    private fun amountOf(body: String): Long? {
        for (mt in AMOUNT.findAll(body)) {
            val before = body.substring(maxOf(0, mt.range.first - 8), mt.range.first)
            if (NOT_AMOUNT_BEFORE.containsMatchIn(before)) continue
            return mt.groupValues[1].replace(",", "").toLongOrNull()
        }
        return null
    }

    private fun notify(ctx: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "결제 직후 남은 돈", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "카드를 쓰면 이번 달 쓸 돈이 얼마 남았는지 바로 알려 줘요"
                        enableVibration(false)
                    }
                )
            }
        }
        val open = PendingIntent.getActivity(
            ctx, NOTI_ID,
            Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "money")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(6 * 60 * 60_000L)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(NOTI_ID, n) } catch (_: SecurityException) { }
    }
}
