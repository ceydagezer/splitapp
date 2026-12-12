package com.splitapp.task

import com.splitapp.group.GroupMemberRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

// Turns due chore occurrences into tasks, with the same exactly-once protection as recurring bills
// (row lock, re-check after locking, UNIQUE (chore_id, chore_occurrence)); see RecurringBillRunner.
//
// One difference from bills: missed occurrences are NOT created afterwards. If the server was down
// for three days, a daily chore gets one task for today, not three: yesterday's dishes can't be done
// any more. For the same reason, a task still open when the next one is due becomes MISSED.
@Component
class ChoreRunner(
    private val choreRepository: ChoreRepository,
    private val turnRepository: ChoreTurnRepository,
    private val taskRepository: TaskRepository,
    private val memberRepository: GroupMemberRepository,
    transactionManager: PlatformTransactionManager,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val transactions = TransactionTemplate(transactionManager)

    fun runDue(): Int {
        val now = clock.instant()
        val candidates = choreRepository.findDueIds(LocalDate.ofInstant(now, ZoneOffset.UTC).plusDays(1))
        var created = 0
        for (choreId in candidates) {
            try {
                created += transactions.execute { choreRepository.lockById(choreId)?.let { createDue(it, now) } ?: 0 } ?: 0
            } catch (e: Exception) {
                log.error("Chore {} could not be processed", choreId, e)
            }
        }
        return created
    }

    // Creates the task for the latest due occurrence, if there is one. Returns 1 or 0.
    // Runs in the caller's transaction; the chore must be locked or brand new.
    fun createDue(chore: Chore, now: Instant = clock.instant()): Int {
        if (chore.paused) return 0
        val today = LocalDate.ofInstant(now, ZoneId.of(chore.timeZone))
        if (chore.nextDueOn.isAfter(today)) return 0

        // Jump over occurrences that are already in the past: only the latest due one becomes a task.
        var n = chore.occurrencesCreated
        while (!chore.frequency.occurrence(chore.startDate, n + 1).isAfter(today)) n++

        val choreId = checkNotNull(chore.id)
        taskRepository.findByChoreIdAndStatus(choreId, TaskStatus.OPEN).forEach { it.status = TaskStatus.MISSED }

        // Whose turn: the first *active* member from next_turn on. Members who left are skipped.
        // Locked like expenses, so nobody leaves while a task is being given to them.
        val turns = turnRepository.findByChoreIdOrderByPosition(choreId)
        val members = memberRepository.lockAllForGroup(chore.groupId).associateBy { it.id }
        val position = turns.indices.map { (chore.nextTurn + it) % turns.size }
            .firstOrNull { members[turns[it].memberId]?.active == true }
        if (position == null) {
            // Everyone in the rotation has left; wait until someone edits the rotation.
            chore.paused = true
            return 0
        }

        taskRepository.save(
            Task(
                groupId = chore.groupId,
                title = chore.title,
                note = chore.note,
                assigneeMember = turns[position].memberId,
                dueOn = chore.frequency.occurrence(chore.startDate, n),
                createdByMember = chore.createdByMember,
                createdAt = now,
            ).apply {
                this.choreId = choreId
                choreOccurrence = n
            },
        )
        chore.nextTurn = (position + 1) % turns.size
        chore.moveTo(n + 1)
        return 1
    }
}

// Same schedule and switch as RecurringBillScheduler.
@Component
@ConditionalOnProperty(name = ["splitapp.billing.scheduler-enabled"], havingValue = "true", matchIfMissing = true)
class ChoreScheduler(private val runner: ChoreRunner) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1H")
    fun run() {
        val created = runner.runDue()
        if (created > 0) log.info("Created {} tasks from chores", created)
    }
}
