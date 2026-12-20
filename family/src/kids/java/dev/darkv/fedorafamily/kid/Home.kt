package dev.darkv.fedorafamily.kid

import androidx.activity.result.contract.ActivityResultContracts
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import dev.darkv.fedorafamily.net.ICON_MAX
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.darkv.fedorafamily.model.dayUsed
import dev.darkv.fedorafamily.model.ActiveRoutine
import dev.darkv.fedorafamily.model.kidDay
import dev.darkv.fedorafamily.model.AppGroup
import dev.darkv.fedorafamily.model.AppInfo
import dev.darkv.fedorafamily.model.AppMode
import dev.darkv.fedorafamily.model.KidPolicy
import dev.darkv.fedorafamily.model.KidStyle
import dev.darkv.fedorafamily.model.Verdict
import dev.darkv.fedorafamily.model.dayIndex
import dev.darkv.fedorafamily.model.Reason
import dev.darkv.fedorafamily.model.ruleFor
import dev.darkv.fedorafamily.ui.FamilyTheme
import dev.darkv.fedorafamily.ui.duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The kid's buddy or photo, color and world on the home screen, and a picture of their own behind the apps. It is the kid's own choice, made on the device; the parents'
 * app shows it too.
 */
internal class Look(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("look", Context.MODE_PRIVATE)
    private val file = java.io.File(ctx.filesDir, "photo.jpg")
    /** The kid's own photo, in place of the buddy. */
    var photo by mutableStateOf(load())
        private set
    var buddy by mutableIntStateOf(prefs.getInt("buddy", 0).coerceIn(BUDDIES.indices))
        private set
    var color by mutableIntStateOf(prefs.getInt("color", 0).coerceIn(COLORS.indices))
        private set
    var world by mutableIntStateOf(prefs.getInt("world", 0).coerceIn(World.entries.indices))
        private set
    private val backgroundFile = java.io.File(ctx.filesDir, "background.jpg")
    /** A picture the kid picked to show behind their apps, in place of the world's sky. It stays on the device. */
    var background by mutableStateOf(loadBackground())
        private set

    /** Uses [jpeg] as the picture behind the apps, or the world's own sky again when null. */
    fun setBackground(jpeg: ByteArray?) {
        if (jpeg == null) backgroundFile.delete() else backgroundFile.writeBytes(jpeg)
        background = loadBackground()
    }

    private fun loadBackground(): ImageBitmap? = try {
        if (backgroundFile.exists()) BitmapFactory.decodeFile(backgroundFile.path)?.asImageBitmap() else null
    } catch (_: Exception) { null }
    var chosen by mutableStateOf(prefs.getBoolean("chosen", false))
        private set

    fun set(buddy: Int, color: Int, world: Int = this.world) {
        this.buddy = buddy; this.color = color; this.world = world; chosen = true
        prefs.edit().putInt("buddy", buddy).putInt("color", color).putInt("world", world).putBoolean("chosen", true).apply()
        Engine.get(ctx).sendPicture()
    }

    /** Uses [jpeg] as the kid's photo, or the buddy again when null. */
    fun setPhoto(jpeg: ByteArray?) {
        if (jpeg == null) file.delete() else file.writeBytes(jpeg)
        photo = load()
        Engine.get(ctx).sendPicture()
    }

    private fun load(): ImageBitmap? = try {
        if (file.exists()) BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null
    } catch (_: Exception) { null }

    companion object {
        val BUDDIES = listOf("🦊", "🐼", "🦁", "🐸", "🐙", "🦄", "🐯", "🐨", "🐰", "🐧", "🦖", "🐳", "🤖", "👽", "🐶", "🐱")
        val COLORS = listOf(
            Color(0xFFE0703A), Color(0xFF3C8DDE), Color(0xFF2EA37A), Color(0xFF9B5DE5),
            Color(0xFFE5487D), Color(0xFFE8A317), Color(0xFF14A3A3), Color(0xFF5B6CF0),
        )

        /** What the parents' app shows: the photo, or "buddy:" with the emoji and color. See [KID_PICTURE_SELF]. */
        fun picture(ctx: Context): String {
            val file = java.io.File(ctx.filesDir, "photo.jpg")
            if (file.exists()) return dev.darkv.fedorafamily.net.b64(file.readBytes())
            val p = ctx.getSharedPreferences("look", Context.MODE_PRIVATE)
            val buddy = BUDDIES[p.getInt("buddy", 0).coerceIn(BUDDIES.indices)]
            val color = COLORS[p.getInt("color", 0).coerceIn(COLORS.indices)].toArgb().toLong() and 0xFFFFFFFFL
            return "buddy:$buddy:${color.toString(16)}"
        }

        /**
         * A photo from the device made small enough to travel with the app icons: cut to a square around its middle,
         * turned the right way up, and saved as a JPEG of at most [ICON_MAX] once in base64.
         */
        fun shrink(ctx: Context, uri: android.net.Uri): ByteArray? = try {
            val src = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) } ?: throw IllegalStateException()
            val turn = turn(ctx, uri)
            val side = minOf(src.width, src.height)
            val m = android.graphics.Matrix().apply { if (turn != 0) postRotate(turn.toFloat()) }
            val square = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side, m, true)
            var out: ByteArray? = null
            loop@ for (size in listOf(256, 192, 144)) {
                val small = Bitmap.createScaledBitmap(square, size, size, true)
                for (q in listOf(85, 70, 55)) {
                    val bytes = java.io.ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
                    if ((bytes.size + 2) / 3 * 4 <= ICON_MAX) { out = bytes; break@loop }
                }
            }
            out
        } catch (_: Exception) { null }

        /** How far a photo must be turned to stand the right way up, from what the camera wrote in it. */
        private fun turn(ctx: Context, uri: android.net.Uri) = try {
            ctx.contentResolver.openInputStream(uri)!!.use {
                when (android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }
        } catch (_: Exception) { 0 }

        /**
         * A picture from the device made the size of a screen for behind the apps: at most [BACKGROUND_MAX] pixels on
         * its long side, turned the right way up, as a JPEG. Read at a reduced size first, so a camera photo doesn't
         * fill the memory.
         */
        fun shrinkBackground(ctx: Context, uri: android.net.Uri): ByteArray? = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= BACKGROUND_MAX) sample *= 2
            val src = ctx.contentResolver.openInputStream(uri)!!.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: throw IllegalStateException()
            val scale = minOf(1f, BACKGROUND_MAX.toFloat() / maxOf(src.width, src.height))
            val m = android.graphics.Matrix().apply { postScale(scale, scale); turn(ctx, uri).let { if (it != 0) postRotate(it.toFloat()) } }
            val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            java.io.ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        } catch (_: Exception) { null }

        const val BACKGROUND_MAX = 1600
    }
}

