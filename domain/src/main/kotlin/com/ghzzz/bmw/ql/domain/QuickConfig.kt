package com.ghzzz.bmw.ql.domain

enum class StartPolicy { FIXED, LAST, POSITION }
enum class Glass { NORMAL, SOFT, HIGH_CONTRAST, CLASSIC }
enum class ConfirmMode { AUTO, TOUCH, ASSISTED }

/** Launcher aliases remain distinct. No arbitrary intent, extras or data may be persisted. */
data class Target(val component: String, val signers: Set<String>, val firstInstallTime: Long) {
    val packageName get() = component.substringBefore('/')
    init {
        require(component.length in 3..600 && component.count { it == '/' } == 1)
        require(packageName.isNotBlank() && component.substringAfter('/').isNotBlank())
        require(signers.size in 1..16 && signers.all { s -> s.length == 64 && s.all { it in 'a'..'f' || it in '0'..'9' } })
        require(firstInstallTime > 0)
    }

    fun isSameInstall(other: Target, verifiedHistory: Set<String> = emptySet()): Boolean =
        component == other.component && firstInstallTime == other.firstInstallTime &&
            (signers == other.signers || signers.size == 1 && other.signers.size == 1 &&
                signers.single() in verifiedHistory && other.signers.single() in verifiedHistory)
}

data class QuickConfig(
    val revision: Long = 0,
    val enabled: Boolean = true,
    val items: List<Target> = emptyList(),
    val startPolicy: StartPolicy = StartPolicy.FIXED,
    val preferred: String? = null,
    val lastLaunched: String? = null,
    val crownReversed: Boolean = false,
    val haptics: Boolean = true,
    val idleMs: Long = 4000,
    val material: Glass = Glass.NORMAL,
    val confirmMode: ConfirmMode = ConfirmMode.AUTO,
    val lastSelected: String? = null,
    val panelLongPress: Boolean = true,
) {
    init {
        require(revision >= 0 && items.size <= LIMIT && idleMs in IDLE_VALUES)
        val ids = items.map { it.component }.toSet()
        require(ids.size == items.size)
        require(preferred == null || preferred in ids)
        require(lastLaunched == null || lastLaunched in ids)
        require(lastSelected == null || lastSelected in ids)
    }

    fun order(valid: Set<String>): List<Target> {
        val available = items.filter { it.component in valid }
        val start = when (startPolicy) {
            StartPolicy.FIXED -> preferred
            StartPolicy.LAST -> lastLaunched
            StartPolicy.POSITION -> lastSelected
        }
        val index = available.indexOfFirst { it.component == start }
        return if (index < 1) available else available.drop(index) + available.take(index)
    }

    fun add(item: Target): QuickConfig {
        if (items.size >= LIMIT || items.any { it.component == item.component }) return this
        return copy(items = items + item)
    }

    fun remove(id: String) = copy(
        items = items.filterNot { it.component == id },
        preferred = preferred?.takeUnless { it == id },
        lastLaunched = lastLaunched?.takeUnless { it == id },
        lastSelected = lastSelected?.takeUnless { it == id }
    )

    fun move(id: String, by: Int): QuickConfig {
        val index = items.indexOfFirst { it.component == id }
        if (index == -1 || index + by !in items.indices) return this
        return copy(items = items.toMutableList().apply { add(index + by, removeAt(index)) })
    }

    fun launched(item: Target) = if (item in items) copy(lastLaunched = item.component) else this

    fun selected(item: Target) =
        if (enabled && startPolicy == StartPolicy.POSITION && item in items) copy(lastSelected = item.component)
        else this

    /** Movement and launch history may change in the background while a panel or editor is open. */
    fun sameSettingsAs(other: QuickConfig): Boolean =
        copy(revision = 0, lastSelected = null, lastLaunched = null) ==
            other.copy(revision = 0, lastSelected = null, lastLaunched = null)

    companion object {
        const val LIMIT = 12
        val IDLE_VALUES = listOf(2000L, 4000L, 6000L, 10000L)
    }
}
