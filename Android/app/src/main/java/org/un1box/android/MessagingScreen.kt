package org.un1box.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.jivesoftware.smack.AbstractXMPPConnection
import org.jivesoftware.smack.ConnectionConfiguration
import org.jivesoftware.smack.SmackException
import org.jivesoftware.smack.XMPPException
import org.jivesoftware.smack.android.AndroidSmackInitializer
import org.jivesoftware.smack.chat2.Chat
import org.jivesoftware.smack.chat2.ChatManager
import org.jivesoftware.smack.chat2.IncomingChatMessageListener
import org.jivesoftware.smack.packet.Message
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import org.jxmpp.jid.EntityBareJid
import org.jxmpp.jid.impl.JidCreate
import java.io.IOException

data class XmppChatMessage(val from: String, val body: String, val outgoing: Boolean)

class XmppSession(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var connection: AbstractXMPPConnection? = null
    private var chatManager: ChatManager? = null
    private var currentChat: Chat? = null
    private var currentPeer: String = ""

    val messages = mutableStateListOf<XmppChatMessage>()
    var status by mutableStateOf("disconnected")
    var error by mutableStateOf("")
    var connectedJid by mutableStateOf("")

    private val incomingListener = IncomingChatMessageListener { from, message, chat ->
        val body = message.body ?: return@IncomingChatMessageListener
        mainHandler.post {
            messages.add(XmppChatMessage(from.toString(), body, false))
            if (currentPeer.isEmpty()) currentPeer = from.toString()
        }
    }

    fun connect(jid: String, password: String, host: String, port: Int) {
        status = "connecting"; error = ""
        Thread {
            try {
                AndroidSmackInitializer.initialize(context)
                val parts = jid.trim().split("@")
                val username = parts.getOrElse(0) { "" }
                val domain = parts.getOrElse(1) { "" }
                val cfgBuilder = XMPPTCPConnectionConfiguration.builder()
                    .setXmppDomain(domain)
                    .setUsernameAndPassword(username, password)
                if (host.isNotBlank()) cfgBuilder.setHost(host)
                if (port > 0) cfgBuilder.setPort(port)
                cfgBuilder.setSecurityMode(ConnectionConfiguration.SecurityMode.required)
                val config = cfgBuilder.build()
                val conn = XMPPTCPConnection(config)
                conn.connect()
                conn.login()
                connection = conn
                val cm = ChatManager.getInstanceFor(conn)
                chatManager = cm
                cm.addIncomingListener(incomingListener)
                connectedJid = conn.user?.toString() ?: jid
                mainHandler.post { status = "connected" }
            } catch (e: Exception) {
                mainHandler.post { status = "disconnected"; error = e.message ?: "Connection failed" }
                runCatching { connection?.disconnect() }
                connection = null
            }
        }.start()
    }

    fun openChat(peer: String) {
        currentPeer = peer.trim()
        currentChat = null
    }

    fun send(peer: String, body: String) {
        val text = body.trim()
        if (text.isEmpty()) return
        val target = peer.trim().ifEmpty { currentPeer }
        if (target.isEmpty()) { error = "Enter a recipient JID first"; return }
        Thread {
            try {
                val conn = connection ?: throw IllegalStateException("Not connected")
                val cm = chatManager ?: ChatManager.getInstanceFor(conn)
                val jid = JidCreate.entityBareFrom(target) as EntityBareJid
                val chat = cm.chatWith(jid)
                chat.send(text)
                mainHandler.post { messages.add(XmppChatMessage(connectedJid, text, true)) }
            } catch (e: Exception) {
                mainHandler.post { error = e.message ?: "Send failed" }
            }
        }.start()
    }

    fun disconnect() {
        Thread {
            runCatching { connection?.disconnect() }
            connection = null; chatManager = null; currentChat = null
            mainHandler.post { status = "disconnected"; connectedJid = "" }
        }.start()
    }
}

@Composable
fun MessagingScreen(host: GuestHost) {
    val context = LocalContext.current
    val session = remember { XmppSession(context) }
    var jid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var hostName by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("5222") }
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
            Button(onClick = { session.connect(jid, password, hostName, port.toIntOrNull() ?: 5222) },
                enabled = session.status != "connecting") {
                Text(if (session.status == "connecting") "Connecting…" else "Connect")
            }
            if (session.error.isNotEmpty()) Text(session.error, color = MaterialTheme.colorScheme.error)
        } else {
            Text("Connected as ${session.connectedJid}", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(peer, { peer = it }, label = { Text("Recipient JID") }, modifier = Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
                items(session.messages) { m ->
                    val align = if (m.outgoing) Alignment.End else Alignment.Start
                    val bg = if (m.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                    Box(Modifier.fillMaxWidth().padding(vertical = 2.dp), contentAlignment = if (m.outgoing) Alignment.CenterEnd else Alignment.CenterStart) {
                        Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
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
