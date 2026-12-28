package carbstock.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class UpdateTest {
    private val json = """{"packageName":"a.b","latestVersionCode":2,"latestVersion":"0.2","releaseNotes":"Neu"}"""

    @Test fun readsTheManifest() = assertEquals(Release(2, "0.2", "Neu"), parseManifest(json, "a.b"))

    @Test fun refusesAnotherAppAndGarbage() {
        assertFailsWith<IllegalArgumentException> { parseManifest(json, "c.d") }
        assertFailsWith<IllegalArgumentException> { parseManifest("<html>", "a.b") }
    }
}
