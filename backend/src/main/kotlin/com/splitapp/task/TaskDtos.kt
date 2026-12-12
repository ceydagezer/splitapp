package com.splitapp.task

import com.splitapp.group.MAX_GROUP_MEMBERS
import com.splitapp.group.MemberRef
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant
import java.time.LocalDate

// --- requests ---

// Used for creating and for editing (PUT replaces all four fields).
// assigneeMemberId = null: anyone can do it. dueOn = null: no deadline.
class TaskRequest(
    title: String,
    note: String? = null,
    val assigneeMemberId: Long? = null,
    val dueOn: LocalDate? = null,
) {
    @NotBlank(message = TITLE_MESSAGE)
    @Size(max = 100, message = TITLE_MESSAGE)
    val title: String = title.trim()

    @Size(max = 500, message = "Note can be at most 500 characters")
    val note: String? = note?.trim()?.ifEmpty { null }
}

// Example, trash every Monday from 4 January, Ceyda first:
// {"title":"Çöpü çıkar","frequency":"WEEKLY","startDate":"2027-01-04","rotation":[1,2,3]}
// frequency and startDate are fixed once the chore exists (like bills).
class ChoreRequest(
    title: String,
    note: String? = null,
    val frequency: ChoreFrequency,
    val startDate: LocalDate,
    // Member ids in the order they take turns.
    @field:Size(min = 1, max = MAX_GROUP_MEMBERS, message = "Choose who takes turns")
    val rotation: List<Long>,
) {
    @NotBlank(message = TITLE_MESSAGE)
    @Size(max = 100, message = TITLE_MESSAGE)
    val title: String = title.trim()

    @Size(max = 500, message = "Note can be at most 500 characters")
    val note: String? = note?.trim()?.ifEmpty { null }
}

// --- responses ---

data class TaskResponse(
    val id: Long,
    val title: String,
    val note: String?,
    val status: TaskStatus,
    val dueOn: LocalDate?,
    val assignee: MemberRef?,
    val completedBy: MemberRef?,
    val completedAt: Instant?,
    // The chore that created this task; null for tasks added by hand.
    val choreId: Long?,
    val createdBy: MemberRef,
    val createdAt: Instant,
)

data class ChoreResponse(
    val id: Long,
    val title: String,
    val note: String?,
    val frequency: ChoreFrequency,
    val startDate: LocalDate,
    val nextDueOn: LocalDate,
    // Everyone in turn order; members who left are skipped when their turn comes.
    val rotation: List<MemberRef>,
    // Who gets the next task (the first active member from next_turn on); null if nobody is active.
    val nextUp: MemberRef?,
    val paused: Boolean,
    val createdBy: MemberRef,
    val createdAt: Instant,
)

// The scoreboard: how many tasks each member finished, and how many of their chore turns they missed.
data class TaskStatsLine(val member: MemberRef, val done: Long, val missed: Long)

const val TITLE_MESSAGE = "Title must be 1-100 characters"
const val MAX_CHORES_PER_GROUP = 100
