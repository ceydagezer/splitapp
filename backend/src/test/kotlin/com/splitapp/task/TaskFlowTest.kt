package com.splitapp.task

import com.splitapp.support.ApiFlowTest
import com.splitapp.support.MutableClock
import com.splitapp.support.MutableClockConfig
import jakarta.persistence.EntityManager
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

// Tasks and rotating chores in a three-person flat, with a clock the test can move forward.
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
@Transactional
class TaskFlowTest(
    @Autowired mockMvc: MockMvc,
    @Autowired private val clock: MutableClock,
    @Autowired private val runner: ChoreRunner,
    @Autowired private val entityManager: EntityManager,
    @Autowired private val taskRepository: TaskRepository,
) : ApiFlowTest(mockMvc) {

    // Monday 4 January 2027, noon in Istanbul.
    @BeforeEach
    fun startOfStory() = setNow("2027-01-04T09:00:00Z")

    private fun setNow(instant: String) {
        clock.now = Instant.parse(instant)
    }

    private fun task(title: String, assignee: Long? = null, dueOn: String? = null) =
        """{"title":"$title","assigneeMemberId":$assignee,"dueOn":${dueOn?.let { "\"$it\"" } ?: "null"}}"""

    private fun chore(rotation: List<Long>, frequency: String = "WEEKLY", start: String = "2027-01-04", title: String = "Çöpü çıkar") =
        """{"title":"$title","frequency":"$frequency","startDate":"$start","rotation":$rotation}"""

    private fun ApiFlowTest.Client.openTasks(path: String, query: String = ""): List<Map<*, *>> =
        (call("GET", "$path?size=100$query").andExpect { status { isOk() } }.body()["items"] as List<*>).map { it as Map<*, *> }

    private fun Map<*, *>.assigneeName() = (this["assignee"] as Map<*, *>?)?.get("name")

    // --- one-off tasks ---

    @Test
    fun `a task can be assigned, done by anyone, and reopened by whoever did it`() {
        val h = House()
        val id = h.ceyda.add(h.tasks, task("Perdeyi tak", assignee = h.a, dueOn = "2027-01-10"))

        assertEquals(1, h.ali.openTasks(h.tasks, "&mine=true").size)
        assertEquals(0, h.ayse.openTasks(h.tasks, "&mine=true").size)

        h.ayse.call("POST", "${h.tasks}/$id/complete").andExpect {
            jsonPath("$.status") { value("DONE") }
            jsonPath("$.completedBy.name") { value("Ayşe") }
        }
        h.ayse.call("POST", "${h.tasks}/$id/complete").andExpectError(409, "This task is already done")
        h.ali.call("POST", "${h.tasks}/$id/reopen").andExpectError(403, "Only the person who added this or a group admin can change it")
        h.ayse.call("POST", "${h.tasks}/$id/reopen").andExpect {
            jsonPath("$.status") { value("OPEN") }
            jsonPath("$.completedBy") { value(nullValue()) }
        }
    }

    @Test
    fun `open tasks are listed soonest first, tasks without a date last`() {
        val h = House()
        h.ceyda.add(h.tasks, task("Later", dueOn = "2027-01-20"))
        h.ceyda.add(h.tasks, task("Someday"))
        h.ceyda.add(h.tasks, task("Soon", dueOn = "2027-01-05"))

        h.ali.call("GET", h.tasks).andExpect { jsonPath("$.items[*].title") { value(contains("Soon", "Later", "Someday")) } }
    }

    @Test
    fun `who may edit a task, and what a task may contain`() {
        val h = House()
        val outsider = newUser()
        val outsiderMember = outsider.memberIdOf(outsider.createGroup(), outsider.id)
        val id = h.ceyda.add(h.tasks, task("Bulaşık", assignee = h.a))

        h.ayse.call("PUT", "${h.tasks}/$id", task("Mine now")).andExpectError(403, "Only the person who added this or a group admin can change it")
        // The assignee may hand the task over (this is how turns are swapped).
        h.ali.call("PUT", "${h.tasks}/$id", task("Bulaşık", assignee = h.y)).andExpect { jsonPath("$.assignee.name") { value("Ayşe") } }

        h.ceyda.call("PUT", "${h.tasks}/$id", task("Bulaşık", assignee = outsiderMember))
            .andExpectError(400, "The assignee must be a member of this group")
        h.ceyda.call("POST", h.tasks, task("  ")).andExpectError(400, "Title must be 1-100 characters")
        h.ceyda.call("POST", h.tasks, task("x", dueOn = "2099-01-01"))
            .andExpectError(400, "Date must be within the last 5 years and at most 1 year ahead")
        outsider.call("GET", h.tasks).andExpectError(404, "Group not found")

        h.ceyda.call("POST", "${h.tasks}/$id/complete").andExpect { status { isOk() } }
        h.ceyda.call("PUT", "${h.tasks}/$id", task("Bulaşık")).andExpectError(409, "Only open tasks can be edited")
    }

    @Test
    fun `tasks of someone who leaves become free for anyone`() {
        val h = House()
        val id = h.ceyda.add(h.tasks, task("Perdeyi tak", assignee = h.a))
        h.ali.call("POST", "/groups/${h.groupId}/leave").andExpect { status { isNoContent() } }

        h.ceyda.call("GET", "${h.tasks}/$id").andExpect { jsonPath("$.assignee") { value(nullValue()) } }
    }

    // --- chores ---

    @Test
    fun `a weekly chore rotates, and a turn nobody did becomes missed`() {
        val h = House()
        h.ceyda.call("POST", h.chores, chore(listOf(h.c, h.a, h.y))).andExpect {
            status { isCreated() }
            jsonPath("$.nextUp.name") { value("Ali") } // Ceyda's task was created right away
            jsonPath("$.nextDueOn") { value("2027-01-11") }
        }
        val first = h.ceyda.openTasks(h.tasks).single()
        assertEquals("Ceyda", first.assigneeName())
        h.ceyda.call("POST", "${h.tasks}/${first["id"]}/complete").andExpect { status { isOk() } }

        setNow("2027-01-11T09:00:00Z")
        assertEquals(1, runner.runDue())
        assertEquals(0, runner.runDue(), "running twice creates nothing new")
        assertEquals("Ali", h.ceyda.openTasks(h.tasks).single().assigneeName())

        // Ali never takes the trash out. A week later his task is missed and it's Ayşe's turn.
        setNow("2027-01-18T09:00:00Z")
        assertEquals(1, runner.runDue())
        assertEquals("Ayşe", h.ceyda.openTasks(h.tasks).single().assigneeName())
        h.ceyda.call("GET", "${h.tasks}?status=MISSED").andExpect { jsonPath("$.items[0].assignee.name") { value("Ali") } }

        h.ceyda.call("GET", "${h.tasks}/stats").andExpect {
            jsonPath("$[*].member.name") { value(contains("Ceyda", "Ayşe", "Ali")) }
            jsonPath("$[*].done") { value(contains(1, 0, 0)) }
            jsonPath("$[*].missed") { value(contains(0, 0, 1)) }
        }
    }

    @Test
    fun `mine means assigned to me, done by me, or missed by me`() {
        val h = House()
        h.ceyda.add(h.chores, chore(listOf(h.c, h.a, h.y)))
        val ceydasTask = h.ceyda.openTasks(h.tasks).single()["id"]
        h.ayse.call("POST", "${h.tasks}/$ceydasTask/complete").andExpect { status { isOk() } } // Ayşe helps out
        setNow("2027-01-11T09:00:00Z")
        runner.runDue() // Ali's turn...
        setNow("2027-01-18T09:00:00Z")
        runner.runDue() // ...missed; now Ayşe's

        assertEquals(1, h.ayse.openTasks(h.tasks, "&mine=true").size)
        assertEquals(0, h.ceyda.openTasks(h.tasks, "&mine=true").size)
        h.ayse.call("GET", "${h.tasks}?status=DONE&mine=true").andExpect { jsonPath("$.items.length()") { value(1) } }
        h.ceyda.call("GET", "${h.tasks}?status=DONE&mine=true").andExpect { jsonPath("$.items.length()") { value(0) } }
        h.ali.call("GET", "${h.tasks}?status=MISSED&mine=true").andExpect { jsonPath("$.items.length()") { value(1) } }
        h.ayse.call("GET", "${h.tasks}?status=MISSED&mine=true").andExpect { jsonPath("$.items.length()") { value(0) } }
    }

    @Test
    fun `after a few days without a run, only today's task is created`() {
        val h = House()
        h.ceyda.add(h.chores, chore(listOf(h.c, h.a), frequency = "DAILY", title = "Bulaşık"))

        setNow("2027-01-08T09:00:00Z") // four days later
        assertEquals(1, runner.runDue())
        val open = h.ceyda.openTasks(h.tasks).single()
        assertEquals("2027-01-08", open["dueOn"])
        assertEquals("Ali", open.assigneeName())
        h.ceyda.call("GET", "${h.tasks}?status=MISSED").andExpect { jsonPath("$.items[*].dueOn") { value(contains("2027-01-04")) } }
    }

    @Test
    fun `members who left are skipped, and a chore with nobody left waits`() {
        val h = House()
        h.ceyda.add(h.chores, chore(listOf(h.c, h.a, h.y)))
        val lonely = h.ceyda.add(h.chores, chore(listOf(h.a), start = "2027-01-05", title = "Ali's plants"))
        h.ali.call("POST", "/groups/${h.groupId}/leave").andExpect { status { isNoContent() } }

        setNow("2027-01-11T09:00:00Z")
        assertEquals(1, runner.runDue()) // the trash; the plants chore has nobody left
        assertEquals(listOf("Ayşe"), h.ceyda.openTasks(h.tasks, "&mine=false").filter { it["title"] == "Çöpü çıkar" }.map { it.assigneeName() })

        h.ceyda.call("GET", "${h.chores}/$lonely").andExpect { jsonPath("$.paused") { value(true) } }
        h.ceyda.call("POST", "${h.chores}/$lonely/resume")
            .andExpectError(409, "Nobody in this chore's rotation is in the group any more; edit the rotation first")
        h.ceyda.call("PUT", "${h.chores}/$lonely", chore(listOf(h.y), start = "2027-01-05", title = "Plants")).andExpect { status { isOk() } }
        h.ceyda.call("POST", "${h.chores}/$lonely/resume").andExpect {
            jsonPath("$.paused") { value(false) }
            jsonPath("$.nextDueOn") { value("2027-01-12") } // the chore runs on Tuesdays; tomorrow is the next one
        }
    }

    @Test
    fun `changing the rotation keeps whoever is next`() {
        val h = House()
        val id = h.ceyda.add(h.chores, chore(listOf(h.c, h.a, h.y)))

        h.ceyda.call("PUT", "${h.chores}/$id", chore(listOf(h.y, h.a))).andExpect { jsonPath("$.nextUp.name") { value("Ali") } }
        h.ceyda.call("PUT", "${h.chores}/$id", chore(listOf(h.y, h.c))).andExpect { jsonPath("$.nextUp.name") { value("Ayşe") } }
    }

    @Test
    fun `deleting a chore removes its open task and keeps the history`() {
        val h = House()
        val id = h.ceyda.add(h.chores, chore(listOf(h.c, h.a)))
        h.ceyda.call("POST", "${h.tasks}/${h.ceyda.openTasks(h.tasks).single()["id"]}/complete").andExpect { status { isOk() } }
        setNow("2027-01-11T09:00:00Z")
        runner.runDue()

        h.ceyda.call("DELETE", "${h.chores}/$id").andExpect { status { isNoContent() } }
        entityManager.flush()
        entityManager.clear()
        assertEquals(0, h.ceyda.openTasks(h.tasks).size)
        h.ceyda.call("GET", "${h.tasks}?status=DONE").andExpect {
            jsonPath("$.items.length()") { value(1) }
            jsonPath("$.items[0].choreId") { value(nullValue()) }
        }
    }

    @Test
    fun `chore permissions and validation`() {
        val h = House()
        val outsider = newUser()
        val outsiderMember = outsider.memberIdOf(outsider.createGroup(), outsider.id)
        val id = h.ceyda.add(h.chores, chore(listOf(h.c, h.a)))

        h.ayse.call("PUT", "${h.chores}/$id", chore(listOf(h.y))).andExpectError(403, "Only the person who added this or a group admin can change it")
        h.ceyda.call("PUT", "${h.chores}/$id", chore(listOf(h.c), frequency = "DAILY"))
            .andExpectError(400, "Frequency and start date can't be changed; create a new chore instead")
        h.ceyda.call("POST", h.chores, chore(listOf(h.c, h.c))).andExpectError(400, "A person can be in the rotation only once")
        h.ceyda.call("POST", h.chores, chore(listOf(h.c, outsiderMember)))
            .andExpectError(400, "Everyone in the rotation must be a member of this group")
        h.ceyda.call("POST", h.chores, chore(emptyList())).andExpectError(400, "Choose who takes turns")
        h.ceyda.call("POST", h.chores, chore(listOf(h.c), start = "2026-11-01"))
            .andExpectError(400, "Start date can't be more than 31 days in the past")
    }

    @Test
    fun `the database refuses a second task for the same chore occurrence`() {
        val h = House()
        h.ceyda.add(h.chores, chore(listOf(h.c)))
        val first = taskRepository.findAll().first { it.groupId == h.groupId }
        val duplicate = Task(first.groupId, first.title, null, first.assigneeMember, first.dueOn, first.createdByMember, Instant.now()).apply {
            choreId = first.choreId
            choreOccurrence = first.choreOccurrence
        }
        assertFailsWith<DataIntegrityViolationException> { taskRepository.saveAndFlush(duplicate) }
    }
}
