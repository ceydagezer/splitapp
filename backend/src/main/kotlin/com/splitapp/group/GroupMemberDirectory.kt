package com.splitapp.group

import com.splitapp.user.UserRepository
import org.springframework.stereotype.Component

// Display names for everyone who was ever in a group, keyed by member id. Includes members who left
// (old expenses still show them) and deleted accounts ("Deleted user"). Two queries per call,
// however many members there are.
@Component
class GroupMemberDirectory(
    private val memberRepository: GroupMemberRepository,
    private val userRepository: UserRepository,
) {
    fun names(groupId: Long): Map<Long, String> {
        val members = memberRepository.findByGroupIdOrderByJoinedAt(groupId)
        val users = userRepository.findAllById(members.mapNotNull { it.userId }).associateBy { it.id }
        return members.associate { m ->
            checkNotNull(m.id) to (m.userId?.let { users[it]?.name } ?: GroupService.DELETED_USER_NAME)
        }
    }
}

// A person inside a group, as other modules show them: "paid by Ceyda", "assigned to Ali".
data class MemberRef(val memberId: Long, val name: String)

// Published whenever a membership stops being active: leaving, being removed, or deleting the account.
// Runs inside that transaction (plain @EventListener), so listeners' changes commit or roll back with it.
data class MemberDeactivatedEvent(val groupId: Long, val memberId: Long)

// Lets other modules veto a member leaving a group, without the group module knowing about them.
// Example: the finance module says "settle your debts first". GroupService receives every bean
// that implements this interface and asks each one before letting someone leave.
fun interface MembershipExitCheck {
    // Throws an ApiException (e.g. 409) when the member may not leave yet.
    fun checkCanLeave(member: GroupMember)
}
