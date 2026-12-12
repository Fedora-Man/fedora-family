package dev.darkv.fedorafamily.server

import dev.darkv.fedorafamily.net.AppRelease
import dev.darkv.fedorafamily.net.KIDS_APK
import dev.darkv.fedorafamily.net.PARENTS_APK
import dev.darkv.fedorafamily.net.newerVersion
import dev.darkv.fedorafamily.net.releaseFileId
import java.io.File

/**
 * The apps a home hub image carries: the newest Family Kids APK in [from] (and the Family Parents APK of the same
 * version, if there), copied into [into] under the release's file ids. Null when [from] has no Family Kids APK.
 *
 * The hub then hands these out over the family's own connections, so the devices never need GitHub, and the hub is
 * always at least as new as the apps it hands out.
 */
fun bundledRelease(from: File, into: File): AppRelease? {
    val names = from.listFiles().orEmpty().filter { it.isFile }
    fun newest(apk: Regex) = names.mapNotNull { f -> apk.matchEntire(f.name)?.let { it.groupValues[1].trimEnd('.') to f } }
        .reduceOrNull { a, b -> if (newerVersion(b.first, a.first)) b else a }
    val (version, kids) = newest(KIDS_APK) ?: return null
    val parents = newest(PARENTS_APK)?.takeIf { it.first == version }?.second
    into.mkdirs()
    fun place(role: String, apk: File): String {
        val id = releaseFileId(role, version)
        val target = File(into, "$id.apk")
        if (!target.exists() || target.length() != apk.length()) {
            val part = File(into, "$id.part")
            apk.copyTo(part, overwrite = true)
            if (!part.renameTo(target)) { target.delete(); part.renameTo(target) }
        }
        return id
    }
    return AppRelease(version, url = "", kidsFile = place("kids", kids), parentsFile = parents?.let { place("parents", it) }.orEmpty())
}
