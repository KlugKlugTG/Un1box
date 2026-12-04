package org.un1box.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.jivesoftware.smack.AbstractXMPPConnection
import org.jivesoftware.smack.ConnectionConfiguration
import org.jivesoftware.smack.ConnectionListener
import org.jivesoftware.smack.XMPPConnection
import org.jivesoftware.smack.android.AndroidSmackInitializer
import org.jivesoftware.smack.chat2.Chat
import org.jivesoftware.smack.chat2.ChatManager
import org.jivesoftware.smack.chat2.IncomingChatMessageListener
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import org.jivesoftware.smackx.iqregister.AccountManager
import org.jxmpp.jid.EntityBareJid
import org.jxmpp.jid.impl.JidCreate
import org.jxmpp.jid.parts.Localpart

data class XmppChatMessage(val from: String, val body: String, val outgoing: Boolean)

class XmppSession(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var connection: AbstractXMPPConnection? = null
    private var chatManager: ChatManager? = null

    // Saved for reconnect.
    private var savedJid: String = ""
    private var savedPassword: String = ""
    private var savedHost: String = ""
    private var savedPort: Int = 5222
    private var savedRegister: Boolean = false
    private var manualDisconnect: Boolean = false
    private var reconnectAttempts: Int = 0
    private val maxReconnectAttempts = 5

    val messages = mutableStateListOf<XmppChatMessage>()
    var status by mutableStateOf("disconnected") // disconnected|connecting|registering|connected|reconnecting
    var error by mutableStateOf("")
    var connectedJid by mutableStateOf("")

    private val incomingListener = IncomingChatMessageListener { from, message, _ ->
        val body = message.body ?: return@IncomingChatMessageListener
        mainHandler.post {
            messages.add(XmppChatMessage(from.toString(), body, false))
        }
    }

    private val connectionListener = object : ConnectionListener {
        override fun connected(connection: XMPPConnection) {}
        override fun authenticated(connection: XMPPConnection, resumed: Boolean) {}
        override fun connectionClosed() {
            mainHandler.post {
                if (!manualDisconnect && status == "connected") {
                    status = "reconnecting"
                    scheduleReconnect()
                } else if (manualDisconnect) {
                    status = "disconnected"
                }
            }
        }
        override fun connectionClosedOnError(e: Exception) {
            mainHandler.post {
                error = e.message ?: "Connection lost"
                if (!manualDisconnect) {
                    status = "reconnecting"
                    scheduleReconnect()
                }
            }
        }
    }

    fun connect(jid: String, password: String, host: String, port: Int, register: Boolean) {
        savedJid = jid.trim(); savedPassword = password; savedHost = host.trim()
        savedPort = if (port > 0) port else 5222; savedRegister = register
        manualDisconnect = false; reconnectAttempts = 0
        mainHandler.post { status = if (reconnectAttempts > 0) "reconnecting" else "connecting"; error = "" }
        doConnect(savedJid, savedPassword, savedHost, savedPort, savedRegister)
    }

    private fun doConnect(jid: String, password: String, host: String, port: Int, register: Boolean) {
        Thread {
            try {
                AndroidSmackInitializer.initialize(context)
                val parts = jid.split("@")
                val username = parts.getOrElse(0) { "" }
                val domain = parts.getOrElse(1) { "" }
                if (username.isEmpty() || domain.isEmpty()) throw IllegalArgumentException("JID must be user@server")
                val cfgBuilder = XMPPTCPConnectionConfiguration.builder()
                    .setXmppDomain(domain)
                    .setUsernameAndPassword(username, password)
                if (host.isNotBlank()) cfgBuilder.setHost(host)
                cfgBuilder.setPort(port)
                cfgBuilder.setSecurityMode(ConnectionConfiguration.SecurityMode.required)
                val config = cfgBuilder.build()
                val conn = XMPPTCPConnection(config)
                conn.addConnectionListener(connectionListener)
                conn.connect()
                if (register) {
                    mainHandler.post { status = "registering" }
                    val am = AccountManager.getInstance(conn)
                    // Do not allow account creation over a non-TLS connection.
                    try {
                        am.createAccount(Localpart.from(username), password)
                        savedRegister = false
                    } catch (e: Exception) {
                        // Account may already exist; proceed to login.
                        val msg = e.message ?: ""
                        if (!msg.contains("conflict", ignoreCase = true) && !msg.contains("exists", ignoreCase = true)) {
                            throw e
                        }
                    }
                }
                conn.login()
                connection = conn
                val cm = ChatManager.getInstanceFor(conn)
                chatManager = cm
                cm.addIncomingListener(incomingListener)
                connectedJid = conn.user?.toString() ?: jid
                reconnectAttempts = 0
                mainHandler.post { status = "connected"; error = "" }
            } catch (e: Exception) {
                mainHandler.post {
                    status = "disconnected"
                    error = friendlyError(e)
                }
                runCatching { connection?.disconnect() }
                connection = null
                chatManager = null
            }
        }.start()
    }

    private fun scheduleReconnect() {
        if (reconnectAttempts >= maxReconnectAttempts) {
            status = "disconnected"
            error = "Reconnect failed after $maxReconnectAttempts attempts"
            return
        }
        reconnectAttempts++
        val delayMs = (1000L * (1 shl (reconnectAttempts - 1).coerceAtMost(4))).coerceAtMost(16000L)
        mainHandler.postDelayed({
            if (!manualDisconnect && status == "reconnecting") {
                doConnect(savedJid, savedPassword, savedHost, savedPort, savedRegister)
            }
        }, delayMs)
    }

    private fun friendlyError(e: Exception): String {
        val m = e.message ?: e.javaClass.simpleName
        return when {
            m.contains("auth", ignoreCase = true) || m.contains("not-authorized", ignoreCase = true) ->
                "Login failed: check JID and password ($m)"
            m.contains("host", ignoreCase = true) || m.contains("unknown host", ignoreCase = true) ->
                "Cannot reach server: $m"
            m.contains("certificate", ignoreCase = true) || m.contains("TLS", ignoreCase = true) ->
                "TLS/certificate error: $m"
            else -> m
        }
    }

    fun send(peer: String, body: String) {
        val text = body.trim()
        if (text.isEmpty()) return
        val target = peer.trim()
        if (target.isEmpty()) { error = "Enter a recipient JID first"; return }
        if (status != "connected") { error = "Not connected"; return }
        Thread {
            try {
                val conn = connection ?: throw IllegalStateException("Not connected")
                val cm = chatManager ?: ChatManager.getInstanceFor(conn)
                val jid = JidCreate.entityBareFrom(target) as EntityBareJid
                val chat = cm.chatWith(jid)
                chat.send(text)
                mainHandler.post { messages.add(XmppChatMessage(connectedJid, text, true)) }
            } catch (e: Exception) {
                mainHandler.post { error = "Send failed: ${e.message ?: e.javaClass.simpleName}" }
            }
        }.start()
    }

    fun disconnect() {
        manualDisconnect = true
        Thread {
            runCatching { connection?.disconnect() }
            connection = null; chatManager = null
            mainHandler.post { status = "disconnected"; connectedJid = ""; error = "" }
        }.start()
    }
}

