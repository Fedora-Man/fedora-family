package dev.darkv.fedorafamily.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.darkv.fedorafamily.hub.SelfUpdate
import dev.darkv.fedorafamily.hub.WhatsNew
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.net.newerVersion
import dev.darkv.fedorafamily.ui.Dim
import dev.darkv.fedorafamily.ui.Panel
import dev.darkv.fedorafamily.ui.SectionTitle

/** One line of the changelog: about Family Parents ("parents"), Family Kids ("kids"), or both (""). */
data class Change(val app: String, val text: String)

data class Release(val version: String, val changes: List<Change>)

/** The changelog's versions, newest first as written: "## 0.28.0", then "- Parents: …", "- Kids: …" or "- …" lines. */
fun parseChangelog(text: String): List<Release> {
    val out = mutableListOf<Release>()
    for (raw in text.lines()) {
        val line = raw.trim()
        when {
            line.startsWith("## ") -> out += Release(line.removePrefix("## ").trim().substringBefore(' '), emptyList())
            line.startsWith("- ") && out.isNotEmpty() -> {
                val t = line.removePrefix("- ").trim()
                val change = when {
                    t.startsWith("Parents:", ignoreCase = true) -> Change("parents", t.substringAfter(':').trim())
                    t.startsWith("Kids:", ignoreCase = true) -> Change("kids", t.substringAfter(':').trim())
                    else -> Change("", t)
                }
                out[out.lastIndex] = out.last().let { it.copy(changes = it.changes + change) }
            }
        }
    }
    return out
}

/** The versions after [from] up to [to]; from an empty [from], just [to]'s own. */
fun changesSince(log: List<Release>, from: String, to: String): List<Release> =
    log.filter { !newerVersion(it.version, to) && if (from.isEmpty()) !newerVersion(to, it.version) else newerVersion(it.version, from) }

/** What's new in both apps, with the version each kid's device runs, and which of them updated since last looked. */
@Composable
fun ChangesPage(f: Family, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val log = remember { WhatsNew.log(ctx) }
    val seen by WhatsNew.kidsSeen(ctx).collectAsStateWithLifecycle()
    // Looked at: the kids' devices stop showing as updated once the parent leaves this page.
    DisposableEffect(Unit) { onDispose { WhatsNew.seeKids(ctx, f.kids, all = true) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { PageHeader("What's new", "Family Parents ${SelfUpdate.version(ctx)} on this phone", onBack) }
        val withVersion = f.kids.filter { it.status?.version.orEmpty().isNotEmpty() }
        if (withVersion.isNotEmpty()) {
            item { SectionTitle("Family Kids on the kids' devices") }
            item {
                Panel {
                    withVersion.forEachIndexed { i, k ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(k.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Dim(k.status!!.version + if (WhatsNew.kidUpdated(k, seen) != null) " · just updated" else "")
                        }
                    }
                }
            }
        }
        if (log.isEmpty()) item { Panel { Dim("No changelog in this version.") } }
        items(log, key = { "v" + it.version }) { r ->
            Panel {
                Text(r.version, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                for (c in r.changes) Row {
                    Dim(
                        when (c.app) { "parents" -> "Parents"; "kids" -> "Kids"; else -> "Both" },
                        Modifier.padding(end = 10.dp).widthIn(min = 56.dp),
                    )
                    Text(c.text, Modifier.weight(1f), fontSize = 15.sp)
                }
            }
        }
        item { androidx.compose.foundation.layout.Spacer(Modifier.padding(12.dp)) }
    }
}

/** Next to a kid's name: their Family Kids updated since the parent last looked at What's new. */
@Composable
fun UpdatedTag(onClick: () -> Unit) {
    Surface(Modifier.padding(start = 8.dp).clickable(onClick = onClick), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            "✨ Updated", Modifier.padding(horizontal = 8.dp, vertical = 3.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}
