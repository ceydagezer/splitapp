package com.splitapp.auth

import com.splitapp.common.EmailAlreadyExistsException
import com.splitapp.user.User
import com.splitapp.user.UserRepository
import com.splitapp.user.UserResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// Integration test for AuthService against the real PostgreSQL test database.
//
// No @Transactional here on purpose: the concurrency test needs several threads whose inserts are
// really committed, so they can see (and collide with) each other. We clean the table ourselves instead.
//
// @MockitoSpyBean wraps the real UserRepository: every call still goes to the database,
// but a test can override one method or count how often a method was called.
@SpringBootTest
@ActiveProfiles("test")
class AuthServiceIntegrationTest(@Autowired private val authService: AuthService) {

    @MockitoSpyBean
    private lateinit var userRepository: UserRepository

    @BeforeEach
    @AfterEach
    fun cleanTable() = userRepository.deleteAll()

    @Test
    fun `email UNIQUE violation from the database becomes EmailAlreadyExistsException`() {
        // Simulate the race: the row already exists, but existsByEmail answers "no"
        // (as it would for a request that checked just before the other one inserted).
        userRepository.saveAndFlush(User(name = "First", email = "race@example.com", passwordHash = "hash"))
        Mockito.doReturn(false).`when`(userRepository).existsByEmail("race@example.com")
        Mockito.clearInvocations(userRepository)   // don't count the setup insert above

        assertFailsWith<EmailAlreadyExistsException> {
            authService.register(RegisterRequest("Second", "race@example.com", "password123"))
        }

        // The service really reached the INSERT, so it was the database constraint that stopped it.
        Mockito.verify(userRepository).saveAndFlush(Mockito.any(User::class.java))
        assertEquals(1, userRepository.count())
    }

    @Test
    fun `other database errors are not turned into EmailAlreadyExistsException`() {
        // Bypass Bean Validation by calling the service directly: 101 characters don't fit VARCHAR(100).
        // The original database error comes through (later a 500), not EmailAlreadyExistsException (409).
        assertFailsWith<DataIntegrityViolationException> {
            authService.register(RegisterRequest("a".repeat(101), "long-name@example.com", "password123"))
        }
        assertEquals(0, userRepository.count())
    }

    @Test
    fun `concurrent registrations with the same email create exactly one user`() {
        val threads = 8
        val ready = CountDownLatch(threads)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(threads)

        try {
            val results = (1..threads).map { i ->
                pool.submit<Result<UserResponse>> {
                    ready.countDown()
                    start.await()   // all threads wait here, then call register at the same moment
                    runCatching { authService.register(RegisterRequest("User $i", "same@example.com", "password123")) }
                }
            }
            ready.await()
            start.countDown()
            val outcomes = results.map { it.get(60, TimeUnit.SECONDS) }

            // Exactly one winner; every other request lost with "email exists" (no 500-style errors).
            assertEquals(1, outcomes.count { it.isSuccess })
            val failures = outcomes.mapNotNull { it.exceptionOrNull() }
            assertTrue(failures.all { it is EmailAlreadyExistsException }, "unexpected errors: $failures")
            assertEquals(1, userRepository.count())

            // Proof that the race really happened: more than one request got past existsByEmail
            // and tried to INSERT. Only the UNIQUE constraint can have stopped those extra inserts.
            // (Hashing with cost 12 sits between the check and the insert, which makes this window wide.)
            val insertAttempts = Mockito.mockingDetails(userRepository).invocations
                .count { it.method.name == "saveAndFlush" }
            assertTrue(insertAttempts >= 2, "race window was not hit: only $insertAttempts insert attempt(s)")
        } finally {
            pool.shutdownNow()
        }
    }
}
