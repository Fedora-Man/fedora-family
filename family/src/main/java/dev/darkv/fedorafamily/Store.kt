package dev.darkv.fedorafamily

import dev.darkv.fedorafamily.net.json
import kotlinx.serialization.KSerializer
import java.io.File

/** A value kept as one JSON file, replaced in one step so a crash can't leave half of it. */
class JsonFile<T>(private val file: File, private val serializer: KSerializer<T>, private val default: () -> T) {
    fun load(): T = try {
        if (file.exists()) json.decodeFromString(serializer, file.readText()) else default()
    } catch (_: Exception) {
        default()
    }

    @Synchronized
    fun save(value: T) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(serializer, value))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}