@Composable
fun MessagingScreen(host: GuestHost) {
    val context = LocalContext.current
    val session = remember { XmppSession(context) }
    DisposableEffect(Unit) { onDispose { session.disconnect() } }
    var jid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var hostName by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("5222") }
    var register by remember { mutableStateOf(false) }
    var peer by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Messaging (XMPP)", style = MaterialTheme.typography.titleLarge)
        if (session.status != "connected") {
            OutlinedTextField(jid, { jid = it }, label = { Text("JID (user@server)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Password") },
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(hostName, { hostName = it }, label = { Text("Host (optional)") }, modifier = Modifier.weight(1f))
                OutlinedTextField(port, { port = it }, label = { Text("Port") }, modifier = Modifier.weight(0.5f))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = register, onCheckedChange = { register = it })
                Text("Register new account")
            }
            Button(
                onClick = { session.connect(jid, password, hostName, port.toIntOrNull() ?: 5222, register) },
                enabled = session.status !in listOf("connecting", "registering", "reconnecting")
            ) {
                Text(when (session.status) {
                    "connecting" -> "Connecting…"
                    "registering" -> "Registering…"
                    "reconnecting" -> "Reconnecting…"
                    else -> if (register) "Register & connect" else "Connect"
                })
            }
            if (session.error.isNotEmpty()) Text(session.error, color = MaterialTheme.colorScheme.error)
        } else {
            Text("Connected as ${session.connectedJid}", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(peer, { peer = it }, label = { Text("Recipient JID") }, modifier = Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
                items(session.messages) { m ->
                    Box(Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        contentAlignment = if (m.outgoing) Alignment.CenterEnd else Alignment.CenterStart) {
                        Surface(color = if (m.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(8.dp)) {
                            Text("${m.from}: ${m.body}", Modifier.padding(8.dp))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(input, { input = it }, label = { Text("Message") }, modifier = Modifier.weight(1f))
                IconButton(onClick = { session.send(peer, input); input = "" }) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
            TextButton(onClick = { session.disconnect() }) { Text("Disconnect") }
            if (session.error.isNotEmpty()) Text(session.error, color = MaterialTheme.colorScheme.error)
        }
    }
}