/** Soft colors for the tiles, picked per app so an app keeps its color. */
private val TILE_COLORS = listOf(
    Color(0xFFFFE3D3), Color(0xFFD6ECFF), Color(0xFFD7F5E6), Color(0xFFEBDDFF),
    Color(0xFFFFDDE8), Color(0xFFFFF0C7), Color(0xFFD2F4F2), Color(0xFFE0E4FF),
)

/**
 * The world around the kid's apps, picked by the kid with their buddy: the background, the tiles' colors and a few
 * faint pictures behind the apps. [dark] is null to follow the device, as Plain does. Kept by place, so add new ones
 * at the end.
 */
internal enum class World(
    val en: String, val ar: String, val emoji: String, val dark: Boolean?,
    val sky: List<Color>?, val tiles: List<Color>, val tileText: Color, val decor: List<String>,
) {
    PLAIN("Plain", "عادي", "🏠", null, null, TILE_COLORS, Color(0xFF1F2430), emptyList()),
    PASTEL(
        "Pastel", "باستيل", "🌸", false, listOf(Color(0xFFFBE4F0), Color(0xFFE4EEFC)),
        listOf(Color(0xFFFFD9E8), Color(0xFFD9ECFF), Color(0xFFE2F7DA), Color(0xFFFFF1C9), Color(0xFFE9DFFF), Color(0xFFD6F5F0)),
        Color(0xFF1F2430), listOf("☁️", "🌸", "🦋", "🫧", "🌷", "☁️"),
    ),
    SPACE(
        "Space", "الفضاء", "🚀", true, listOf(Color(0xFF0B1030), Color(0xFF231A55)),
        listOf(Color(0xFF2B3A7A), Color(0xFF4A2F7A), Color(0xFF1E5A6E), Color(0xFF6B2D5C), Color(0xFF33407F), Color(0xFF2F5E8C)),
        Color.White, listOf("⭐", "🪐", "🌙", "✨", "☄️", "⭐"),
    ),
    JUNGLE(
        "Jungle", "الغابة", "🌴", false, listOf(Color(0xFFD5F0C8), Color(0xFFF4F0D4)),
        listOf(Color(0xFFC6EBBC), Color(0xFFE6F2B6), Color(0xFFFFE2AE), Color(0xFFCBEBD8), Color(0xFFF0DCB6), Color(0xFFD4F0C6)),
        Color(0xFF1F2A1C), listOf("🌿", "🦜", "🍃", "🐒", "🌴", "🍃"),
    ),
    CANDY(
        "Candy", "الحلوى", "🍭", false, listOf(Color(0xFFFFDDEE), Color(0xFFFFF3D2)),
        listOf(Color(0xFFFFC8E0), Color(0xFFFFE3A8), Color(0xFFD9CCFF), Color(0xFFBFF0E0), Color(0xFFFFD2C2), Color(0xFFC9E8FF)),
        Color(0xFF2A1F2A), listOf("🍭", "🍬", "🧁", "🍩", "🍓", "🍬"),
    ),
}

