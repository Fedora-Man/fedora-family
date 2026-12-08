package dev.darkv.fedorafamily.kid

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.darkv.fedorafamily.model.AppMode
import dev.darkv.fedorafamily.model.sharedApp
import dev.darkv.fedorafamily.model.ruleFor
import dev.darkv.fedorafamily.ui.Dim
import dev.darkv.fedorafamily.ui.FamilyTheme
import dev.darkv.fedorafamily.ui.Orange

/**
 * Sharing an app from Google Play (or a Play link from a browser) to Family Kids turns it into a request to a parent,
 * once the kid confirms, with an optional note.
 */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val engine = Engine.get(this)
        val shared = sharedApp(intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty(), intent?.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty())
        setContent {
            FamilyTheme(Orange) { KidDirection {
                val data by engine.data.collectAsStateWithLifecycle()
                val policy = data.policy
                var note by remember { mutableStateOf("") }
                var sent by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf("") }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.widthIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            val (id, shownLabel) = shared ?: ("" to "")
                            val installed = id.isNotEmpty() && try { packageManager.getPackageInfo(id, 0); true } catch (_: Exception) { false }
                            val label = if (installed) engine.device.label(id) else shownLabel
                            val allowed = installed && policy != null && policy.ruleFor(id).mode != AppMode.BLOCKED
                            // Installed by the kid and already waiting for a parent counts as asked.
                            val asked = policy?.wishes?.any { it.pkg == id } == true || (installed && engine.why(id) == AppWhy.WAITING)
                            when {
                                shared == null -> {
                                    Text("🤔", fontSize = 56.sp)
                                    Text(tx("That isn't an app from Google Play", "هذا ليس تطبيقًا من Google Play"), fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                                    Dim(tx("In Google Play, open the app's page, tap Share, and pick Family Kids.", "في Google Play، افتح صفحة التطبيق، واضغط مشاركة، واختر Family Kids."), align = TextAlign.Center)
                                }
                                policy == null -> {
                                    Text("🔌", fontSize = 56.sp)
                                    Text(tx("This device isn't set up with your family yet", "هذا الجهاز غير مرتبط بعائلتك بعد"), fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                                }
                                policy.guest -> {
                                    Text("👋", fontSize = 56.sp)
                                    Text(tx("Guests can't ask for apps", "لا يمكن للضيوف طلب التطبيقات"), fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                                }
                                allowed -> {
                                    Text("✅", fontSize = 56.sp)
                                    Text(tx("You can already use $label", "يمكنك استخدام $label بالفعل"), fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                                }
                                sent || asked -> {
                                    Text("👀", fontSize = 56.sp)
                                    Text(tx("You asked for $label", "طلبت $label"), fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                                    Dim(tx("Waiting for a parent. If they say yes, it installs by itself.", "ننتظر أحد الوالدين. إن وافق، يُثبَّت التطبيق وحده."), align = TextAlign.Center)
                                }
                                else -> {
                                    Text("🙋", fontSize = 56.sp)
                                    Text(tx("Ask a parent for $label?", "تطلب $label من والديك؟"), fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                                    OutlinedTextField(
                                        note, { note = it.take(80) }, Modifier.fillMaxWidth(),
                                        label = { Text(tx("Why you'd like it (you can leave this empty)", "لماذا تريده (يمكنك تركه فارغًا)")) },
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button({
                                            if (engine.askApp(label, id, note)) sent = true
                                            else error = tx("Your parents can't be reached right now. Try again in a bit.", "لا يمكن الوصول إلى والديك الآن. حاول بعد قليل.")
                                        }) { Text(tx("Ask a parent", "اطلب من والديك")) }
                                        OutlinedButton({ finish() }) { Text(tx("Cancel", "إلغاء")) }
                                    }
                                    if (error.isNotEmpty()) Dim(error, align = TextAlign.Center)
                                }
                            }
                            if (shared == null || policy == null || policy.guest || allowed || sent || asked) Button({ finish() }) { Text(tx("OK", "حسنًا")) }
                        }
                    }
                }
            } }
        }
    }
}
