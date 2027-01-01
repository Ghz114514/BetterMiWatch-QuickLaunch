package com.ghzzz.bmw.ql.domain

import org.junit.Assert.*
import org.junit.Test

class QuickConfigTest {
    private val one = "a".repeat(64)
    private val two = "b".repeat(64)
    private fun target(i: Int) = Target("example/example.Component$i", setOf(one), 42)
    private val list = (1..4).map(::target)

    @Test fun distinctAliasesAreRetainedAndOrdered() {
        val q = QuickConfig(items = list).add(target(1))
        assertEquals(4, q.items.size)
        assertEquals(target(2), q.move(target(2).component, -1).items.first())
        assertEquals(q, q.move(target(4).component, 1))
        assertEquals(q, q.move("absent", 1))
    }

    @Test fun limitAndRemoval() {
        var q = QuickConfig()
        repeat(18) { q = q.add(target(it)) }
        assertEquals(12, q.items.size)
        val id = q.items.first().component
        q = q.copy(preferred = id, lastLaunched = id).remove(id).launched(target(0))
        assertNull(q.lastLaunched)
        assertNull(q.preferred)
    }

    @Test fun stableStartPointOrFirstValid() {
        val c = QuickConfig(items = list, preferred = target(4).component, lastLaunched = target(3).component)
        val all = list.map { it.component }.toSet()
        assertEquals(listOf(target(4), target(1), target(2), target(3)), c.order(all))
        assertEquals(target(1), c.order(all - target(4).component).first())
        assertEquals(target(3), c.copy(startPolicy = StartPolicy.LAST).order(all).first())
        assertTrue(c.order(emptySet()).isEmpty())
    }

    @Test fun rememberedPositionFollowsTheComponentAfterReordering() {
        val c = QuickConfig(items = list, preferred = target(4).component, lastLaunched = target(3).component,
            startPolicy = StartPolicy.POSITION)
        val valid = list.map { it.component }.toSet()
        assertEquals(list, c.order(valid))
        val selected = c.selected(target(2)).move(target(2).component, 1)
        assertEquals(listOf(target(2), target(4), target(1), target(3)), selected.order(valid))
        assertEquals(listOf(target(1), target(3), target(4)), selected.order(valid - target(2).component))
        assertEquals(target(3), selected.copy(startPolicy = StartPolicy.LAST).order(valid).first())
        assertEquals(target(4), selected.copy(startPolicy = StartPolicy.FIXED).order(valid).first())
        assertTrue(selected.order(emptySet()).isEmpty())
    }

    @Test fun selectionRequiresPositionModeAndTheSameInstallation() {
        val c = QuickConfig(items = list)
        assertEquals(c, c.selected(target(1)))
        val last = c.copy(startPolicy = StartPolicy.LAST)
        assertEquals(last, last.selected(target(2)))
        val position = c.copy(startPolicy = StartPolicy.POSITION)
        assertEquals(position, position.selected(target(2).copy(firstInstallTime = 57)))
        assertEquals(position, position.selected(target(2).copy(signers = setOf(two))))
        val disabled = position.copy(enabled = false)
        assertEquals(disabled, disabled.selected(target(3)))
        val removed = position.selected(target(3)).remove(target(3).component)
        assertNull(removed.lastSelected)
        assertEquals(removed, removed.selected(target(3)))
        assertNull(removed.add(target(3)).lastSelected)
        assertThrows(IllegalArgumentException::class.java) { position.copy(lastSelected = "missing") }
    }

    @Test fun historyOnlyDoesNotChangeSettingsOrWeakenTargetChecks() {
        val c = QuickConfig(items = list, startPolicy = StartPolicy.POSITION)
        val live = c.selected(target(2)).launched(target(3)).copy(revision = 8)
        assertTrue(c.sameSettingsAs(live))
        assertFalse(c.sameSettingsAs(live.copy(enabled = false)))
        assertFalse(c.sameSettingsAs(live.copy(startPolicy = StartPolicy.LAST)))
        assertFalse(c.sameSettingsAs(live.copy(preferred = target(4).component)))
        assertFalse(c.sameSettingsAs(live.move(target(2).component, 1)))
        assertFalse(c.sameSettingsAs(live.remove(target(2).component)))
        assertFalse(c.sameSettingsAs(live.copy(items = list.map { it.copy(firstInstallTime = 77) })))
        assertFalse(c.sameSettingsAs(live.copy(items = list.map { it.copy(signers = setOf(two)) })))
    }

    @Test fun rejectReplacementOrMultiSignerMismatch() {
        val t = target(1)
        assertTrue(t.isSameInstall(t))
        assertFalse(t.isSameInstall(t.copy(firstInstallTime = 43)))
        assertFalse(t.isSameInstall(t.copy(signers = setOf(two))))
        assertFalse(t.isSameInstall(t.copy(signers = setOf(two, one)), setOf(one, two)))
        assertTrue(t.isSameInstall(t.copy(signers = setOf(two)), setOf(one, two)))
        assertFalse(t.isSameInstall(target(2)))
    }

    @Test fun validation() {
        assertThrows(IllegalArgumentException::class.java) { QuickConfig(idleMs = -1) }
        assertThrows(IllegalArgumentException::class.java) { QuickConfig(items = list + target(1)) }
        assertThrows(IllegalArgumentException::class.java) { QuickConfig(preferred = "stale") }
        assertThrows(IllegalArgumentException::class.java) { target(1).copy(signers = emptySet()) }
    }
}
