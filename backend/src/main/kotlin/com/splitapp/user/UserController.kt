package com.splitapp.user

import com.splitapp.account.AccountService
import com.splitapp.account.ChangePasswordRequest
import com.splitapp.account.DeleteAccountRequest
import com.splitapp.common.ApiTags
import com.splitapp.security.userId
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// Everything about the signed-in user. The user id always comes from the verified token,
// never from the URL or body, so nobody can read or change someone else's account here.
@Tag(name = ApiTags.ACCOUNT)
@RestController
@RequestMapping("/me")
class UserController(
    private val profileService: ProfileService,
    private val accountService: AccountService,
) {
    // Reaching these methods means Spring Security already verified the token.
    // @AuthenticationPrincipal hands us that verified token; its "sub" is the user id.
    @GetMapping
    fun me(@AuthenticationPrincipal jwt: Jwt): UserResponse = profileService.get(jwt.userId())

    @PatchMapping
    fun update(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody request: UpdateProfileRequest): UserResponse =
        profileService.update(jwt.userId(), request)

    @GetMapping("/preferences")
    fun preferences(@AuthenticationPrincipal jwt: Jwt): PreferencesDto = profileService.getPreferences(jwt.userId())

    @PutMapping("/preferences")
    fun updatePreferences(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody request: PreferencesRequest): PreferencesDto =
        profileService.updatePreferences(jwt.userId(), request)

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun changePassword(@AuthenticationPrincipal jwt: Jwt, @Valid @RequestBody request: ChangePasswordRequest) =
        accountService.changePassword(jwt.userId(), request.currentPassword, request.newPassword)

    @PostMapping("/email-verification")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun resendVerification(@AuthenticationPrincipal jwt: Jwt) = accountService.resendVerificationEmail(jwt.userId())

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal jwt: Jwt, @RequestBody request: DeleteAccountRequest) =
        accountService.deleteAccount(jwt.userId(), request.confirm, request.password)
}
