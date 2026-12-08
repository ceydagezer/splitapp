package com.splitapp.user

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import java.time.LocalTime

// Notification categories the user can switch off, quiet hours, and privacy choices.
@Embeddable
class Preferences(
    @Column(name = "notify_expenses", nullable = false)
    var notifyExpenses: Boolean = true,

    @Column(name = "notify_payments", nullable = false)
    var notifyPayments: Boolean = true,

    @Column(name = "notify_tasks", nullable = false)
    var notifyTasks: Boolean = true,

    @Column(name = "notify_shopping", nullable = false)
    var notifyShopping: Boolean = true,

    @Column(name = "notify_invites", nullable = false)
    var notifyInvites: Boolean = true,

    // Both null = no quiet hours. The range may cross midnight (22:00 -> 07:00).
    @Column(name = "quiet_hours_start")
    var quietHoursStart: LocalTime? = null,

    @Column(name = "quiet_hours_end")
    var quietHoursEnd: LocalTime? = null,

    @Column(name = "show_email_to_groups", nullable = false)
    var showEmailToGroups: Boolean = false,
)
