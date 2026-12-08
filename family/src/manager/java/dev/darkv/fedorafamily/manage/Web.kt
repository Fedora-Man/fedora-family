package dev.darkv.fedorafamily.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.Kid
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.model.SiteMode
import dev.darkv.fedorafamily.model.Resolver
import dev.darkv.fedorafamily.model.WebRule
import dev.darkv.fedorafamily.model.YouTubeMode
import dev.darkv.fedorafamily.model.siteOf
import dev.darkv.fedorafamily.model.webFor
import dev.darkv.fedorafamily.ui.Dim
import dev.darkv.fedorafamily.ui.Panel
import dev.darkv.fedorafamily.ui.SectionTitle
import dev.darkv.fedorafamily.ui.Warn
import java.time.LocalDate
import java.time.ZoneId

/** The end of today on this phone (epoch ms), for "Allow today". */
fun endOfToday(): Long = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** One line for a web rule. */
fun webText(r: WebRule) = (if (r.filter) "Filter on · " else "") + if (!r.on) "Chrome isn't set up by Family" else listOfNotNull(
    if (r.sites == SiteMode.ALL) "All sites but blocked ones" else "Allowed sites only",
    if (r.safeSearch) "SafeSearch" else null,
    when (r.youtube) { YouTubeMode.OFF -> null; YouTubeMode.MODERATE -> "YouTube moderate"; YouTubeMode.STRICT -> "YouTube strict" },
).joinToString(" · ")

@Composable
private fun SwitchRow(title: String, text: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (text.isNotEmpty()) Dim(text)
        }
        Switch(on, onChange)
    }
}

/** How Chrome is set up: on or off, which sites, SafeSearch and YouTube. */
@Composable
private fun WebPanel(r: WebRule, onChange: (WebRule) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Panel {
        SwitchRow("Set up Chrome", "No incognito, and Chrome can't go around a home DNS filter.", r.on) { onChange(r.copy(on = it)) }
        if (r.on) {
            Text("Sites", fontWeight = FontWeight.SemiBold)
            Choice(r.sites == SiteMode.ALL, "All sites except blocked ones") { onChange(r.copy(sites = SiteMode.ALL)) }
            Choice(r.sites == SiteMode.ONLY_ALLOWED, "Only allowed sites, for little kids") { onChange(r.copy(sites = SiteMode.ONLY_ALLOWED)) }
            SwitchRow("SafeSearch", "Google search leaves out explicit results.", r.safeSearch) { onChange(r.copy(safeSearch = it)) }
            Text("YouTube's Restricted Mode", fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(r.youtube == YouTubeMode.OFF, { onChange(r.copy(youtube = YouTubeMode.OFF)) }, { Text("Off") })
                FilterChip(r.youtube == YouTubeMode.MODERATE, { onChange(r.copy(youtube = YouTubeMode.MODERATE)) }, { Text("Moderate") })
                FilterChip(r.youtube == YouTubeMode.STRICT, { onChange(r.copy(youtube = YouTubeMode.STRICT)) }, { Text("Strict") })
            }
            Dim("In Chrome. With the filter below, also in the YouTube app and every other app.")
        }
    }
    Panel {
        SwitchRow(
            "Filter every app",
            "A DNS filter on the device: the blocked sites, SafeSearch and YouTube's Restricted Mode in every app, at home and away, also offline from the home hub. Needs device owner.",
            r.filter,
        ) { onChange(r.copy(filter = it)) }
        if (r.filter) {
            Text("Other sites go through", fontWeight = FontWeight.SemiBold)
            for (x in Resolver.entries) Choice(r.resolver == x, x.title) { onChange(r.copy(resolver = x)) }
            Dim(
                if (r.resolver == Resolver.NETWORK) "Only the sites you block are blocked."
                else "${r.resolver.title} blocks adult sites and malware. It sees the sites looked up; sites you allow go to the network's own DNS instead.",
            )
            SwitchRow(
                "At home, use the home network's own filter",
                "On the network where your home hub answers, Family steps aside for the DNS filter you run there (on the router, or AdGuard Home).",
                r.homeOwn,
            ) { onChange(r.copy(homeOwn = it)) }
        }
    }
}

/** How the DNS filter is on a kid's device, as it last said. */
fun filterText(kid: Kid, r: WebRule): String? = when {
    !r.filter -> null
    kid.status?.deviceOwner == false -> "The filter needs the device set up as device owner."
    else -> when (kid.status?.filter) {
        "on" -> "🛡️ The filter is on."
        "home" -> "🏠 At home: the home network's own filter is used."
        "starting" -> "The filter is starting."
        "off" -> "The filter is off on the device."
        else -> "Family Kids on the device needs updating for the filter."
    }
}

