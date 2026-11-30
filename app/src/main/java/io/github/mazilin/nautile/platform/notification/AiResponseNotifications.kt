package io.github.mazilin.nautile.platform.notification

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.annotation.RequiresPermission
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.mazilin.nautile.MainActivity
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.ai.AiChatState
import io.github.mazilin.nautile.domain.ai.AiPhase
import io.github.mazilin.nautile.domain.model.AiRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** AI 回复与确认共用独立渠道，通知只显示状态。 */
object AiResponseNotifications {
    const val OPEN_AI_ACTION = "io.github.mazilin.nautile.action.OPEN_AI_CONVERSATION"
    private const val CHANNEL_ID = "ai_responses"
    private const val NOTIFICATION_ID = 2201

    fun install(application: Application, state: StateFlow<AiChatState>) {
        val manager = application.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "AI 消息", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val started = mutableSetOf<Activity>()
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { started.add(activity) }
            override fun onActivityStopped(activity: Activity) { started.remove(activity) }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) { started.remove(activity) }
        })
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            var previous = state.value
            state.collect { current ->
                val hadPending = previous.pendingPlan != null || previous.pendingMemory != null
                val hasPending = current.pendingPlan != null || current.pendingMemory != null
                val latestReply = current.messages.lastOrNull { it.role == AiRole.ASSISTANT }?.id
                val previousReply = previous.messages.lastOrNull { it.role == AiRole.ASSISTANT }?.id
                val message = when {
                    hasPending && (!hadPending || current.pendingPlan != previous.pendingPlan || current.pendingMemory != previous.pendingMemory) ->
                        "AI 有操作等待确认"
                    current.phase is AiPhase.Failed && (previous.phase !is AiPhase.Failed || latestReply != previousReply) ->
                        "AI 请求失败"
                    current.unread && (!previous.unread || latestReply != previousReply || previous.phase is AiPhase.Streaming && current.phase !is AiPhase.Streaming) ->
                        "AI 有新回复"
                    else -> null
                }
                previous = current
                if (message != null && started.isEmpty() && canPost(application)) {
                    if (Build.VERSION.SDK_INT < 33 ||
                        ContextCompat.checkSelfPermission(application, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                    ) {
                        post(application, manager, message)
                    }
                } else if (started.isNotEmpty() && !hasPending && !current.unread && current.phase !is AiPhase.Failed) {
                    manager.cancel(NOTIFICATION_ID)
                }
            }
        }
    }

    fun canPost(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun settingsIntent(context: Context): Intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)

    fun dismiss(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun post(context: Context, manager: NotificationManager, message: String) {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(OPEN_AI_ACTION)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val deepLink = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_auto_awesome)
            .setContentTitle("Nautile AI")
            .setContentText(message)
            .setContentIntent(deepLink)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        // 权限可能在状态检查和系统调用之间被收回。
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // 此时仍保留应用内未读或失败状态。
        }
    }
}
