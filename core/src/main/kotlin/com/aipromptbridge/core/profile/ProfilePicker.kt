package com.aipromptbridge.core.profile

import com.aipromptbridge.core.provider.ProviderRegistry

/** One row of the profile picker. [name] is null for "use whatever profile is active". */
data class ProfileChoice(val name: String?, val title: String, val detail: String)

/** Everything the picker chip and its menu need to draw, already decided. */
data class ProfilePickerState(
    /** What the chip shows: the profile the next request will really use. */
    val label: String = "",
    val choices: List<ProfileChoice> = emptyList(),
    /** The chosen override, or null when "Default" is in force. */
    val selected: String? = null,
    /** False when there is nothing to choose between (fewer than two profiles), so the chip is not offered as a control. */
    val canChoose: Boolean = false,
)

/**
 * The per-popup profile override of the original app (`create_profile_dropdown_ctk` / `get_profile_override_value`): the
 * user can pick a profile for THIS popup only, which then beats the action's own profile and the active profile. Nothing is
 * saved; closing the popup forgets it. The override is passed to the engine as `sessionProfile`, the first level of
 * [ProfileResolver]'s chain, so this class only decides what to SHOW and which names are acceptable.
 */
object ProfilePicker {
    const val DEFAULT_TITLE = "Default"

    fun state(profiles: List<ConnectionProfile>, active: ConnectionProfile, override: String?): ProfilePickerState {
        val selected = validOverride(override, profiles)
        val shown = selected?.let { name -> profiles.first { it.name == name } } ?: active
        return ProfilePickerState(
            label = chipLabel(shown),
            choices = choices(profiles, active),
            selected = selected,
            canChoose = profiles.size > 1,
        )
    }

    /** The override if it names an existing profile, else null. A deleted or blank name must not stay selected. */
    fun validOverride(name: String?, profiles: List<ConnectionProfile>): String? =
        name?.takeIf { wanted -> wanted.isNotBlank() && profiles.any { it.name == wanted } }

    /** "Default" first, then every profile in the user's order. */
    fun choices(profiles: List<ConnectionProfile>, active: ConnectionProfile): List<ProfileChoice> =
        listOf(ProfileChoice(null, DEFAULT_TITLE, "Active profile: ${chipLabel(active)}")) +
            profiles.map { ProfileChoice(it.name, it.name, detail(it)) }

    fun chipLabel(profile: ConnectionProfile): String = "${profile.name} · ${profile.model}"

    /** The desktop tooltip's content (provider, model, parameters), as the menu row's second line. */
    fun detail(profile: ConnectionProfile): String = listOfNotNull(
        ProviderRegistry.find(profile.provider)?.displayName ?: profile.provider,
        profile.model,
        profile.temperature?.let { "temperature $it" },
        profile.maxOutputTokens?.let { "max $it tokens" },
    ).joinToString(" · ")
}