/** Where a world's pictures sit behind the apps: across and down the screen from -1 to 1, size and tilt. */
private val DECOR_SPOTS = listOf(
    Triple(-0.85f, 0.05f, 64), Triple(0.9f, -0.3f, 80), Triple(-0.7f, 0.45f, 56),
    Triple(0.75f, 0.6f, 72), Triple(-0.3f, 0.9f, 88), Triple(0.3f, 0.2f, 48),
)

/** A world's faint pictures, fixed behind the apps while they scroll. */
@Composable
private fun Decor(world: World) {
    if (world.decor.isEmpty()) return
    Box(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        world.decor.zip(DECOR_SPOTS).forEachIndexed { i, (e, spot) ->
            Text(
                e, Modifier.align(androidx.compose.ui.BiasAlignment(spot.first, spot.second))
                    .rotate(if (i % 2 == 0) -14f else 12f).alpha(if (world.dark == true) 0.35f else 0.2f),
                fontSize = spot.third.sp,
            )
        }
    }
}

/**
 * The kid's home screen: their buddy and a hello, how much time is left, and the apps open to them sorted into
 * Play, Learn, Watch and Create. Blocked apps aren't shown.
 */
class HomeActivity : ComponentActivity() {
    private val icons = HashMap<String, ImageBitmap?>()
    private lateinit var pickPhoto: androidx.activity.result.ActivityResultLauncher<androidx.activity.result.PickVisualMediaRequest>
    private lateinit var pickBackground: androidx.activity.result.ActivityResultLauncher<androidx.activity.result.PickVisualMediaRequest>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        KidService.start(this)
        val engine = Engine.get(this)
        val look = Look(this)
        pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) Thread {
                val jpeg = Look.shrink(this, uri)
                runOnUiThread { if (jpeg != null) look.setPhoto(jpeg) }
            }.start()
        }
        pickBackground = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) Thread {
                val jpeg = Look.shrinkBackground(this, uri)
                runOnUiThread { if (jpeg != null) look.setBackground(jpeg) }
            }.start()
        }
        setContent {
            val accent = Look.COLORS[look.color]
            val world = World.entries[look.world]
            val dark = world.dark ?: isSystemInDarkTheme()
            androidx.compose.runtime.SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
                }
            }
            FamilyTheme(accent, dark) {
                val bg = MaterialTheme.colorScheme.background
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(world.sky?.let { listOf(lerp(it[0], accent, 0.12f), it[1]) } ?: listOf(lerp(bg, accent, 0.22f), bg, bg)),
                    ),
                ) {
                    val picture = look.background
                    if (picture != null) {
                        Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        // A veil in the world's background color, thickest behind the greeting, so the words stay easy to read.
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(bg.copy(alpha = 0.8f), bg.copy(alpha = 0.45f), bg.copy(alpha = 0.3f)))))
                    } else Decor(world)
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                        Box(Modifier.safeDrawingPadding()) { KidDirection { Home(engine, look) } }
                    }
                }
            }
        }
    }

    @Composable
    private fun Home(engine: Engine, look: Look) {
        BackHandler {}
        val blocked by engine.blockedNow.collectAsStateWithLifecycle()
        val v by engine.verdict.collectAsStateWithLifecycle()
        val data by engine.data.collectAsStateWithLifecycle()
        val learnLeft by engine.learnLeft.collectAsStateWithLifecycle()
        val on by engine.routine.collectAsStateWithLifecycle()
        val answer by engine.answer.collectAsStateWithLifecycle()
        var check by remember { mutableIntStateOf(0) }
        var picking by remember { mutableStateOf(false) }
        var earning by remember { mutableStateOf(false) }
        LifecycleResumeEffect(Unit) { check++; onPauseOrDispose {} }
        // Once a minute, for the time left on the tiles and the countdown to opening again.
        val minute by produceState(0) { while (true) { kotlinx.coroutines.delay(30_000); value++ } }
        val apps by produceState(emptyList<AppInfo>(), check, data.day.day) {
            value = withContext(Dispatchers.Default) { engine.device.apps().sortedBy { it.label.lowercase() } }
        }
        val policy = data.policy
        val joined = policy != null
        val little = policy?.style == KidStyle.LITTLE
        val open = apps.filter { it.pkg !in blocked }
        // Allowed apps that can't be opened just now: their time is used up, or they wait for learning first.
        val waiting = if (v.locked || policy == null) emptyList() else apps.filter {
            // By the rules as they are now: an app a routine doesn't allow isn't "done for today".
            it.pkg in blocked && it.pkg !in data.held && (engine.current ?: policy).ruleFor(it.pkg).mode == AppMode.ALLOWED
        }
        val (afterLearning, resting) = waiting.partition { engine.why(it.pkg) == AppWhy.LEARN_FIRST }
        fun groupOf(a: AppInfo) = policy?.let { engine.groupOf(it, a.pkg) } ?: a.group ?: AppGroup.PLAY
        val shelves = AppGroup.entries.filter { g -> open.any { groupOf(it) == g } }
        var tab by rememberSaveable { mutableStateOf<AppGroup?>(null) }
        val shown = tab?.takeIf { it in shelves }
        val visible = if (shown == null) open else open.filter { groupOf(it) == shown }
        val recent = answer?.takeIf { KidClock.now() - it.at < 15 * 60_000L }

        LazyVerticalGrid(
            GridCells.Adaptive(if (little) 150.dp else 116.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Header(look, engine.current ?: policy, on, v, engine.current?.let { dayUsed(it, data.day) } ?: data.day.usedSec, mood(v, recent, if (policy?.guest == true) 0 else data.streak), little) { picking = true }
                    if (recent != null) Banner("💬", recent.text) { engine.answer.value = null }
                    if (v.locked) Resting(v.reason, v.unlockAt, minute)
                    else if (learnLeft > 0) Banner("📚", tx("Learn ${kidDuration(learnLeft)} more to open Play and Watch", "تعلّم ${kidDuration(learnLeft)} أخرى لتفتح اللعب والمشاهدة"))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Pill("⏳", if (!joined) "Family Kids" else if (little) "" else tx("My time", "وقتي")) {
                            startActivity(Intent(this@HomeActivity, MainActivity::class.java))
                        }
                        if (policy != null && policy.chores.isNotEmpty()) Pill("⭐", if (little) "" else tx("Earn time", "اربح وقتًا")) { earning = true }
                        if (data.streak >= 2 && policy?.guest != true) Text("🔥 ${data.streak}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                    if (shelves.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tab("⭐", if (little) "" else tx("All", "الكل"), shown == null) { tab = null }
                        shelves.forEach { g -> Tab(g.emoji, if (little) "" else shelfName(g), shown == g) { tab = g } }
                    }
                }
            }
            if (open.isEmpty() && joined && !v.locked && afterLearning.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(vertical = 30.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("🧸", fontSize = 56.sp)
                    Text(tx("No apps yet", "لا توجد تطبيقات بعد"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(tx("Ask a parent to add some.", "اطلب من أحد والديك إضافة بعضها."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!joined) item(span = { GridItemSpan(maxLineSpan) }) {
                Text("This device hasn't joined a family yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(visible, key = { it.pkg }) { a ->
                val left = remember(minute, data.day.appSec[a.pkg]) { engine.appLeft(a.pkg) }
                val world = World.entries[look.world]
                Tile(a.label, icon(a.pkg), world.tiles[(a.pkg.hashCode() and 0x7fffffff) % world.tiles.size], little, world.tileText, left = left) {
                    engine.device.launchIntent(a.pkg)?.let {
                        try { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
                    }
                }
            }
            if (afterLearning.isNotEmpty() && shown == null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(tx("📚 Open after learning", "📚 تفتح بعد التعلّم"), Modifier.padding(top = 8.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                items(afterLearning, key = { "learn." + it.pkg }) { a ->
                    Tile(a.label, icon(a.pkg), MaterialTheme.colorScheme.surfaceContainerHigh, little, MaterialTheme.colorScheme.onSurface, asleep = "📚") {}
                }
            }
            if (resting.isNotEmpty() && shown == null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(tx("💤 Done for today", "💤 انتهى لليوم"), Modifier.padding(top = 8.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
                items(resting, key = { "rest." + it.pkg }) { a ->
                    Tile(a.label, icon(a.pkg), MaterialTheme.colorScheme.surfaceContainerHigh, little, MaterialTheme.colorScheme.onSurface, asleep = "💤") {}
                }
            }
        }
        if (picking) BuddyPicker(look) { picking = false }
        if (earning && policy != null) EarnSheet(engine, policy) { earning = false }
        if (!look.chosen && joined && !picking && policy?.guest != true) LaunchOnce { picking = true }
    }

    private fun shelfName(g: AppGroup) = when (g) {
        AppGroup.PLAY -> tx("Play", "لعب")
        AppGroup.LEARN -> tx("Learn", "تعلّم")
        AppGroup.WATCH -> tx("Watch", "مشاهدة")
        AppGroup.CREATE -> tx("Create", "إبداع")
    }

    /** The buddy's face right now: sleepy at bedtime, excited about a yes, cool on a streak, surprised near the end. */
    private fun mood(v: Verdict, answer: Answer?, streak: Int) = when {
        v.reason == Reason.SCHEDULE -> "😴"
        v.locked -> "😌"
        answer != null && (answer.text.startsWith("🎉") || answer.text.startsWith("⭐")) -> "🎉"
        v.leftSec in 0..600 -> "😮"
        streak >= 3 -> "😎"
        else -> "😊"
    }

    @Composable
    private fun LaunchOnce(block: () -> Unit) {
        androidx.compose.runtime.LaunchedEffect(Unit) { block() }
    }

    @Composable
    private fun Header(look: Look, policy: KidPolicy?, on: ActiveRoutine?, v: Verdict, usedSec: Int, mood: String, little: Boolean, onBuddy: () -> Unit) {
        // A guest gets a wave instead of the kid's buddy or photo, and can't change the kid's.
        val guest = policy?.guest == true
        val accent = if (guest) Look.COLORS[2] else Look.COLORS[look.color]
        val name = if (guest) tx("guest", "ضيفنا") else policy?.name
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box {
                Surface(
                    Modifier.size(84.dp).clip(CircleShape).clickable(enabled = !guest, onClick = onBuddy), shape = CircleShape,
                    color = accent.copy(alpha = 0.25f), border = androidx.compose.foundation.BorderStroke(3.dp, accent),
                ) {
                    val photo = look.photo
                    if (guest) Box(contentAlignment = Alignment.Center) { Text("👋", fontSize = 46.sp) }
                    else if (photo != null) Image(photo, null, Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
                    else Box(contentAlignment = Alignment.Center) { dev.darkv.fedorafamily.ui.Buddy(Look.BUDDIES[look.buddy], 54) }
                }
                if (policy != null) Text(mood, Modifier.align(Alignment.BottomEnd), fontSize = 26.sp)
            }
            Column(Modifier.weight(1f)) {
                val hour = KidClock.time().hour
                val hello = when (hour) {
                    in 5..11 -> tx("Good morning", "صباح الخير")
                    in 12..16 -> tx("Good afternoon", "مساء الخير")
                    in 17..21 -> tx("Good evening", "مساء الخير")
                    else -> tx("Hi", "مرحبًا")
                }
                Text(if (name != null) "$hello${tx(",", "،")} $name!" else tx("Hi there!", "مرحبًا!"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 34.sp)
                if (!v.locked && !little) {
                    Text(
                        if (v.leftSec >= 0) tx("${kidDuration(v.leftSec)} of play left today", "باقي ${kidDuration(v.leftSec)} من اللعب اليوم") else tx("Have fun!", "استمتع!"),
                        fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (policy != null) nextText(policy)?.let { Text(it, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                routineText(on)?.let { Text(it, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
            if (!v.locked && v.leftSec >= 0) TimeBubble(v.leftSec, usedSec, accent, if (little) 100 else 78)
        }
    }

    /** When today's hours end, so the end of the day isn't a surprise. */
    private fun nextText(policy: KidPolicy): String? {
        val rule = policy.days.getOrNull(dayIndex(kidDay(policy.days, KidClock.now()).date)) ?: return null
        // Open until midnight says nothing new; past midnight it does.
        if (rule.close == 24 * 60) return null
        val t = LocalTime.of(rule.close / 60 % 24, rule.close % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
        return tx("Open until $t", "مفتوح حتى $t")
    }

    /** How much of today's time is left, as a ring that empties: a sun while there's plenty, a sunset near the end. */
    @Composable
    private fun TimeBubble(leftSec: Int, usedSec: Int, accent: Color, size: Int) {
        val total = (leftSec + usedSec).coerceAtLeast(1)
        val part by animateFloatAsState(leftSec.toFloat() / total, label = "time")
        Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                { part }, Modifier.fillMaxSize(), color = if (leftSec < 10 * 60) Color(0xFFE8A317) else accent,
                strokeWidth = 8.dp, trackColor = accent.copy(alpha = 0.15f),
            )
            Text(if (leftSec < 10 * 60) "🌇" else "☀️", fontSize = (size * 0.38f).sp)
        }
    }

    /** What the kid sees instead of "locked": a friendly note, and a countdown to when it opens again. */
    @Composable
    private fun Resting(reason: Reason, unlockAt: Long?, tick: Int) {
        val (emoji, title) = when (reason) {
            Reason.PARENT -> "⏸️" to tx("A parent paused this device", "أوقف أحد الوالدين هذا الجهاز")
            Reason.LIMIT -> "🌙" to tx("That's all the screen time for today", "انتهى وقت الشاشة لهذا اليوم")
            Reason.SCHEDULE -> "😴" to tx("Screen time is closed for now", "وقت الشاشة مغلق الآن")
            Reason.BREAK -> "☕" to tx("Break time! Stretch, play, have a drink", "وقت الاستراحة! تحرّك والعب واشرب ماءً")
            Reason.OFFLINE -> "📶" to tx("Connect to your home Wi-Fi to keep going", "اتصل بواي فاي البيت لتكمل")
            else -> "🌈" to tx("No screen time today", "لا وقت شاشة اليوم")
        }
        val back = unlockAt?.let { backText(it, tick) }
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.fillMaxWidth().padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(emoji, fontSize = 52.sp)
                Column(Modifier.padding(start = 18.dp)) {
                    Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(back ?: tx("Go play outside, read a book, or ask a parent for more time.", "العب في الخارج أو اقرأ كتابًا أو اطلب وقتًا إضافيًا."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    /** A note from the family app: a parent's answer, or what is still to do. */
    @Composable
    private fun Banner(emoji: String, text: String, onClose: (() -> Unit)? = null) {
        Surface(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).clickable(enabled = onClose != null) { onClose?.invoke() },
            shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(emoji, fontSize = 28.sp)
                Text(text, Modifier.padding(start = 12.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }

    @Composable
    private fun Pill(emoji: String, text: String, onClick: () -> Unit) {
        Surface(
            Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick), shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(emoji, fontSize = 20.sp)
                if (text.isNotEmpty()) Text(text, Modifier.padding(start = 8.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }

    @Composable
    private fun Tab(emoji: String, text: String, on: Boolean, onClick: () -> Unit) {
        val c = MaterialTheme.colorScheme
        Surface(
            Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick), shape = RoundedCornerShape(18.dp),
            color = if (on) c.primary else c.surfaceContainer,
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(emoji, fontSize = if (text.isEmpty()) 34.sp else 26.sp)
                if (text.isNotEmpty()) Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (on) c.onPrimary else c.onSurface)
            }
        }
    }

    /** An app. [asleep] is the badge of an app that can't be opened now; [left] its own minutes left today, or -1. */
    @Composable
    private fun Tile(label: String, icon: ImageBitmap?, color: Color, little: Boolean, text: Color, asleep: String? = null, left: Int = -1, onClick: () -> Unit) {
        val press = remember { MutableInteractionSource() }
        val pressed by press.collectIsPressedAsState()
        val size by animateFloatAsState(if (pressed) 0.92f else 1f, label = "press")
        val dim = asleep != null
        Box {
            Column(
                Modifier.fillMaxWidth().scale(size).clip(RoundedCornerShape(28.dp)).background(color)
                    .clickable(press, null, enabled = !dim, onClick = onClick).padding(vertical = 16.dp, horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(if (little) 96.dp else 68.dp), contentAlignment = Alignment.Center) {
                    if (icon != null) Image(
                        icon, label, Modifier.fillMaxSize().alpha(if (dim) 0.4f else 1f),
                        colorFilter = if (dim) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null,
                    )
                    if (asleep != null) Text(asleep, Modifier.align(Alignment.TopEnd), fontSize = 20.sp)
                }
                if (!little) Text(
                    label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, color = text.copy(alpha = if (dim) 0.5f else 1f),
                )
            }
            // Its own time left, amber near the end.
            if (left >= 0 && !dim) Surface(
                Modifier.align(Alignment.TopEnd).padding(6.dp), shape = RoundedCornerShape(50),
                color = if (left <= 5 * 60) Color(0xFFE8A317) else Color(0xFF1F2430).copy(alpha = 0.75f),
            ) {
                Text(kidDuration(left), Modifier.padding(horizontal = 8.dp, vertical = 2.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }

    /** Tasks to earn time: the kid says they did one, and a parent says yes on their device. */
    @Composable
    private fun EarnSheet(engine: Engine, policy: KidPolicy, onClose: () -> Unit) = KidDirection {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text(tx("⭐ Earn time", "⭐ اربح وقتًا"), fontWeight = FontWeight.Bold) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { EarnList(engine, policy) } },
            confirmButton = { TextButton(onClose) { Text(tx("Done", "تم")) } },
        )
    }

    @Composable
    private fun BuddyPicker(look: Look, onDone: () -> Unit) {
        var buddy by remember { mutableIntStateOf(look.buddy) }
        var color by remember { mutableIntStateOf(look.color) }
        var world by remember { mutableIntStateOf(look.world) }
        AlertDialog(
            onDismissRequest = { look.set(buddy, color, world); onDone() },
            title = { Text(tx("Pick your buddy", "اختر رفيقك"), fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Look.BUDDIES.forEachIndexed { i, b ->
                            Box(
                                Modifier.size(56.dp).clip(CircleShape)
                                    .background(if (i == buddy) Look.COLORS[color].copy(alpha = 0.3f) else Color.Transparent)
                                    .border(if (i == buddy) 3.dp else 0.dp, if (i == buddy) Look.COLORS[color] else Color.Transparent, CircleShape)
                                    .clickable { buddy = i; if (look.photo != null) look.setPhoto(null) },
                                contentAlignment = Alignment.Center,
                            ) { dev.darkv.fedorafamily.ui.Buddy(b, 38) }
                        }
                    }
                    val photo = look.photo
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (photo != null) Image(
                            photo, null,
                            Modifier.size(56.dp).clip(CircleShape).border(3.dp, Look.COLORS[color], CircleShape),
                            contentScale = ContentScale.Crop,
                        )
                        androidx.compose.material3.OutlinedButton({
                            pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }) { Text(if (photo == null) tx("📷 Use my photo", "📷 استخدم صورتي") else tx("📷 Change photo", "📷 غيّر الصورة")) }
                        if (photo != null) TextButton({ look.setPhoto(null) }) { Text(tx("Use a buddy", "استخدم رفيقًا")) }
                    }
                    if (photo != null) Text(
                        tx("Your photo shows instead of a buddy. Pick a buddy to go back.", "تظهر صورتك بدل الرفيق. اختر رفيقًا للرجوع."),
                        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(tx("Your color", "لونك"), fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Look.COLORS.forEachIndexed { i, c ->
                            Box(
                                Modifier.size(42.dp).clip(CircleShape).background(c)
                                    .border(if (i == color) 4.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    .clickable { color = i },
                            )
                        }
                    }
                    Text(tx("Your world", "عالمك"), fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        World.entries.forEachIndexed { i, w ->
                            val sky = w.sky ?: listOf(Look.COLORS[color].copy(alpha = 0.25f), MaterialTheme.colorScheme.surfaceContainer)
                            Column(
                                Modifier.clip(RoundedCornerShape(16.dp)).clickable { world = i }.padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(sky))
                                        .border(if (i == world) 4.dp else 1.dp, if (i == world) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
                                    contentAlignment = Alignment.Center,
                                ) { Text(w.emoji, fontSize = 28.sp) }
                                Text(tx(w.en, w.ar), fontSize = 13.sp, fontWeight = if (i == world) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                        val picture = look.background
                        Column(
                            Modifier.clip(RoundedCornerShape(16.dp)).clickable {
                                pickBackground.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }.padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val edge = Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).border(
                                if (picture != null) 4.dp else 1.dp,
                                if (picture != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp),
                            )
                            if (picture != null) Image(picture, null, edge, contentScale = ContentScale.Crop)
                            else Box(edge.background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) { Text("🖼️", fontSize = 28.sp) }
                            Text(tx("My picture", "صورتي"), fontSize = 13.sp, fontWeight = if (picture != null) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                    if (look.background != null) {
                        Text(
                            tx("Your picture shows behind your apps, with your world's colors.", "تظهر صورتك خلف تطبيقاتك بألوان عالمك."),
                            fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton({ look.setBackground(null) }) { Text(tx("Remove my picture", "أزل صورتي")) }
                    }
                }
            },
            confirmButton = { TextButton({ look.set(buddy, color, world); onDone() }) { Text(tx("That's me!", "هذا أنا!")) } },
        )
    }

    private fun icon(pkg: String): ImageBitmap? = icons.getOrPut(pkg) {
        try { bitmap(packageManager.getApplicationIcon(pkg)).asImageBitmap() } catch (_: Exception) { null }
    }

    private fun bitmap(d: Drawable): Bitmap {
        if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
        val size = (68 * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
        return b
    }
}
