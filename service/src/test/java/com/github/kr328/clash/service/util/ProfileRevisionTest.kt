package com.github.kr328.clash.service.util

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileRevisionTest {
    @get:Rule val folder = TemporaryFolder()

    private val now = 1_800_000_000_000L

    private fun profile() = folder.newFolder().apply {
        resolve("config.yaml").writeText("main")
        resolve("providers").mkdir()
        resolve("providers/paid").writeText("old")
        resolve("providers/rules").writeText("rule")
    }

    @Test fun matchingUpdateAdvancesOnlyTheProfileClock() {
        val live = profile()
        val paid = live.resolve("providers/paid")
        assertTrue(paid.setLastModified(now - 300000L))
        val modified = paid.lastModified()
        assertTrue(ProfileRevision.refreshIfEqual(live, profile(), now))
        assertEquals(now, live.resolve("config.yaml").lastModified())
        assertEquals(modified, paid.lastModified())
    }

    @Test fun independentInputsInvalidateTheAppliedRevision() {
        val live = profile()
        val staged = profile()
        val initial = requireNotNull(ProfileRevision.read(live, "a", "b"))
        assertFalse(initial.contentEquals(ProfileRevision.read(live, "a", "c")))
        assertFalse(initial.contentEquals(ProfileRevision.read(live, "c", "b")))
        val paid = live.resolve("providers/paid")
        paid.writeText("new")
        assertFalse(ProfileRevision.refreshIfEqual(live, staged, now))
        staged.resolve("providers/paid").writeText("new")
        assertFalse(initial.contentEquals(ProfileRevision.read(staged, "a", "b")))
        assertTrue(paid.renameTo(live.resolve("providers/other")))
        assertFalse(ProfileRevision.refreshIfEqual(live, staged, now))
        assertTrue(live.resolve("config.yaml").delete())
        assertNull(ProfileRevision.read(live))
    }

    @Test fun requireConfirmedLoadActiveCoreAndValidExpiry() {
        val loaded = byteArrayOf(1)
        val same = loaded.copyOf()
        val unused = { error("must not query core") }
        assertFalse(ProfileRevision.reuse(false, loaded, same, 0, now, unused))
        assertFalse(ProfileRevision.reuse(true, null, same, 0, now, unused))
        assertFalse(ProfileRevision.reuse(true, loaded, null, 0, now, unused))
        assertFalse(ProfileRevision.reuse(true, loaded, same, now, now, unused))
        assertFalse(ProfileRevision.reuse(true, loaded, same, now - 1, now, unused))
        assertFalse(ProfileRevision.reuse(true, loaded, same, 0, now) { emptyList() })
        assertFalse(ProfileRevision.reuse(true, loaded, same, 0, now) { listOf("GLOBAL") })
        assertFalse(ProfileRevision.reuse(true, loaded, same, 0, now) { error("unavailable") })
        assertTrue(ProfileRevision.reuse(true, loaded, same, now + 1, now) { listOf("user") })
        assertTrue(ProfileRevision.reuse(true, loaded, same, 0, now) { listOf("user") })
    }
}
