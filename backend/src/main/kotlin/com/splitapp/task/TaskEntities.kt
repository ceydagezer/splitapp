package com.splitapp.task

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.LockModeType
import jakarta.persistence.Table
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Slice
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.Instant
import java.time.LocalDate

enum class TaskStatus { OPEN, DONE, MISSED }

enum class ChoreFrequency {
    DAILY, WEEKLY, MONTHLY;

    // Counted from the start date, like BillFrequency.
    fun occurrence(start: LocalDate, n: Int): LocalDate = when (this) {
        DAILY -> start.plusDays(n.toLong())
        WEEKLY -> start.plusWeeks(n.toLong())
        MONTHLY -> start.plusMonths(n.toLong())
    }
}

@Entity
@Table(name = "tasks")
class Task(
    @Column(name = "group_id", nullable = false)
    var groupId: Long,

    @Column(nullable = false, length = 100)
    var title: String,

    @Column(length = 500)
    var note: String?,

    @Column(name = "assignee_member")
    var assigneeMember: Long?,

    @Column(name = "due_on")
    var dueOn: LocalDate?,

    @Column(name = "created_by_member", nullable = false, updatable = false)
    var createdByMember: Long,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    var status: TaskStatus = TaskStatus.OPEN

    @Column(name = "completed_by_member")
    var completedByMember: Long? = null

    @Column(name = "completed_at")
    var completedAt: Instant? = null

    @Column(name = "chore_id", updatable = false)
    var choreId: Long? = null

    @Column(name = "chore_occurrence", updatable = false)
    var choreOccurrence: Int? = null
}

@Entity
@Table(name = "chores")
class Chore(
    @Column(name = "group_id", nullable = false)
    var groupId: Long,

    @Column(nullable = false, length = 100)
    var title: String,

    @Column(length = 500)
    var note: String?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    var frequency: ChoreFrequency,

    @Column(name = "start_date", nullable = false, updatable = false)
    var startDate: LocalDate,

    @Column(name = "time_zone", nullable = false, length = 50)
    var timeZone: String,

    @Column(name = "created_by_member", nullable = false, updatable = false)
    var createdByMember: Long,

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Column(name = "occurrences_created", nullable = false)
    var occurrencesCreated: Int = 0

    @Column(name = "next_due_on", nullable = false)
    var nextDueOn: LocalDate = startDate

    @Column(name = "next_turn", nullable = false)
    var nextTurn: Int = 0

    @Column(nullable = false)
    var paused: Boolean = false

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = createdAt

    fun moveTo(n: Int) {
        occurrencesCreated = n
        nextDueOn = frequency.occurrence(startDate, n)
    }
}

@Entity
@Table(name = "chore_rotation")
class ChoreTurn(
    @Column(name = "chore_id", nullable = false)
    var choreId: Long,

    @Column(nullable = false)
    var position: Int,

    @Column(name = "member_id", nullable = false)
    var memberId: Long,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
}

data class MemberCount(val memberId: Long, val count: Long)

interface TaskRepository : JpaRepository<Task, Long> {

    fun findByIdAndGroupId(id: Long, groupId: Long): Task?

    // Open tasks: soonest due first, tasks without a due date last.
    @Query(
        "select t from Task t where t.groupId = :groupId and t.status = com.splitapp.task.TaskStatus.OPEN " +
            "order by case when t.dueOn is null then 1 else 0 end, t.dueOn, t.id",
    )
    fun findOpen(groupId: Long, pageable: Pageable): Slice<Task>

    @Query(
        "select t from Task t where t.groupId = :groupId and t.status = com.splitapp.task.TaskStatus.OPEN " +
            "and t.assigneeMember = :memberId order by case when t.dueOn is null then 1 else 0 end, t.dueOn, t.id",
    )
    fun findOpenAssignedTo(groupId: Long, memberId: Long, pageable: Pageable): Slice<Task>

    // Finished or missed tasks: most recent first.
    fun findByGroupIdAndStatusOrderByCompletedAtDescIdDesc(groupId: Long, status: TaskStatus, pageable: Pageable): Slice<Task>

    fun findByGroupIdAndStatusOrderByDueOnDescIdDesc(groupId: Long, status: TaskStatus, pageable: Pageable): Slice<Task>

    // "mine" for finished tasks = the ones I did; for missed tasks = the turns I missed.
    fun findByGroupIdAndStatusAndCompletedByMemberOrderByCompletedAtDescIdDesc(
        groupId: Long,
        status: TaskStatus,
        completedByMember: Long,
        pageable: Pageable,
    ): Slice<Task>

    fun findByGroupIdAndStatusAndAssigneeMemberOrderByDueOnDescIdDesc(
        groupId: Long,
        status: TaskStatus,
        assigneeMember: Long,
        pageable: Pageable,
    ): Slice<Task>

    fun findByChoreIdAndStatus(choreId: Long, status: TaskStatus): List<Task>

    fun findByGroupIdAndAssigneeMemberAndStatus(groupId: Long, assigneeMember: Long, status: TaskStatus): List<Task>

    fun countByCreatedByMemberAndChoreIdIsNullAndCreatedAtAfter(memberId: Long, after: Instant): Long

    @Query(
        "select new com.splitapp.task.MemberCount(t.completedByMember, count(t)) from Task t " +
            "where t.groupId = :groupId and t.status = com.splitapp.task.TaskStatus.DONE and t.completedAt >= :since " +
            "group by t.completedByMember",
    )
    fun doneSince(groupId: Long, since: Instant): List<MemberCount>

    @Query(
        "select new com.splitapp.task.MemberCount(t.assigneeMember, count(t)) from Task t " +
            "where t.groupId = :groupId and t.status = com.splitapp.task.TaskStatus.MISSED and t.assigneeMember is not null " +
            "and t.dueOn >= :since group by t.assigneeMember",
    )
    fun missedSince(groupId: Long, since: LocalDate): List<MemberCount>
}

interface ChoreRepository : JpaRepository<Chore, Long> {

    fun findByIdAndGroupId(id: Long, groupId: Long): Chore?

    fun findByGroupIdOrderByTitle(groupId: Long): List<Chore>

    fun countByGroupId(groupId: Long): Long

    @Query("select c.id from Chore c where c.paused = false and c.nextDueOn <= :date order by c.id")
    fun findDueIds(date: LocalDate): List<Long>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Chore c where c.id = :id")
    fun lockById(id: Long): Chore?
}

interface ChoreTurnRepository : JpaRepository<ChoreTurn, Long> {

    fun findByChoreIdOrderByPosition(choreId: Long): List<ChoreTurn>

    fun findByChoreIdInOrderByPosition(choreIds: Collection<Long>): List<ChoreTurn>
}
