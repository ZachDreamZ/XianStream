package tachiyomi.domain.release.interactor

import dev.zacsweers.metro.Inject
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

@Inject
class GetApplicationRelease(
    private val service: ReleaseService,
) {
    suspend fun await(arguments: Arguments): Result {
        val release = service.latest(arguments) ?: return Result.NoNewUpdate

        // Check if latest version is different from current version
        val isNewVersion = isNewVersion(
            arguments.isNightly,
            arguments.commitCount,
            arguments.versionName,
            release.version,
        )
        return when {
            isNewVersion -> Result.NewUpdate(release)
            else -> Result.NoNewUpdate
        }
    }

    private fun isNewVersion(
        isNightly: Boolean,
        commitCount: Int,
        versionName: String,
        versionTag: String,
    ): Boolean {
        // Removes prefixes like "r" or "v"
        val newVersion = versionTag.replace("[^\\d.]".toRegex(), "")
        return if (isNightly) {
            // Nightly builds: based on releases in "mihonapp/mihon-preview" repo
            // tagged as something like "r1234"
            newVersion.toInt() > commitCount
        } else {
            // Release/dev builds: extract all numeric segments so "0.21.3-12" and "v0.21.3.12"
            // compare segment-by-segment ([0, 21, 3, 12]) without gluing hyphenated suffixes.
            val digitRegex = "\\d+".toRegex()
            val newSemVer = digitRegex.findAll(versionTag).mapNotNull { it.value.toIntOrNull() }.toList()
            val oldSemVer = digitRegex.findAll(versionName).mapNotNull { it.value.toIntOrNull() }.toList()
            if (newSemVer.isEmpty()) return false

            val maxLen = maxOf(newSemVer.size, oldSemVer.size)
            for (index in 0 until maxLen) {
                val n = newSemVer.getOrElse(index) { 0 }
                val o = oldSemVer.getOrElse(index) { 0 }
                if (n > o) return true
                if (n < o) return false
            }

            false
        }
    }

    data class Arguments(
        val isFoss: Boolean,
        val isNightly: Boolean,
        val commitCount: Int,
        val versionName: String,
        val repository: String,
        val forceCheck: Boolean = false,
    )

    sealed interface Result {
        data class NewUpdate(val release: Release) : Result
        data object NoNewUpdate : Result
        data object OsTooOld : Result
    }
}
