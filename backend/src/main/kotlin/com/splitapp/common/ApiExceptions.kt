package com.splitapp.common

import org.springframework.http.HttpStatus

// Base class for errors we expect and want to show to the client.
// Each subclass says *what* went wrong and which HTTP status fits it;
// GlobalExceptionHandler turns any of them into `status` + {"error": message}.
open class ApiException(val status: HttpStatus, message: String) : RuntimeException(message)

class EmailAlreadyExistsException :
    ApiException(HttpStatus.CONFLICT, "Email already exists")

// Same message for "unknown email" and "wrong password" so nobody can probe which emails are registered.
class InvalidCredentialsException :
    ApiException(HttpStatus.UNAUTHORIZED, "Email or password is incorrect")

class SessionExpiredException :
    ApiException(HttpStatus.UNAUTHORIZED, "Session expired, please sign in again")

class TooManyAttemptsException :
    ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts, please try again later")

class NotFoundException(message: String) :
    ApiException(HttpStatus.NOT_FOUND, message)

class ForbiddenException(message: String) :
    ApiException(HttpStatus.FORBIDDEN, message)

class UnauthorizedException(message: String) :
    ApiException(HttpStatus.UNAUTHORIZED, message)

class ServiceUnavailableException(message: String) :
    ApiException(HttpStatus.SERVICE_UNAVAILABLE, message)

class BadRequestException(message: String) :
    ApiException(HttpStatus.BAD_REQUEST, message)

class ConflictException(message: String) :
    ApiException(HttpStatus.CONFLICT, message)
