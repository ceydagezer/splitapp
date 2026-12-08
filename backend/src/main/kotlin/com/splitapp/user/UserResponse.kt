package com.splitapp.user

import java.time.LocalTime

// What the API sends back about the signed-in user. Never contains the password hash.
data class UserResponse(
    val id: Long,
    val name: String,
    val email: String,
    val username: String?,
    val emailVerified: Boolean,
    val hasPassword: Boolean,
    val locale: String,
    val timeZone: String,
    val avatar: AvatarDto,
)

data class AvatarDto(
    val skin: Int,
    val hair: Int,
    val hairColor: String,
    val outfitColor: String,
    val accessory: Int,
)

data class PreferencesDto(
    val notifyExpenses: Boolean,
    val notifyPayments: Boolean,
    val notifyTasks: Boolean,
    val notifyShopping: Boolean,
    val notifyInvites: Boolean,
    val quietHoursStart: LocalTime?,
    val quietHoursEnd: LocalTime?,
    val showEmailToGroups: Boolean,
)

// Only call this on a saved user: a saved user always has an id, so null here is a programming error.
fun User.toResponse() = UserResponse(
    id = checkNotNull(id) { "User has no id: was it saved?" },
    name = name,
    email = email,
    username = username,
    emailVerified = emailVerified,
    hasPassword = passwordHash != null,
    locale = locale,
    timeZone = timeZone,
    avatar = avatar.toDto(),
)

fun Avatar.toDto() = AvatarDto(skin, hair, hairColor, outfitColor, accessory)

fun Preferences.toDto() = PreferencesDto(
    notifyExpenses, notifyPayments, notifyTasks, notifyShopping, notifyInvites,
    quietHoursStart, quietHoursEnd, showEmailToGroups,
)
