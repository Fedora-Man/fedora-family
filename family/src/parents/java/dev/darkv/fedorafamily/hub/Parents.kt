package dev.darkv.fedorafamily.hub

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.darkv.fedorafamily.manage.FamilySetup
import dev.darkv.fedorafamily.manage.ManagerApp
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.net.Conn
import dev.darkv.fedorafamily.net.HubClient
import dev.darkv.fedorafamily.net.cleanCode
import dev.darkv.fedorafamily.ui.Blue
import dev.darkv.fedorafamily.ui.Dim
import dev.darkv.fedorafamily.ui.FamilyTheme
import dev.darkv.fedorafamily.ui.HubAddress
import dev.darkv.fedorafamily.ui.Panel
import dev.darkv.fedorafamily.ui.Warn
import dev.darkv.fedorafamily.ui.connText

/**
 * Family Parents, for both parents. The first screen asks whether this phone starts a family, which makes it the admin,
 * or joins one with the admin's invite code, as the other parent.
 */
class MainActivity : ComponentActivity() {
    private var controller by mutableStateOf<HubController?>(null)

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { begin() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WhatsNew.check(this)
        if (savedInstanceState == null) newsAsked(intent)
        if (Roles.get(this) != null) open(askFirst = savedInstanceState == null)

        setContent {
            FamilyTheme(Blue) {
                val c = controller
                if (c == null) Welcome(onStart = { pick(HubRole.ADMIN) }, onJoin = { pick(HubRole.PARENT) })
                else if (c.admin) Admin(c, ::startOver) else Parent(c, ::startOver)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        newsAsked(intent)
    }

    /** Opened from the "Family Parents updated" notification: straight to What's new. */
    private fun newsAsked(intent: Intent?) {
        if (intent?.getBooleanExtra(WhatsNew.EXTRA, false) == true) WhatsNew.show.value = true
    }

    private fun pick(role: HubRole) {
        Roles.set(this, role)
        open(askFirst = true)
    }

    private fun open(askFirst: Boolean) {
        controller = HubController(applicationContext)
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (askFirst && wanted.isNotEmpty()) ask.launch(wanted.toTypedArray()) else begin()
    }

    private fun begin() {
        controller?.hub?.peer?.poke()
        HubService.start(this)
    }

    /**
     * Back to the first screen, before this phone is in a family. The hub of the wrong role is already running in this
     * process, so the app closes and opens fresh.
     */
    private fun startOver() {
        controller?.hub?.forget()
        Roles.set(this, null)
        stopService(android.content.Intent(this, HubService::class.java))
        // A screen in a process of its own ends this one and opens the app again, fresh.
        startActivity(android.content.Intent(this, Restart::class.java).putExtra("pid", Process.myPid()))
        finishAffinity()
    }

    override fun onResume() {
        super.onResume()
        controller?.let {
            it.hub.inFront = true
            if (it.family.value != null) { it.refreshLink(); UnifiedPush.again(this, it.hub) }
        }
    }

    override fun onPause() {
        controller?.hub?.inFront = false
        super.onPause()
    }
}

@Composable
private fun Admin(c: HubController, startOver: () -> Unit) {
    val family by c.family.collectAsStateWithLifecycle()
    val connected by c.hub.connected.collectAsStateWithLifecycle()
    val homeConn by c.homeConn.collectAsStateWithLifecycle()
    LaunchedEffect(connected, family?.parents, family?.home, homeConn) { c.refreshLink() }
    ManagerApp(c)
    if (family?.name.isNullOrEmpty())
        FamilySetup(family ?: Family(), "Start", null, onBack = startOver) { name, admin -> c.send(Mutation.RenameFamily(name, admin)) }
}

@Composable
private fun Parent(c: HubController, startOver: () -> Unit) {
    val client = c.hub.peer
    val config by client.config.collectAsStateWithLifecycle()
    val conn by client.conn.collectAsStateWithLifecycle()
    val family by c.family.collectAsStateWithLifecycle()
    val connected by c.hub.connected.collectAsStateWithLifecycle()
    val homeConn by c.homeConn.collectAsStateWithLifecycle()
    LaunchedEffect(connected, family?.admin, family?.home, conn, homeConn) {
        // Until the family has come from the admin's device, the screens show what the connection is doing.
        if (family == null) c.link.value = connText(conn).ifEmpty { "Getting the family from the admin's device…" }
        else c.refreshLink()
    }
    if (config.state == "joined") ManagerApp(c) else Join(client, conn, startOver)
}

@Composable
private fun Page(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) { content() }
        }
    }
}

@Composable
private fun Welcome(onStart: () -> Unit, onJoin: () -> Unit) = Page {
    Text("Family Parents", Modifier.padding(top = 24.dp), fontSize = 30.sp, fontWeight = FontWeight.Bold)
    Panel {
        Text("New to Family?", fontWeight = FontWeight.SemiBold)
        Button(onStart, Modifier.fillMaxWidth()) { Text("Start a new family") }
    }
    Panel {
        Text("The other parent", fontWeight = FontWeight.SemiBold)
        OutlinedButton(onJoin, Modifier.fillMaxWidth()) { Text("Join with an invite code") }
    }
}

@Composable
private fun Join(client: HubClient, conn: Conn, startOver: () -> Unit) {
    var name by remember { mutableStateOf(client.config.value.name) }
    var code by remember { mutableStateOf("") }
    BackHandler(onBack = startOver)
    Page {
        Text("Join your family", Modifier.padding(top = 24.dp), fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Dim("Type the invite code from the admin's phone.")
        Panel {
            OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true)
            OutlinedTextField(
                code, { code = cleanCode(it).take(8) }, Modifier.fillMaxWidth(), label = { Text("Invite code") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
            )
            Button({ client.useInvite(code, name.trim()) }, enabled = name.isNotBlank() && code.length == 8 && conn !is Conn.Searching) { Text("Join") }
            val text = connText(conn)
            if (text.isNotEmpty()) Text(text, color = if (conn is Conn.Failed) Warn else MaterialTheme.colorScheme.primary)
        }
        HubAddress(client)
        TextButton(startOver) { Text("Back: start a new family instead") }
    }
}

/** Runs in its own process: ends the app's process and opens the app again, so it starts with no hub running. */
class Restart : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pid = intent.getIntExtra("pid", 0)
        if (pid != 0 && pid != Process.myPid()) Process.killProcess(pid)
        packageManager.getLaunchIntentForPackage(packageName)?.let { startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        finish()
        Process.killProcess(Process.myPid())
    }
}
