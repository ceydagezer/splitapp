package com.splitapp.task

import com.splitapp.common.BadRequestException
import com.splitapp.common.ConflictException
import com.splitapp.common.NotFoundException
import com.splitapp.group.GroupAccess
import com.splitapp.group.GroupMemberDirectory
import com.splitapp.group.GroupMemberRepository
import com.splitapp.group.MemberRef
import com.splitapp.group.MemberStatus
import com.splitapp.group.requireCanChange
import com.splitapp.user.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

// Same permissions as bills: any member may set up a chore; its creator or an owner/admin may change it.
@Service
class ChoreService(
    private val choreRepository: ChoreRepository,
    private val turnRepository: ChoreTurnRepository,
    private val taskRepository: TaskRepository,
    private val memberRepository: GroupMemberRepository,
    private val userRepository: UserRepository,
    private val runner: ChoreRunner,
    private val directory: GroupMemberDirectory,
    private val access: GroupAccess,
    private val clock: Clock,
) {

    @Transactional
    fun create(groupId: Long, userId: Long, request: ChoreRequest): ChoreResponse {
        val me = access.requireMember(groupId, userId)
        val timeZone = userRepository.findById(userId).orElseThrow().timeZone
        val today = LocalDate.now(clock.withZone(ZoneId.of(timeZone)))
        if (request.startDate.isBefore(today.minusDays(MAX_DAYS_IN_PAST))) {
            throw BadRequestException("Start date can't be more than $MAX_DAYS_IN_PAST days in the past")
        }
        if (request.startDate.isAfter(today.plusYears(1))) throw BadRequestException("Start date can be at most 1 year ahead")
        if (choreRepository.countByGroupId(groupId) >= MAX_CHORES_PER_GROUP) {
            throw ConflictException("A group can have at most $MAX_CHORES_PER_GROUP chores")
        }
        requireRotation(groupId, request.rotation)

        val chore = choreRepository.save(
            Chore(groupId, request.title, request.note, request.frequency, request.startDate, timeZone, checkNotNull(me.id), clock.instant()),
        )
        saveRotation(checkNotNull(chore.id), request.rotation)
        // A chore that starts today gets its first task right away.
        runner.createDue(chore)
        return toResponses(groupId, listOf(chore)).single()
    }

    @Transactional(readOnly = true)
    fun list(groupId: Long, userId: Long): List<ChoreResponse> {
        access.requireMember(groupId, userId)
        return toResponses(groupId, choreRepository.findByGroupIdOrderByTitle(groupId))
    }

    @Transactional(readOnly = true)
    fun get(groupId: Long, userId: Long, choreId: Long): ChoreResponse {
        access.requireMember(groupId, userId)
        val chore = choreRepository.findByIdAndGroupId(choreId, groupId) ?: throw NotFoundException("Chore not found")
        return toResponses(groupId, listOf(chore)).single()
    }

    // Changes the title, note and rotation of future tasks. The task already open keeps its assignee
    // (reassign it through the task itself to swap a turn).
    @Transactional
    fun update(groupId: Long, userId: Long, choreId: Long, request: ChoreRequest): ChoreResponse {
        val chore = lockForChange(groupId, userId, choreId)
        if (request.frequency != chore.frequency || request.startDate != chore.startDate) {
            throw BadRequestException("Frequency and start date can't be changed; create a new chore instead")
        }
        requireRotation(groupId, request.rotation)

        // Whoever was next stays next if they are still in the rotation; otherwise start from the top.
        val oldTurns = turnRepository.findByChoreIdOrderByPosition(choreId)
        val nextMember = oldTurns.getOrNull(chore.nextTurn)?.memberId
        turnRepository.deleteAll(oldTurns)
        turnRepository.flush() // same delete-before-insert reason as in ExpenseService.update
        saveRotation(choreId, request.rotation)

        chore.title = request.title
        chore.note = request.note
        chore.nextTurn = request.rotation.indexOf(nextMember).coerceAtLeast(0)
        chore.updatedAt = clock.instant()
        return toResponses(groupId, listOf(chore)).single()
    }

    @Transactional
    fun pause(groupId: Long, userId: Long, choreId: Long): ChoreResponse {
        val chore = lockForChange(groupId, userId, choreId)
        chore.paused = true
        return toResponses(groupId, listOf(chore)).single()
    }

    // Continues from today: turns that fell into the pause are skipped, not created afterwards.
    @Transactional
    fun resume(groupId: Long, userId: Long, choreId: Long): ChoreResponse {
        val chore = lockForChange(groupId, userId, choreId)
        if (chore.paused) {
            val memberIds = turnRepository.findByChoreIdOrderByPosition(choreId).map { it.memberId }
            if (memberRepository.findAllById(memberIds).none { it.active }) {
                throw ConflictException("Nobody in this chore's rotation is in the group any more; edit the rotation first")
            }
            chore.paused = false
            val today = LocalDate.now(clock.withZone(ZoneId.of(chore.timeZone)))
            var n = chore.occurrencesCreated
            while (chore.frequency.occurrence(chore.startDate, n).isBefore(today)) n++
            chore.moveTo(n)
            runner.createDue(chore)
        }
        return toResponses(groupId, listOf(chore)).single()
    }

    // The open task goes with it (nobody needs to do it any more); finished and missed tasks stay in
    // the history and on the scoreboard (their chore_id becomes NULL).
    @Transactional
    fun delete(groupId: Long, userId: Long, choreId: Long) {
        val chore = lockForChange(groupId, userId, choreId)
        taskRepository.deleteAll(taskRepository.findByChoreIdAndStatus(choreId, TaskStatus.OPEN))
        choreRepository.delete(chore)
    }

    private fun requireRotation(groupId: Long, rotation: List<Long>) {
        if (rotation.distinct().size != rotation.size) throw BadRequestException("A person can be in the rotation only once")
        val members = memberRepository.lockAllForGroup(groupId).associateBy { it.id }
        if (rotation.any { members[it]?.active != true }) {
            throw BadRequestException("Everyone in the rotation must be a member of this group")
        }
    }

    private fun saveRotation(choreId: Long, rotation: List<Long>) {
        turnRepository.saveAll(rotation.mapIndexed { position, memberId -> ChoreTurn(choreId, position, memberId) })
    }

    private fun lockForChange(groupId: Long, userId: Long, choreId: Long): Chore {
        val me = access.requireMember(groupId, userId)
        val chore = choreRepository.lockById(choreId)?.takeIf { it.groupId == groupId } ?: throw NotFoundException("Chore not found")
        requireCanChange(chore.createdByMember, me)
        return chore
    }

    private fun toResponses(groupId: Long, chores: List<Chore>): List<ChoreResponse> {
        if (chores.isEmpty()) return emptyList()
        val names = directory.names(groupId)
        fun ref(memberId: Long) = MemberRef(memberId, names.getValue(memberId))
        val active = memberRepository.findByGroupIdAndStatusOrderByJoinedAt(groupId, MemberStatus.ACTIVE).mapNotNull { it.id }.toSet()
        val turns = turnRepository.findByChoreIdInOrderByPosition(chores.mapNotNull { it.id }).groupBy { it.choreId }
        return chores.map { chore ->
            val rotation = turns[chore.id].orEmpty()
            val nextUp = rotation.indices.map { rotation[(chore.nextTurn + it) % rotation.size] }.firstOrNull { it.memberId in active }
            ChoreResponse(
                id = checkNotNull(chore.id),
                title = chore.title,
                note = chore.note,
                frequency = chore.frequency,
                startDate = chore.startDate,
                nextDueOn = chore.nextDueOn,
                rotation = rotation.map { ref(it.memberId) },
                nextUp = nextUp?.let { ref(it.memberId) },
                paused = chore.paused,
                createdBy = ref(chore.createdByMember),
                createdAt = chore.createdAt,
            )
        }
    }

    companion object {
        const val MAX_DAYS_IN_PAST = 31L
    }
}
