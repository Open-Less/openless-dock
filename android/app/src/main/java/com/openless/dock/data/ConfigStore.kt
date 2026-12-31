package com.openless.dock.data

import android.content.Context
import android.util.Log
import com.openless.dock.model.DockConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Atomic JSON configuration persistence using temp-file + fsync + atomic POSIX rename
 * (never delete-before-rename). StateFlow is only updated when disk persistence succeeds.
 */
object ConfigStore {
    private const val TAG = "OpenLessDock"

    private val lock = Any()
    private val _configFlow = MutableStateFlow(DockConfig())
    val configFlow: StateFlow<DockConfig> = _configFlow.asStateFlow()

    @Volatile
    private var loaded = false

    fun configFile(context: Context): File = File(context.applicationContext.filesDir, "config.json")

    fun load(context: Context): DockConfig = synchronized(lock) {
        val file = configFile(context)
        val cfg = if (file.isFile) {
            runCatching { DockConfig.fromJsonString(file.readText(Charsets.UTF_8)) }
                .getOrElse { DockConfig() }
        } else {
            val defaults = DockConfig()
            writeAtomicFile(file, defaults.toJsonString())
            defaults
        }
        loaded = true
        _configFlow.value = cfg
        cfg
    }

    fun current(context: Context): DockConfig =
        if (loaded) _configFlow.value else load(context)

    fun update(context: Context, transform: (DockConfig) -> DockConfig): DockConfig = synchronized(lock) {
        val base = if (loaded) _configFlow.value else load(context)
        val next = transform(base).normalized()
        if (next == base) return base
        val persisted = writeAtomicFile(configFile(context), next.toJsonString())
        if (!persisted) {
            Log.e(TAG, "ConfigStore failed to persist config.json; keeping previous committed config")
            return base
        }
        _configFlow.value = next
        next
    }

    fun save(context: Context, next: DockConfig): DockConfig = update(context) { next }

    /**
     * Pure JVM-testable atomic file replacement: writes to sibling temp file, flushes + fsyncs,
     * and atomically replaces [target] without ever deleting [target] first.
     */
    fun writeAtomicFile(target: File, content: String): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.exists() && !parent.mkdirs()) return false
        val tmp = File(parent, "${target.name}.${System.nanoTime()}.tmp")
        return try {
            FileOutputStream(tmp).use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
                runCatching { out.fd.sync() }
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            true
        } catch (_: Throwable) {
            runCatching { tmp.delete() }
            false
        }
    }
}
