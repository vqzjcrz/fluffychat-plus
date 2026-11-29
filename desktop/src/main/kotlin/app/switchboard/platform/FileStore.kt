package app.switchboard.platform

import app.switchboard.core.KeyValueStore
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.Executors

/**
 * [KeyValueStore] kept in a JSON file readable only by you (~/.config/switchboard/
 * settings.json). It holds settings and the session, so it's created with mode 600.
 */
class FileStore(private val file: File) : KeyValueStore {
    private val data: JSONObject = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "settings-writer").apply { isDaemon = true } }

    val isNew: Boolean = !file.exists()

    private fun save() {
        val text = synchronized(data) { data.toString(1) }
        writer.execute {
            runCatching {
                file.parentFile.mkdirs()
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(text)
                runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
        }
    }

    private inline fun <T> read(key: String, def: T, get: (JSONObject) -> T): T =
        synchronized(data) { if (data.has(key) && !data.isNull(key)) runCatching { get(data) }.getOrDefault(def) else def }

    private fun write(key: String, value: Any?) {
        synchronized(data) { if (value == null) data.remove(key) else data.put(key, value) }
        save()
    }

    override fun getString(key: String, def: String?): String? = read(key, def) { it.getString(key) }
    override fun getBoolean(key: String, def: Boolean) = read(key, def) { it.getBoolean(key) }
    override fun getInt(key: String, def: Int) = read(key, def) { it.getInt(key) }
    override fun getFloat(key: String, def: Float) = read(key, def) { it.getDouble(key).toFloat() }
    override fun getLong(key: String, def: Long) = read(key, def) { it.getLong(key) }
    override fun putString(key: String, value: String?) = write(key, value)
    override fun putBoolean(key: String, value: Boolean) = write(key, value)
    override fun putInt(key: String, value: Int) = write(key, value)
    override fun putFloat(key: String, value: Float) = write(key, value.toDouble())
    override fun putLong(key: String, value: Long) = write(key, value)
    override fun clear() {
        synchronized(data) { data.keySet().toList().forEach { data.remove(it) } }
        save()
    }

    /** Waits for pending writes (on exit). */
    fun flush() {
        writer.shutdown()
        writer.awaitTermination(3, java.util.concurrent.TimeUnit.SECONDS)
    }
}
