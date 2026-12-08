package com.splitapp.user

import com.splitapp.common.BadRequestException
import com.splitapp.common.ConflictException
import com.splitapp.common.SessionExpiredException
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.DateTimeException
import java.time.ZoneId

@Service
class ProfileService(private val userRepository: UserRepository) {

    @Transactional(readOnly = true)
    fun get(userId: Long): UserResponse = findUser(userId).toResponse()

    @Transactional(readOnly = true)
    fun getPreferences(userId: Long): PreferencesDto = findUser(userId).preferences.toDto()

    @Transactional
    fun update(userId: Long, request: UpdateProfileRequest): UserResponse {
        val user = findUser(userId)
        request.name?.let { user.name = it }
        request.locale?.let { user.locale = it }
        request.timeZone?.let { user.timeZone = validZone(it) }
        request.avatar?.let {
            user.avatar = Avatar(it.skin, it.hair, it.hairColor.uppercase(), it.outfitColor.uppercase(), it.accessory)
        }
        request.username?.let { username ->
            if (username != user.username && userRepository.existsByUsername(username)) throw usernameTaken()
            user.username = username
        }
        // Same race as with emails at sign-up: the UNIQUE constraint is the final judge.
        try {
            userRepository.saveAndFlush(user)
        } catch (ex: DataIntegrityViolationException) {
            val constraint = (ex.cause as? ConstraintViolationException)?.constraintName
            if (constraint.equals("users_username_key", ignoreCase = true)) throw usernameTaken()
            throw ex
        }
        return user.toResponse()
    }

    @Transactional
    fun updatePreferences(userId: Long, request: PreferencesRequest): PreferencesDto {
        if ((request.quietHoursStart == null) != (request.quietHoursEnd == null)) {
            throw BadRequestException("Quiet hours need both a start and an end time")
        }
        val user = findUser(userId)
        user.preferences = Preferences(
            notifyExpenses = request.notifyExpenses,
            notifyPayments = request.notifyPayments,
            notifyTasks = request.notifyTasks,
            notifyShopping = request.notifyShopping,
            notifyInvites = request.notifyInvites,
            quietHoursStart = request.quietHoursStart,
            quietHoursEnd = request.quietHoursEnd,
            showEmailToGroups = request.showEmailToGroups,
        )
        return user.preferences.toDto()
    }

    private fun validZone(id: String): String = try {
        ZoneId.of(id).id
    } catch (_: DateTimeException) {
        throw BadRequestException("Unknown time zone")
    }

    private fun usernameTaken() = ConflictException("Username is already taken")

    private fun findUser(id: Long): User =
        userRepository.findById(id).orElseThrow { SessionExpiredException() }
}
