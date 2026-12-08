package com.splitapp.group

import com.splitapp.account.AccountDeletingEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

// Runs inside the account-deletion transaction (a plain @EventListener is called synchronously),
// so if anything here fails, the whole deletion is rolled back and nothing is half-deleted.
@Component
class GroupAccountDeletionListener(private val groupService: GroupService) {

    @EventListener
    fun onAccountDeleting(event: AccountDeletingEvent) = groupService.removeDeletedUser(event.userId)
}
