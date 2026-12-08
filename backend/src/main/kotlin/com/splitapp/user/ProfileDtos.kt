package com.splitapp.user

import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.LocalTime

// PATCH /me: every field is optional; only the fields that are sent are changed.
class UpdateProfileRequest(
    name: String? = null,
    username: String? = null,

    @field:Pattern(regexp = "tr|en", message = "Language must be tr or en")
    val locale: String? = null,

    val timeZone: String? = null,

    @field:Valid
    val avatar: AvatarRequest? = null,
) {
    // @Size (not @NotBlank) because null must be allowed here: null = "don't change the name".
    // A blank name is trimmed to "" and fails min = 1.
    @Size(min = 1, max = 100, message = "Name must be 1-100 characters")
    val name: String? = name?.trim()

    // Lowercase letters, digits, "_" and "."; 3-30 characters. Stored lowercase so "Ceyda" and "ceyda" clash.
    @Pattern(regexp = "[a-z0-9_.]{3,30}", message = "Username must be 3-30 characters: letters, digits, _ or .")
    val username: String? = username?.trim()?.lowercase()
}

class AvatarRequest(
    @field:Min(0) @field:Max(AVATAR_SKIN_MAX.toLong())
    val skin: Int,
    @field:Min(0) @field:Max(AVATAR_HAIR_MAX.toLong())
    val hair: Int,
    @field:Pattern(regexp = HEX_COLOR, message = "Colors must look like #A1B2C3")
    val hairColor: String,
    @field:Pattern(regexp = HEX_COLOR, message = "Colors must look like #A1B2C3")
    val outfitColor: String,
    @field:Min(0) @field:Max(AVATAR_ACCESSORY_MAX.toLong())
    val accessory: Int,
)

// PUT /me/preferences: the whole set is sent every time.
class PreferencesRequest(
    @field:NotNull val notifyExpenses: Boolean,
    @field:NotNull val notifyPayments: Boolean,
    @field:NotNull val notifyTasks: Boolean,
    @field:NotNull val notifyShopping: Boolean,
    @field:NotNull val notifyInvites: Boolean,
    val quietHoursStart: LocalTime? = null,
    val quietHoursEnd: LocalTime? = null,
    @field:NotNull val showEmailToGroups: Boolean,
)

const val AVATAR_SKIN_MAX = 5
const val AVATAR_HAIR_MAX = 7
const val AVATAR_ACCESSORY_MAX = 4
private const val HEX_COLOR = "#[0-9A-Fa-f]{6}"
