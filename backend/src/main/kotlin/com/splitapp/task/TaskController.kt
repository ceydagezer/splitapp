package com.splitapp.task

import com.splitapp.common.ApiTags
import com.splitapp.common.PageResponse
import com.splitapp.security.userId
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@Tag(name = ApiTags.TASKS)
@RestController
@RequestMapping("/groups/{groupId}/tasks")
class TaskController(private val taskService: TaskService) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @Valid @RequestBody request: TaskRequest): TaskResponse =
        taskService.create(groupId, jwt.userId(), request)

    // ?status=OPEN|DONE|MISSED (default OPEN) &page=0&size=20
    // &mine=true: open tasks assigned to me / tasks I finished / turns I missed
    @GetMapping
    fun list(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable groupId: Long,
        @RequestParam(defaultValue = "OPEN") status: TaskStatus,
        @RequestParam(defaultValue = "false") mine: Boolean,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): PageResponse<TaskResponse> = taskService.list(groupId, jwt.userId(), status, mine, page, size)

    // ?days=30
    @GetMapping("/stats")
    fun stats(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @RequestParam(defaultValue = "30") days: Int): List<TaskStatsLine> =
        taskService.stats(groupId, jwt.userId(), days)

    @GetMapping("/{taskId}")
    fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable taskId: Long): TaskResponse =
        taskService.get(groupId, jwt.userId(), taskId)

    @PutMapping("/{taskId}")
    fun update(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable groupId: Long,
        @PathVariable taskId: Long,
        @Valid @RequestBody request: TaskRequest,
    ): TaskResponse = taskService.update(groupId, jwt.userId(), taskId, request)

    @PostMapping("/{taskId}/complete")
    fun complete(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable taskId: Long): TaskResponse =
        taskService.complete(groupId, jwt.userId(), taskId)

    @PostMapping("/{taskId}/reopen")
    fun reopen(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable taskId: Long): TaskResponse =
        taskService.reopen(groupId, jwt.userId(), taskId)

    @DeleteMapping("/{taskId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable taskId: Long) =
        taskService.delete(groupId, jwt.userId(), taskId)
}

@Tag(name = ApiTags.CHORES)
@RestController
@RequestMapping("/groups/{groupId}/chores")
class ChoreController(private val choreService: ChoreService) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @Valid @RequestBody request: ChoreRequest): ChoreResponse =
        choreService.create(groupId, jwt.userId(), request)

    @GetMapping
    fun list(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long): List<ChoreResponse> =
        choreService.list(groupId, jwt.userId())

    @GetMapping("/{choreId}")
    fun get(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable choreId: Long): ChoreResponse =
        choreService.get(groupId, jwt.userId(), choreId)

    @PutMapping("/{choreId}")
    fun update(
        @AuthenticationPrincipal jwt: Jwt,
        @PathVariable groupId: Long,
        @PathVariable choreId: Long,
        @Valid @RequestBody request: ChoreRequest,
    ): ChoreResponse = choreService.update(groupId, jwt.userId(), choreId, request)

    @PostMapping("/{choreId}/pause")
    fun pause(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable choreId: Long): ChoreResponse =
        choreService.pause(groupId, jwt.userId(), choreId)

    @PostMapping("/{choreId}/resume")
    fun resume(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable choreId: Long): ChoreResponse =
        choreService.resume(groupId, jwt.userId(), choreId)

    @DeleteMapping("/{choreId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal jwt: Jwt, @PathVariable groupId: Long, @PathVariable choreId: Long) =
        choreService.delete(groupId, jwt.userId(), choreId)
}
