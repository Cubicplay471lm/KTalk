package com.Karasik.Talk

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private val handler = Handler(Looper.getMainLooper())
    private val chatMessageCounts = mutableMapOf<String, Int>()
    private var currentUser = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        createNotificationChannel()
        requestNotificationPermission()

        // ЗАПУСКАЕМ ФОНОВУЮ СЛУЖБУ
        val serviceIntent = Intent(this, NotificationService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        setupWebView()
        setupSwipeRefresh()
        startCheckingAllChats()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }
    }

    private fun setupSwipeRefresh() {
        swipeRefresh = findViewById(R.id.swipeRefresh)
        swipeRefresh.setOnRefreshListener {
            webView.reload()
            if (currentUser.isNotEmpty() && currentUser != "null" && currentUser != "undefined") {
                loadUserChats(currentUser)
            }
            swipeRefresh.isRefreshing = false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView = findViewById(R.id.webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                swipeRefresh.isRefreshing = false
                injectJavaScript()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                request.grant(request.resources)
            }
        }

        webView.addJavascriptInterface(WebAppInterface(), "Android")
        webView.loadUrl("https://cubicplay471lm.github.io/mango-empire/")
    }

    // ===== ИНТЕРФЕЙС ДЛЯ JS =====
    inner class WebAppInterface {
        @JavascriptInterface
        fun setUser(login: String) {
            currentUser = login
            println("✅ Пользователь: $login")

            NotificationService.currentUser = login
            updateOnlineStatus() // 👈 ОНЛАЙН

            if (login.isNotEmpty() && login != "null" && login != "undefined") {
                showNotification("🐟 Добро пожаловать!", "Привет, $login! Ты в Карасикославии!")
                loadUserChats(login)
            }
        }

        @JavascriptInterface
        fun onNewMessage(chatId: String, count: Int) {
            println("📩 Чат $chatId: сообщений $count")
        }
    }

    // ===== ОНЛАЙН СТАТУС =====
    private fun updateOnlineStatus() {
        if (currentUser.isNotEmpty() && currentUser != "null" && currentUser != "undefined") {
            Thread {
                try {
                    val url = URL("https://karasik-talk-default-rtdb.europe-west1.firebasedatabase.app/all/users/${currentUser}/online.json")
                    val conn = url.openConnection() as HttpURLConnection
                    conn.requestMethod = "PUT"
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.doOutput = true

                    val json = JSONObject().apply {
                        put("status", "online")
                        put("lastSeen", System.currentTimeMillis())
                    }
                    conn.outputStream.write(json.toString().toByteArray())
                    conn.responseCode
                    conn.disconnect()
                } catch (e: Exception) { }
            }.start()
        }
    }

    // ===== ЗАГРУЗКА ЧАТОВ =====
    private fun loadUserChats(login: String) {
        Thread {
            try {
                val url = URL("https://karasik-talk-default-rtdb.europe-west1.firebasedatabase.app/all/users/${login}.json")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.connectTimeout = 5000
                conn.readTimeout = 5000

                val text = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(text)
                val chatsArray = json.optJSONArray("chats")

                if (chatsArray != null) {
                    for (i in 0 until chatsArray.length()) {
                        val chatId = chatsArray.getString(i)
                        loadChatMessageCount(chatId)
                    }
                }
            } catch (e: Exception) {
                println("❌ Ошибка загрузки чатов: ${e.message}")
            }
        }.start()
    }

    private fun loadChatMessageCount(chatId: String) {
        Thread {
            try {
                val url = URL("https://karasik-talk-default-rtdb.europe-west1.firebasedatabase.app/all/chats/${chatId}.json")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.connectTimeout = 5000
                conn.readTimeout = 5000

                val text = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(text)
                val messages = json.optJSONObject("messages")
                val count = messages?.length() ?: 0

                chatMessageCounts[chatId] = count
                NotificationService.lastCounts[chatId] = count
                println("📊 Чат $chatId: $count сообщений")
            } catch (e: Exception) { }
        }.start()
    }

    // ===== ПРОВЕРКА ВСЕХ ЧАТОВ =====
    private fun startCheckingAllChats() {
        handler.post(object : Runnable {
            override fun run() {
                if (currentUser.isNotEmpty() && currentUser != "null" && currentUser != "undefined") {
                    checkAllChats()
                }
                handler.postDelayed(this, 5000)
            }
        })
    }

    private fun checkAllChats() {
        Thread {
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

                    val lastCount = chatMessageCounts[chatId] ?: 0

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

                        runOnUiThread {
                            showNotification(
                                chatName = chatName,
                                message = lastMessage,
                                sender = lastSender
                            )
                        }
                        chatMessageCounts[chatId] = count
                    }
                }
            } catch (e: Exception) { }
        }.start()
    }

    // ===== ВНЕДРЕНИЕ JAVASCRIPT =====
    private fun injectJavaScript() {
        val jsCode = """
            (function() {
                console.log('✅ Karasik Talk JS запущен');
                
                var login = localStorage.getItem('karasik_user_login') || '';
                if (login && login !== 'null' && login !== 'undefined') {
                    Android.setUser(login);
                    console.log('👤 Пользователь: ' + login);
                } else {
                    console.log('❌ Пользователь не найден');
                }
            })();
        """.trimIndent()

        webView.evaluateJavascript(jsCode, null)
    }

    // ===== УВЕДОМЛЕНИЯ =====
    private fun createNotificationChannel() {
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
        // Ставим offline при закрытии
        if (currentUser.isNotEmpty()) {
            Thread {
                try {
                    val url = URL("https://karasik-talk-default-rtdb.europe-west1.firebasedatabase.app/all/users/${currentUser}/online.json")
                    val conn = url.openConnection() as HttpURLConnection
                    conn.requestMethod = "PUT"
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.doOutput = true
                    val json = JSONObject().apply {
                        put("status", "offline")
                        put("lastSeen", System.currentTimeMillis())
                    }
                    conn.outputStream.write(json.toString().toByteArray())
                    conn.responseCode
                    conn.disconnect()
                } catch (e: Exception) { }
            }.start()
        }
    }

    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            moveTaskToBack(true)
        }
    }
}