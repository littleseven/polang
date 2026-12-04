package com.mamba.picme.server.agent.hybrid

import com.mamba.picme.domain.chat.hybrid.ControlEvent
import com.mamba.picme.domain.chat.hybrid.ControlReject
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpointCodec
import com.mamba.picme.domain.chat.hybrid.HandoffReason
import com.mamba.picme.domain.chat.hybrid.OwnershipArbiter.Transition
import com.mamba.picme.domain.chat.hybrid.RunLease
import com.mamba.picme.domain.chat.hybrid.RuntimeOwner
import com.mamba.picme.server.agent.findOwned
import com.mamba.picme.server.routes.TokenHashKey
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * HYBRID 回合控制面协议面（spec《2026-12-03-hybrid-turn-control-plane-design》§5）：租约开/查/关 + 移交请求/确认/放弃。
 * 挂在 `/agent` 路由组（X-App-Token 拦截器覆盖该前缀）；他人会话 404 不泄露存在性；终态会话拒绝开租约与移交（`session_terminal`），
 * 查询/关闭/放弃放行（收尾不被终态卡死）。409 体统一 `{"error":code,"detail"?:"…","violations"?:[…]}`。
 */
fun Route.hybridControlRoute(registry: HybridLeaseRegistry) {
    route("/agent") {
        post("/sessions/{id}/lease") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey) ?: return@post call.unauthorized()
            val session = findOwned(call.parameters["id"].orEmpty(), tokenHash) ?: return@post call.notFoundSession()
            if (session.status.isTerminal) return@post call.conflict("session_terminal")
            val body = call.receive<JsonObject>()
            val turnId = body.str("turn_id") ?: return@post call.badRequest("content_required")
            val owner = RuntimeOwner.fromWire(body.str("owner").orEmpty()) ?: return@post call.badRequest("invalid_owner")
            call.respondTransition(registry.open(session.id, turnId, owner), notFound = emptySet())
        }

        get("/sessions/{id}/lease") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey) ?: return@get call.unauthorized()
            val session = findOwned(call.parameters["id"].orEmpty(), tokenHash) ?: return@get call.notFoundSession()
            val turnId = call.request.queryParameters["turn_id"]?.takeIf { it.isNotBlank() } ?: return@get call.badRequest("content_required")
            val lease = registry.current(session.id)?.takeIf { it.turnId == turnId } ?: return@get call.notFoundLease()
            call.respond(
                buildJsonObject {
                    put("lease", HandoffCheckpointCodec.canonical.encodeToJsonElement(RunLease.serializer(), lease))
                    put("events", HandoffCheckpointCodec.canonical.encodeToJsonElement(ListSerializer(ControlEvent.serializer()), registry.events(session.id)))
                },
            )
        }

        post("/sessions/{id}/lease/close") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey) ?: return@post call.unauthorized()
            val session = findOwned(call.parameters["id"].orEmpty(), tokenHash) ?: return@post call.notFoundSession()
            val body = call.receive<JsonObject>()
            val turnId = body.str("turn_id") ?: return@post call.badRequest("content_required")
            val owner = RuntimeOwner.fromWire(body.str("owner").orEmpty()) ?: return@post call.badRequest("invalid_owner")
            val epoch = (body["epoch"] as? JsonPrimitive)?.longOrNull ?: return@post call.badRequest("content_required")
            call.respondTransition(registry.close(session.id, owner, epoch, body.str("reason") ?: "finished"))
        }

        post("/sessions/{id}/handoff") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey) ?: return@post call.unauthorized()
            val session = findOwned(call.parameters["id"].orEmpty(), tokenHash) ?: return@post call.notFoundSession()
            if (session.status.isTerminal) return@post call.conflict("session_terminal")
            val body = call.receive<JsonObject>()
            val turnId = body.str("turn_id") ?: return@post call.badRequest("content_required")
            val target = RuntimeOwner.fromWire(body.str("target").orEmpty()) ?: return@post call.badRequest("invalid_owner")
            val reason = HandoffReason.fromWire(body.str("reason") ?: HandoffReason.USER_REQUEST.name) ?: return@post call.badRequest("invalid_reason")
            val checkpoint = (body["checkpoint"] as? JsonObject)?.let { runCatching { HandoffCheckpointCodec.decode(it.toString()) }.getOrNull() }
                ?: return@post call.badRequest("checkpoint_malformed")
            if (turnId != checkpoint.turnId) return@post call.badRequest("turn_mismatch")
            val transition = registry.requestHandoff(session.id, target, reason, checkpoint)
            call.respondTransition(
                transition,
                extra = { t ->
                    t.lease.handoffId?.let { put("handoff_id", it) }
                    put("checkpoint_hash", registry.pendingHash(session.id).orEmpty())
                },
            )
        }

        post("/handoffs/{handoffId}/ready") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey) ?: return@post call.unauthorized()
            call.ownedSessionOf(registry) ?: return@post call.notFoundHandoff()
            val body = call.receive<JsonObject>()
            val hash = body.str("checkpoint_hash") ?: return@post call.badRequest("content_required")
            call.respondTransition(registry.confirmReady(call.parameters["handoffId"].orEmpty(), hash), notFound = setOf(ControlReject.LEASE_NOT_FOUND))
        }

        post("/handoffs/{handoffId}/abort") {
            call.attributes.getOrNull(TokenHashKey) ?: return@post call.unauthorized()
            call.ownedSessionOf(registry) ?: return@post call.notFoundHandoff()
            val body = call.receive<JsonObject>()
            val reason = HandoffReason.fromWire(body.str("reason") ?: HandoffReason.FAILURE.name) ?: return@post call.badRequest("invalid_reason")
            call.respondTransition(registry.abort(call.parameters["handoffId"].orEmpty(), reason), notFound = setOf(ControlReject.LEASE_NOT_FOUND))
        }
    }
}

