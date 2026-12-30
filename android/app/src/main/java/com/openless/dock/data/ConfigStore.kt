package com.openless.dock.data

import android.content.Context
import com.openless.dock.model.DockConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Atomic JSON configuration store at <filesDir>/config.json with live StateFlow broadcasting.
 */
object ConfigStore {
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
            writeAtomicLocked(file, defaults)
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
        writeAtomicLocked(configFile(context), next)
        _configFlow.value = next
        next
    }

    fun save(context: Context, next: DockConfig): DockConfig = update(context) { next }

    private fun writeAtomicLocked(target: File, cfg: DockConfig) {
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(cfg.toJsonString(), Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                target.writeText(cfg.toJsonString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
