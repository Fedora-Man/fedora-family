package dev.darkv.fedorafamily.model

import kotlinx.serialization.Serializable

/** Which sites Chrome opens: every site but the blocked ones, or only the allowed ones. */
@Serializable
enum class SiteMode { ALL, ONLY_ALLOWED }

/** YouTube's Restricted Mode, in Chrome: off, moderate or strict. */
@Serializable
enum class YouTubeMode { OFF, MODERATE, STRICT }

/**
 * Where the DNS filter sends the lookups it lets through: a public family resolver, which itself blocks adult content
 * and malware, or the network's own DNS. [servers] are the resolver's IPv4 addresses. Since 0.25 the parent types
 * the servers instead ([WebRule.dns]); this stays for devices from before.
 */
@Serializable
enum class Resolver(val title: String, val servers: List<String>) {
    CLOUDFLARE_FAMILY("Cloudflare for Families", listOf("1.1.1.3", "1.0.0.3")),
    CLEANBROWSING_FAMILY("CleanBrowsing Family", listOf("185.228.168.168", "185.228.169.168")),
    ADGUARD_FAMILY("AdGuard Family", listOf("94.140.14.15", "94.140.15.16")),
    NETWORK("The network's own DNS", emptyList()),
}

/**
 * How Family sets up Chrome on a kid's device, through the settings Chrome takes from a device owner. While [on],
 * incognito and Chrome's own DNS-over-HTTPS are off, Google search is SafeSearch when [safeSearch], and YouTube is in
 * [youtube]'s Restricted Mode. Off leaves Chrome as it is.
 *
 * With [filter], a DNS filter on the device (device owner) does the same for every app: the blocked sites, SafeSearch
 * and YouTube's Restricted Mode, with other lookups going to [resolver]. With [homeOwn], it steps aside on the home
 * network (where the family's home hub answers), for a family that filters DNS at home already.
 */
@Serializable
data class WebRule(
    val on: Boolean = true,
    val sites: SiteMode = SiteMode.ALL,
    val youtube: YouTubeMode = YouTubeMode.MODERATE,
    val safeSearch: Boolean = true,
    val filter: Boolean = false,
    val resolver: Resolver = Resolver.CLOUDFLARE_FAMILY,
    val homeOwn: Boolean = false,
    /** The DNS servers the parent typed; empty for the network's own. Null until set, and then [resolver]'s. */
    val dns: List<String>? = null,
) {
    /** Where the filter sends the lookups it lets through; empty for the network's own DNS. */
    val servers: List<String> get() = dns ?: resolver.servers

    /**
     * With [list] as the DNS servers. [resolver] goes along for devices from before [dns]: the matching one, the
     * network's own for an empty list, or else as it was.
     */
    fun withDns(list: List<String>) = copy(
        dns = list,
        resolver = if (list.isEmpty()) Resolver.NETWORK else Resolver.entries.firstOrNull { it.servers == list } ?: resolver,
    )
}

/** DNS servers typed by a parent, separated by commas or spaces: IP addresses only. Null if any isn't one. */
fun parseDns(text: String): List<String>? {
    val list = text.split(',', ' ', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    return list.takeIf { l -> l.size <= 4 && l.all(::isIpAddress) }
}

private val IPV4 = Regex("""((25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)""")

/** An IPv4 or IPv6 address written out, so using it needs no lookup. */
fun isIpAddress(s: String) = IPV4.matches(s) ||
    (s.count { it == ':' } in 2..7 && s.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' || it == ':' } && "::" !in s.replaceFirst("::", ""))

/**
 * A site allowed or blocked for a kid, for good ([until] 0) or until then (epoch ms), such as for today. After a
 * while, [then] is what applies again (the site blocked before, say), or nothing when null.
 */
@Serializable
data class SiteRule(val allow: Boolean, val until: Long = 0, val then: Boolean? = null) {
    /** Whether the site is allowed at [now], or null when this rule says nothing any more. */
    fun at(now: Long): Boolean? = if (until == 0L || until > now) allow else then
}

/** A site a kid asked for, by sharing a link to Family Kids. */
@Serializable
data class SiteWish(val id: String, val site: String, val at: Long, val note: String = "")

/** What Chrome gets right now: the rule, and the sites blocked and allowed. [nextChange] is when an allow for a while ends. */
data class WebSetup(val rule: WebRule, val blocked: List<String>, val allowed: List<String>, val nextChange: Long = 0)

/**
 * The site in [text]: a web address, a link, or a bare name such as tiktok.com, as Chrome's site lists take it (the
 * site and every address under it). "www." goes, so example.com also covers www.example.com. Null when it isn't one.
 */
fun siteOf(text: String): String? {
    var t = text.trim().lowercase()
    t = t.substringAfter("://")
    t = t.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').substringBefore(':')
    t = t.removePrefix("www.").trimEnd('.')
    return t.takeIf { Regex("([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{1,62}").matches(it) && it.length <= 253 }
}

/** The site of the first web link in text shared from a browser or another app, but not a Google Play link. */
fun sharedSite(text: String): String? {
    val link = Regex("""https?://\S+""").findAll(text).map { it.value }.firstOrNull { !it.contains("play.google.com/store") } ?: return null
    return siteOf(link)
}

/** Chrome's setup for this kid at [now]: allows for a while that have ended are left out. */
fun KidPolicy.webAt(now: Long): WebSetup {
    val live = sites.mapNotNull { (s, r) -> r.at(now)?.let { s to it } }.toMap()
    return WebSetup(
        web,
        live.filterValues { !it }.keys.sorted(),
        live.filterValues { it }.keys.sorted(),
        sites.values.map { it.until }.filter { it > now }.minOrNull() ?: 0,
    )
}

/**
 * Whether Chrome opens [site] with this setup, as Chrome decides: the most specific entry that matches the site or a
 * site it is under wins, an allow over a block when equal, and otherwise the rule's [SiteMode].
 */
fun WebSetup.opens(site: String): Boolean {
    if (!rule.on) return true
    fun hit(e: String) = site == e || site.endsWith(".$e")
    val a = allowed.filter(::hit).maxOfOrNull { it.length } ?: -1
    val b = blocked.filter(::hit).maxOfOrNull { it.length } ?: -1
    return when {
        a < 0 && b < 0 -> rule.sites == SiteMode.ALL
        else -> a >= b
    }
}

/** This kid's web rule: their own, else the family's. */
fun Family.webFor(kid: Kid): WebRule = kid.web ?: web

/** This kid's sites: the family's, with the kid's own winning. */
fun Family.sitesFor(kid: Kid): Map<String, SiteRule> =
    // After a kid's allow for a while, the rule for all kids applies again, unless the kid had their own.
    sites.mapValues { SiteRule(it.value) } + kid.sites.mapValues { (s, r) -> if (r.until > 0 && r.then == null) r.copy(then = sites[s]) else r }

/** Takes in a kid's request for a site; asking again moves it to the end. */
fun Kid.askSite(site: String, now: Long, id: String, note: String = ""): Kid {
    val s = siteOf(site) ?: return this
    val same = siteWishes.firstOrNull { it.site == s }
    val k = copy(siteWishes = (siteWishes - listOfNotNull(same) + SiteWish(same?.id ?: id, s, now, note.trim().take(80))).takeLast(30))
    return if (same == null) k.logged(now, "$name asked for the site $s") else k
}