/** Typing a site and allowing or blocking it. */
@Composable
private fun AddSite(onAdd: (String, Boolean) -> Unit) {
    var text by remember { mutableStateOf("") }
    val site = siteOf(text)
    Panel {
        OutlinedTextField(text, { text = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("A site, such as tiktok.com") }, singleLine = true)
        if (text.isNotBlank() && site == null) Text("That doesn't look like a site.", color = Warn, fontSize = 14.sp)
        else if (site != null) Dim("Also covers every address under $site.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ onAdd(site!!, true); text = "" }, enabled = site != null) { Text("Allow") }
            OutlinedButton({ onAdd(site!!, false); text = "" }, enabled = site != null) { Text("Block") }
        }
    }
}

private fun LazyListScope.siteRows(rows: List<Triple<String, Boolean, String>>, onRemove: (String) -> Unit) {
    if (rows.isEmpty()) item { Dim("No sites yet.") }
    items(rows, key = { "s" + it.first }) { (site, allow, extra) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(site, fontWeight = FontWeight.SemiBold)
                Dim((if (allow) "Allowed" else "Blocked") + extra)
            }
            TextButton({ onRemove(site) }) { Text("Remove") }
        }
    }
}

/** A note when the device can't take Chrome's settings. */
private fun ownerNote(kid: Kid) = kid.status?.takeIf { !it.deviceOwner }?.let {
    "${kid.name}'s device isn't set up as device owner, so Family can't set up Chrome on it."
}

@Composable
fun WebTab(c: Controller, f: Family, kid: Kid) {
    val now = System.currentTimeMillis()
    val own = kid.web != null
    val rows = (f.sites.filterKeys { it !in kid.sites }.map { Triple(it.key, it.value, " · for all kids") } +
        kid.sites.mapNotNull { (s, r) ->
            val live = r.until == 0L || r.until > now
            val allow = r.at(now) ?: f.sites[s] ?: return@mapNotNull null
            Triple(s, allow, when {
                live && r.until > 0 -> " · today" + (r.then ?: f.sites[s])?.let { if (it) "" else ", then blocked again" }.orEmpty()
                r.at(now) == null -> " · for all kids"
                else -> ""
            })
        }).sortedBy { it.first }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Dim("Family sets up Chrome on ${kid.name}'s device. Other browsers stay blocked, as other apps do, unless you allow them.") }
        ownerNote(kid)?.let { n -> item { Text(n, color = Warn, fontSize = 14.sp) } }
        item {
            if (own) Row(verticalAlignment = Alignment.CenterVertically) {
                Dim("${kid.name} has their own settings.", Modifier.weight(1f))
                TextButton({ c.send(Mutation.SetWeb(kid.id, null)) }) { Text("Use the ones for all kids") }
            } else Dim("Same as for all kids. Changing them here gives ${kid.name} their own.")
        }
        filterText(kid, f.webFor(kid))?.let { t -> item { Text(t, fontWeight = FontWeight.SemiBold) } }
        item { WebPanel(f.webFor(kid)) { c.send(Mutation.SetWeb(kid.id, it)) } }
        item { SectionTitle("Sites") }
        item { AddSite { s, allow -> c.send(Mutation.SetSite(kid.id, s, allow)) } }
        siteRows(rows) { s ->
            // A site for all kids is removed for all kids, from the Websites page; here it is this kid's own.
            if (s in kid.sites) c.send(Mutation.SetSite(kid.id, s, null)) else c.send(Mutation.SetSite(null, s, null))
        }
    }
}

@Composable
fun FamilyWebPage(c: Controller, f: Family, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        PageHeader("Websites for all kids", "", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Dim("How Family sets up Chrome on every kid's device, unless a kid has their own settings under their Web tab. It needs the device set up as device owner.") }
            item { WebPanel(f.web) { c.send(Mutation.SetWeb(null, it)) } }
            val own = f.kids.filter { it.web != null }
            if (own.isNotEmpty()) item {
                Panel {
                    Text("With their own settings", fontWeight = FontWeight.SemiBold)
                    for (k in own) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(k.name, Modifier.weight(1f))
                        TextButton({ c.send(Mutation.SetWeb(k.id, null)) }) { Text("Use these instead") }
                    }
                }
            }
            item { SectionTitle("Sites for all kids") }
            item { AddSite { s, allow -> c.send(Mutation.SetSite(null, s, allow)) } }
            siteRows(f.sites.map { Triple(it.key, it.value, "") }.sortedBy { it.first }) { c.send(Mutation.SetSite(null, it, null)) }
        }
    }
}
