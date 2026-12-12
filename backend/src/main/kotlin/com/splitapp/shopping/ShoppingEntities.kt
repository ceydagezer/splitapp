package com.splitapp.shopping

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

// The order here is the order of sections in the list (roughly the way through a Turkish market).
enum class ShoppingCategory { PRODUCE, BAKERY, DAIRY, MEAT, PANTRY, FROZEN, DRINKS, SNACKS, CLEANING, PERSONAL_CARE, OTHER }

enum class ShoppingStatus { NEEDED, BOUGHT }

@Entity
@Table(name = "shopping_items")
class ShoppingItem(
    @Column(name = "group_id", nullable = false)
    var groupId: Long,

    @Column(nullable = false, length = 100)
    var name: String,

    @Column(length = 30)
    var quantity: String?,

    @Column(length = 200)
    var note: String?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var category: ShoppingCategory,

    @Column(name = "added_by_member", nullable = false, updatable = false)
    var addedByMember: Long,

    @Column(name = "added_at", nullable = false, updatable = false)
    var addedAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    var status: ShoppingStatus = ShoppingStatus.NEEDED

    @Column(name = "bought_by_member")
    var boughtByMember: Long? = null

    @Column(name = "bought_at")
    var boughtAt: Instant? = null

    @Column(name = "expense_id")
    var expenseId: Long? = null
}

interface ShoppingItemRepository : JpaRepository<ShoppingItem, Long> {

    fun findByIdAndGroupId(id: Long, groupId: Long): ShoppingItem?

    fun findByGroupIdAndStatus(groupId: Long, status: ShoppingStatus): List<ShoppingItem>

    fun findByGroupIdAndStatusOrderByBoughtAtDescIdDesc(groupId: Long, status: ShoppingStatus, pageable: Pageable): Slice<ShoppingItem>

    fun countByGroupIdAndStatus(groupId: Long, status: ShoppingStatus): Long

    fun countByAddedByMemberAndAddedAtAfter(memberId: Long, after: Instant): Long

    // Same comparison as the unique index (lower(name)), so the friendly check and the database agree.
    @Query(
        "select i from ShoppingItem i where i.groupId = :groupId and lower(i.name) = lower(:name) " +
            "and i.status = com.splitapp.shopping.ShoppingStatus.NEEDED",
    )
    fun findNeededByName(groupId: Long, name: String): ShoppingItem?

    // Locks the items, in id order (see GroupMemberRepository.lockAllForGroup for why the order matters).
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from ShoppingItem i where i.groupId = :groupId and i.id in :ids order by i.id")
    fun lockByIds(groupId: Long, ids: Collection<Long>): List<ShoppingItem>
}
