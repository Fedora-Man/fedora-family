package dev.darkv.fedorafamily.ui

import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import dev.darkv.fedorafamily.net.Conn
import dev.darkv.fedorafamily.net.HubClient

fun connText(c: Conn, hub: String = "the admin's device") = when (c) {
    is Conn.Idle -> ""
    is Conn.Searching -> c.note.ifEmpty { "Looking for $hub…" }
    is Conn.Online -> if (c.via == "Internet") "Connected over the internet" else "Connected over ${c.via}"
    is Conn.Waiting -> "Waiting for approval"
    is Conn.Failed -> c.text
}

/** For networks where the hub isn't found by itself: its address, typed in by hand. */
@Composable
fun HubAddress(client: HubClient) {
    var shown by remember { mutableStateOf(client.config.value.host.isNotEmpty()) }
    var host by remember { mutableStateOf(client.config.value.host) }
    if (!shown) TextButton({ shown = true }) { Text("Can't find it? Type the hub's address") }
    else {
        OutlinedTextField(
            host, { v -> host = v.trim(); client.update { it.copy(host = host) }; client.poke() }, Modifier.fillMaxWidth(),
            label = { Text("Hub address, as shown in Family Parents") }, singleLine = true,
        )
        Dim("Both devices must be on the same Wi-Fi. For Bluetooth, pair this device with a parent's device in the system settings first.")
    }
}
