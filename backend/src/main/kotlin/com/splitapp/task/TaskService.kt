package com.splitapp.task

import com.splitapp.common.BadRequestException
import com.splitapp.common.ConflictException
import com.splitapp.common.LIMIT_WINDOW
import com.splitapp.common.NotFoundException
import com.splitapp.common.PageResponse
import com.splitapp.common.pageRequest
import com.splitapp.common.requireSensibleDate
import com.splitapp.common.requireUnderHourlyLimit
import com.splitapp.group.GroupAccess
import com.splitapp.group.GroupMember
import com.splitapp.group.GroupMemberDirectory
import com.splitapp.group.GroupMemberRepository
import com.splitapp.group.MemberDeactivatedEvent
import com.splitapp.group.MemberRef
import com.splitapp.group.MemberStatus
import com.splitapp.group.requireCanChange
import org.springframework.context.event.EventListener
import org.springframework.data.domain.Slice
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.LocalDate

// Permissions: every member can see tasks, add them and mark any task done (often someone else does
// the dishes). Editing is for the person who added the task, its assignee, or a group owner/admin.
@Service
class TaskService(
    private val taskRepository: TaskRepository,
    private val memberRepository: GroupMemberRepository,
    private val directory: GroupMemberDirectory,
    private val access: GroupAccess,
    private val clock: Clock,
) {

    @Transactional
    fun create(groupId: Long, userId: Long, request: TaskRequest): TaskResponse {
        val me = access.requireMember(groupId, userId)
        request.dueOn?.let { requireSensibleDate(it, clock) }
        requireUnderHourlyLimit(
            taskRepository.countByCreatedByMemberAndChoreIdIsNullAndCreatedAtAfter(checkNotNull(me.id), clock.instant().minus(LIMIT_WINDOW)),
        )
        request.assigneeMemberId?.let { requireActiveMember(groupId, it) }
        val task = taskRepository.save(
            Task(groupId, request.title, request.note, request.assigneeMemberId, request.dueOn, checkNotNull(me.id), clock.instant()),
        )
        return task.toResponse(directory.names(groupId))
    }

    // OPEN (default): soonest due first. DONE: most recently finished first. MISSED: most recent due date first.
    // mine = open tasks assigned to me / tasks I finished / turns I missed.
    @Transactional(readOnly = true)
    fun list(groupId: Long, userId: Long, status: TaskStatus, mine: Boolean, page: Int, size: Int): PageResponse<TaskResponse> {
        val me = checkNotNull(access.requireMember(groupId, userId).id)
        val pageable = pageRequest(page, size)
        val slice: Slice<Task> = when (status) {
            TaskStatus.OPEN ->
                if (mine) taskRepository.findOpenAssignedTo(groupId, me, pageable) else taskRepository.findOpen(groupId, pageable)
            TaskStatus.DONE ->
                if (mine) {
                    taskRepository.findByGroupIdAndStatusAndCompletedByMemberOrderByCompletedAtDescIdDesc(groupId, status, me, pageable)
                } else {
                    taskRepository.findByGroupIdAndStatusOrderByCompletedAtDescIdDesc(groupId, status, pageable)
                }
            TaskStatus.MISSED ->
                if (mine) {
                    taskRepository.findByGroupIdAndStatusAndAssigneeMemberOrderByDueOnDescIdDesc(groupId, status, me, pageable)
                } else {
                    taskRepository.findByGroupIdAndStatusOrderByDueOnDescIdDesc(groupId, status, pageable)
                }
        }
        val names = directory.names(groupId)
        return PageResponse(slice.content.map { it.toResponse(names) }, slice.number, slice.hasNext())
    }

    @Transactional(readOnly = true)
    fun get(groupId: Long, userId: Long, taskId: Long): TaskResponse {
        access.requireMember(groupId, userId)
        return findTask(groupId, taskId).toResponse(directory.names(groupId))
    }

    // Also how a turn is swapped: Ali's chore task can be reassigned to Ayşe.
    @Transactional
    fun update(groupId: Long, userId: Long, taskId: Long, request: TaskRequest): TaskResponse {
        val me = access.requireMember(groupId, userId)
        val task = findTask(groupId, taskId)
        requireCanEdit(task, me)
        if (task.status != TaskStatus.OPEN) throw ConflictException("Only open tasks can be edited")
        request.dueOn?.let { requireSensibleDate(it, clock) }
        request.assigneeMemberId?.takeIf { it != task.assigneeMember }?.let { requireActiveMember(groupId, it) }

        task.title = request.title
        task.note = request.note
        task.assigneeMember = request.assigneeMemberId
        task.dueOn = request.dueOn
        return task.toResponse(directory.names(groupId))
    }

    // Any member may tick a task off, including a missed one done late. It's recorded who did it.
    @Transactional
    fun complete(groupId: Long, userId: Long, taskId: Long): TaskResponse {
        val me = access.requireMember(groupId, userId)
        val task = findTask(groupId, taskId)
        if (task.status == TaskStatus.DONE) throw ConflictException("This task is already done")
        task.status = TaskStatus.DONE
        task.completedByMember = me.id
        task.completedAt = clock.instant()
        return task.toResponse(directory.names(groupId))
    }

    // Undo "done", e.g. after a mis-tap. Only the person who ticked it off, or an owner/admin, so
    // nobody can quietly erase someone else's work from the scoreboard.
    @Transactional
    fun reopen(groupId: Long, userId: Long, taskId: Long): TaskResponse {
        val me = access.requireMember(groupId, userId)
        val task = findTask(groupId, taskId)
        if (task.status != TaskStatus.DONE) throw ConflictException("Only finished tasks can be reopened")
        requireCanChange(checkNotNull(task.completedByMember), me)
        task.status = TaskStatus.OPEN
        task.completedByMember = null
        task.completedAt = null
        return task.toResponse(directory.names(groupId))
    }

    @Transactional
    fun delete(groupId: Long, userId: Long, taskId: Long) {
        val me = access.requireMember(groupId, userId)
        val task = findTask(groupId, taskId)
        requireCanChange(task.createdByMember, me)
        taskRepository.delete(task)
    }

    // The scoreboard for the last `days` days: active members, plus anyone who left but still has points.
    @Transactional(readOnly = true)
    fun stats(groupId: Long, userId: Long, days: Int): List<TaskStatsLine> {
        access.requireMember(groupId, userId)
        val period = days.coerceIn(1, 365).toLong()
        val now = clock.instant()
        val done = taskRepository.doneSince(groupId, now.minus(Duration.ofDays(period))).associate { it.memberId to it.count }
        val missed = taskRepository.missedSince(groupId, LocalDate.now(clock).minusDays(period)).associate { it.memberId to it.count }
        val active = memberRepository.findByGroupIdAndStatusOrderByJoinedAt(groupId, MemberStatus.ACTIVE).mapNotNull { it.id }
        val names = directory.names(groupId)
        return (active + done.keys + missed.keys).distinct()
            .map { id -> TaskStatsLine(MemberRef(id, names.getValue(id)), done[id] ?: 0, missed[id] ?: 0) }
            .sortedWith(compareByDescending<TaskStatsLine> { it.done }.thenBy { it.missed })
    }

    // Someone left the group (or was removed, or deleted their account): their open tasks are now
    // free for anyone. Runs inside the leaving transaction (see MemberDeactivatedEvent).
    @EventListener
    fun onMemberDeactivated(event: MemberDeactivatedEvent) {
        taskRepository.findByGroupIdAndAssigneeMemberAndStatus(event.groupId, event.memberId, TaskStatus.OPEN)
            .forEach { it.assigneeMember = null }
    }

    // Locked like expenses (see ExpenseSplitter): nobody leaves while a task is being given to them.
    private fun requireActiveMember(groupId: Long, memberId: Long) {
        val member = memberRepository.lockAllForGroup(groupId).firstOrNull { it.id == memberId }
        if (member?.active != true) throw BadRequestException("The assignee must be a member of this group")
    }

    private fun requireCanEdit(task: Task, me: GroupMember) {
        if (task.assigneeMember != me.id) requireCanChange(task.createdByMember, me)
    }

    private fun findTask(groupId: Long, taskId: Long): Task =
        taskRepository.findByIdAndGroupId(taskId, groupId) ?: throw NotFoundException("Task not found")
}

internal fun Task.toResponse(names: Map<Long, String>): TaskResponse {
    fun ref(memberId: Long?) = memberId?.let { MemberRef(it, names.getValue(it)) }
    return TaskResponse(
        id = checkNotNull(id),
        title = title,
        note = note,
        status = status,
        dueOn = dueOn,
        assignee = ref(assigneeMember),
        completedBy = ref(completedByMember),
        completedAt = completedAt,
        choreId = choreId,
        createdBy = checkNotNull(ref(createdByMember)),
        createdAt = createdAt,
    )
}
