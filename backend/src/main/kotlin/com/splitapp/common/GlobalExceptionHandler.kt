package com.splitapp.common

import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

// @RestControllerAdvice: exceptions thrown from any controller end up here,
// and the returned object is written to the response as JSON.
@RestControllerAdvice
class GlobalExceptionHandler {

    private val log = LoggerFactory.getLogger(javaClass)

    // All of our own expected errors: each one carries its HTTP status.
    @ExceptionHandler(ApiException::class)
    fun handleApiException(ex: ApiException): ResponseEntity<ErrorResponse> =
        ResponseEntity
            .status(ex.status)
            .body(ErrorResponse(ex.message ?: ex.status.reasonPhrase))

    // Thrown when a @Valid request body breaks a Bean Validation rule.
    // Request DTOs use @GroupSequence, so the first error belongs to the first invalid field.
    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidation(ex: MethodArgumentNotValidException): ResponseEntity<ErrorResponse> =
        ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(ErrorResponse(ex.bindingResult.allErrors.firstOrNull()?.defaultMessage ?: "Request is invalid"))

    // Thrown when the body is missing, is not valid JSON, or lacks a required field.
    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleUnreadableBody(ex: HttpMessageNotReadableException): ResponseEntity<ErrorResponse> =
        ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(ErrorResponse("Request body is invalid"))

    // Everything else. Spring's own web errors (404 unknown path, 405 wrong method, 400 bad query
    // parameter...) keep their status; anything truly unexpected becomes a 500. The details go to
    // the server log, never to the client, because they can reveal internals.
    @ExceptionHandler(Exception::class)
    fun handleUnexpected(ex: Exception): ResponseEntity<ErrorResponse> {
        if (ex is org.springframework.web.ErrorResponse) {
            val status = HttpStatus.resolve(ex.statusCode.value()) ?: HttpStatus.BAD_REQUEST
            return ResponseEntity.status(status).body(ErrorResponse(status.reasonPhrase))
        }
        log.error("Unhandled error", ex)
        return ResponseEntity
            .status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(ErrorResponse("Something went wrong"))
    }
}
