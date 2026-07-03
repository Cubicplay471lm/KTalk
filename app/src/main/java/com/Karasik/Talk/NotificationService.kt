package com.Karasik.Talk

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class NotificationService : Service() {

    companion object {
        var currentUser = ""
        var lastCounts = mutableMapOf<String, Int>()
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var isRunning = false

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannels()
        startForeground(1, createForegroundNotification())
        startChecking()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "karasik_channel",
                "Karasik Talk",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Уведомления о новых сообщениях"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 300, 200, 300)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun createForegroundNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "foreground_channel",
                "Karasik Talk",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Приложение работает в фоне"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }

        return NotificationCompat.Builder(this, "foreground_channel")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("🐟 Karasik Talk")
            .setContentText("Приложение активно в фоне")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startChecking() {
        serviceScope.launch {
            while (isRunning) {
                delay(5000)

                if (currentUser.isNotEmpty()) {
                    try {
                        checkAllChats()
                    } catch (e: Exception) {
                        // игнорируем
                    }
                }
            }
        }
    }

    private suspend fun checkAllChats() {
        withContext(Dispatchers.IO) {
            try {
                val userUrl = URL("https://karasik-talk-default-rtdb.europe-west1.firebasedatabase.app/all/users/${currentUser}.json")
                val userConn = userUrl.openConnection() as HttpURLConnection
                userConn.requestMethod = "GET"
                userConn.connectTimeout = 5000
                userConn.readTimeout = 5000

                val userText = userConn.inputStream.bufferedReader().readText()
                val userJson = JSONObject(userText)
                val chatsArray = userJson.optJSONArray("chats")

                val chatIds = mutableListOf<String>()
                if (chatsArray != null) {
                    for (i in 0 until chatsArray.length()) {
                        chatIds.add(chatsArray.getString(i))
                    }
                }

                for (chatId in chatIds) {
                    val chatUrl = URL("https://karasik-talk-default-rtdb.europe-west1.firebasedatabase.app/all/chats/${chatId}.json")
                    val chatConn = chatUrl.openConnection() as HttpURLConnection
                    chatConn.requestMethod = "GET"
                    chatConn.connectTimeout = 5000
                    chatConn.readTimeout = 5000

                    val chatText = chatConn.inputStream.bufferedReader().readText()
                    val chatJson = JSONObject(chatText)
                    val messages = chatJson.optJSONObject("messages")
                    val count = messages?.length() ?: 0

                    val chatName = chatJson.optString("name", "Чат")

                    val lastCount = lastCounts[chatId] ?: 0

                    if (count > lastCount && count > 0) {
                        var lastMessage = "Новое сообщение"
                        var lastSender = ""
                        if (messages != null) {
                            val keys = messages.keys()
                            var lastKey = ""
                            while (keys.hasNext()) {
                                lastKey = keys.next()
                            }
                            if (lastKey.isNotEmpty()) {
                                val lastMsg = messages.getJSONObject(lastKey)
                                lastSender = lastMsg.optString("from", "")
                                lastMessage = lastMsg.optString("text", "Новое сообщение")
                            }
                        }

                        showNotification(
                            chatName = chatName,
                            message = lastMessage,
                            sender = lastSender
                        )
                        lastCounts[chatId] = count
                    }
                }
            } catch (e: Exception) {
                // игнорируем
            }
        }
    }

    private fun showNotification(chatName: String, message: String, sender: String = "") {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            System.currentTimeMillis().toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notificationText = if (sender.isNotEmpty()) {
            "$sender: $message"
        } else {
            message
        }

        val notification = NotificationCompat.Builder(this, "karasik_channel")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("💬 $chatName")
            .setContentText(notificationText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notificationText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setVibrate(longArrayOf(0, 300, 200, 300))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(System.currentTimeMillis().toInt(), notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        serviceScope.cancel()
    }
}