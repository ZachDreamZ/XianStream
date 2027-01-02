package eu.kanade.domain.base

import android.content.Context
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.i18n.MR

@Inject
@SingleIn(AppScope::class)
class BasePreferences(
    val context: Context,
    preferenceStore: PreferenceStore,
) {

    val downloadedOnly: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("pref_downloaded_only"),
        false,
    )

    val incognitoMode: Preference<Boolean> = preferenceStore.getBoolean(Preference.appStateKey("incognito_mode"), false)

    val extensionInstaller: ExtensionInstallerPreference = ExtensionInstallerPreference(context, preferenceStore)

    val shownOnboardingFlow: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("onboarding_complete"),
        false,
    )

    enum class ExtensionInstaller(val titleRes: StringResource, val requiresSystemPermission: Boolean) {
        LEGACY(MR.strings.ext_installer_legacy, true),
        PACKAGEINSTALLER(MR.strings.ext_installer_packageinstaller, true),
        SHIZUKU(MR.strings.ext_installer_shizuku, false),
        PRIVATE(MR.strings.ext_installer_private, false),
    }

    val highQualityRenderer: Preference<Boolean> = preferenceStore.getBoolean("pref_high_quality_renderer_key", false)

    val installationId: Preference<String> = preferenceStore.getString(Preference.appStateKey("installation_id"), "")

    val donationCampaignShown: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("donation_campaign_shown"),
        false,
    )

    val skippedAppUpdate: Preference<String> = preferenceStore.getString(
        Preference.appStateKey("skipped_app_update"),
        "",
    )

    /**
     * Opt-in anonymous friction counters for the XianStream RSI loop.
     * Strictly OFF by default to honor Zero Telemetry out of the box.
     */
    val rsiAnonymousSignalsEnabled: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_rsi_anonymous_signals_enabled",
        false,
    )

    /**
     * Ephemeral random base32 token created only when [rsiAnonymousSignalsEnabled] is enabled,
     * and wiped immediately when turned off.
     */
    val rsiAnonymousToken: Preference<String> = preferenceStore.getString(
        Preference.appStateKey("rsi_anonymous_token"),
        "",
    )

    /**
     * Optional override URL for a self-hosted or local XianStream RSI collector endpoint.
     */
    val rsiEndpointOverride: Preference<String> = preferenceStore.getString(
        "pref_rsi_endpoint_override",
        "",
    )
}