private suspend fun ApplicationCall.ownedSessionOf(registry: HybridLeaseRegistry): String? {
    val tokenHash = attributes.getOrNull(TokenHashKey) ?: return null
    val sessionId = registry.sessionOf(parameters["handoffId"].orEmpty()) ?: return null
    return sessionId.takeIf { findOwned(it, tokenHash) != null }
}

private suspend fun ApplicationCall.unauthorized() = respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
private suspend fun ApplicationCall.notFoundSession() = respond(HttpStatusCode.NotFound, mapOf("error" to "session_not_found"))
private suspend fun ApplicationCall.notFoundLease() = respond(HttpStatusCode.NotFound, mapOf("error" to ControlReject.LEASE_NOT_FOUND))
private suspend fun ApplicationCall.notFoundHandoff() = respond(HttpStatusCode.NotFound, mapOf("error" to "handoff_not_found"))
private suspend fun ApplicationCall.badRequest(code: String) = respond(HttpStatusCode.BadRequest, mapOf("error" to code))
private suspend fun ApplicationCall.conflict(code: String) = respond(HttpStatusCode.Conflict, mapOf("error" to code))

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

internal suspend fun ApplicationCall.respondTransition(
    transition: Transition,
    notFound: Set<String> = setOf(ControlReject.LEASE_NOT_FOUND),
    extra: JsonObjectBuilder.(Transition.Applied) -> Unit = {},
) {
    when (transition) {
        is Transition.Applied -> respond(
            HttpStatusCode.OK,
            buildJsonObject {
                put("lease", HandoffCheckpointCodec.canonical.encodeToJsonElement(RunLease.serializer(), transition.lease))
                extra(transition)
            },
        )
        is Transition.Rejected -> respond(
            when {
                transition.code in notFound -> HttpStatusCode.NotFound
                transition.code == ControlReject.CHECKPOINT_TOO_LARGE -> HttpStatusCode.PayloadTooLarge
                else -> HttpStatusCode.Conflict
            },
            buildJsonObject {
                put("error", transition.code)
                transition.detail?.let { put("detail", it) }
                if (transition.violations.isNotEmpty()) putJsonArray("violations") { transition.violations.forEach { add(JsonPrimitive(it)) } }
            },
        )
    }
}
