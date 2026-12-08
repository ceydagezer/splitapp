package com.splitapp.common

import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

// A custom Bean Validation constraint: the text may be at most `max` bytes when encoded as UTF-8.
// @Size counts characters, but some limits are in bytes (bcrypt only uses the first 72 bytes).
// "a" is 1 byte, "ç" is 2 bytes, so 40 x "ç" is only 40 characters but 80 bytes.
@Target(AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [MaxUtf8BytesValidator::class])
annotation class MaxUtf8Bytes(
    val max: Int,
    // Bean Validation requires these three attributes on every constraint annotation.
    val message: String = "Value is too long",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)

class MaxUtf8BytesValidator : ConstraintValidator<MaxUtf8Bytes, String> {
    private var max = 0

    override fun initialize(annotation: MaxUtf8Bytes) {
        max = annotation.max
    }

    // null is "valid" here by convention: checking for null is @NotNull's job.
    override fun isValid(value: String?, context: ConstraintValidatorContext): Boolean =
        value == null || value.toByteArray(Charsets.UTF_8).size <= max
}
