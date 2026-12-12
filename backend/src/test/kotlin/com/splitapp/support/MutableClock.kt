package com.splitapp.support

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

// A clock that tests can move: "now it is the 28th of February". Production code asks Spring for a
// Clock instead of calling Instant.now(), so it can't tell the difference.
class MutableClock(@Volatile var now: Instant = Instant.now(), private val zone: ZoneId = ZoneOffset.UTC) : Clock() {
    override fun instant(): Instant = now
    override fun getZone(): ZoneId = zone
    // Must read `now` at call time, so it returns a view of this clock, not a copy.
    override fun withZone(zone: ZoneId): Clock = object : Clock() {
        override fun instant(): Instant = this@MutableClock.now
        override fun getZone(): ZoneId = zone
        override fun withZone(zone: ZoneId): Clock = this@MutableClock.withZone(zone)
    }
}

// @Import(MutableClockConfig::class) on a test class replaces the real clock in that test's
// application context. @Primary makes Spring choose it over AppConfig's clock.
@TestConfiguration
class MutableClockConfig {
    @Bean
    @Primary
    fun mutableClock(): MutableClock = MutableClock()
}
