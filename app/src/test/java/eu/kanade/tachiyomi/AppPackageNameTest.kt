package eu.kanade.tachiyomi

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class AppPackageNameTest {

    @Test
    fun `detects Chromium package name call sites`() {
        isChromiumCallStack(
            arrayOf(
                StackTraceElement("android.content.ContextWrapper", "getPackageName", null, -1),
                StackTraceElement("org.chromium.base.BuildInfo", "getAll", null, -1),
            ),
        ) shouldBe true

        isChromiumCallStack(
            arrayOf(
                StackTraceElement("org.chromium.base.ApiInfo", "getPackageName", null, -1),
            ),
        ) shouldBe true

        isChromiumCallStack(
            arrayOf(
                StackTraceElement("org.chromium.base.ApiInfo", "<init>", null, -1),
            ),
        ) shouldBe true
    }

    @Test
    fun `ignores unrelated call sites`() {
        isChromiumCallStack(
            arrayOf(
                StackTraceElement("org.chromium.base.BuildInfo", "otherMethod", null, -1),
                StackTraceElement("android.content.ContextWrapper", "getPackageName", null, -1),
            ),
        ) shouldBe false

        isChromiumCallStack(
            arrayOf(
                StackTraceElement("eu.kanade.tachiyomi.App", "getPackageName", null, -1),
            ),
        ) shouldBe false
    }
}
