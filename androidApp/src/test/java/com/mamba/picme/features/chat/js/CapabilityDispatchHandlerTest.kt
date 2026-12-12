package com.mamba.picme.features.chat.js

import com.mamba.picme.agent.core.js.JsBridgeException
import com.mamba.picme.agent.core.js.JsValue
import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.command.CommandRisk
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentErrorCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CapabilityDispatchHandlerTest {

    private data class ConfCall(
        val method: String,
        val risk: CommandRisk,
        val targetCount: Int,
        val previewIds: List<String>,
    )

    private class Probe {
        val dispatched = mutableListOf<AgentCommand>()
        val confirmationArgs = mutableListOf<ConfCall>()

        fun handler(
            answer: suspend () -> Boolean = { true },
            action: AgentAction = AgentAction.TextReply(commandId = 1, message = "done"),
            timeoutMs: Long = CapabilityDispatchHandler.DEFAULT_CONFIRMATION_TIMEOUT_MS,
        ) = CapabilityDispatchHandler(
            dispatch = { command ->
                dispatched.add(command)
                Result.success(action)
            },
            requestConfirmation = { method, risk, count, previewIds ->
                confirmationArgs.add(ConfCall(method, risk, count, previewIds))
                answer()
            },
            confirmationTimeoutMs = timeoutMs,
        )
    }

    private fun argsOf(method: String, params: JsValue? = null): JsValue.Obj = JsValue.Obj(
        linkedMapOf<String, JsValue>(
            "method" to JsValue.Str(method),
            "params" to (params ?: JsValue.Obj(emptyMap())),
        )
    )

    @Test
    fun `READ_ONLY methods dispatch directly without confirmation`() = runTest {
        val probe = Probe()
        val handler = probe.handler()

        val summary = handler.invoke(argsOf("get_gallery_summary")) as JsValue.Obj
        val recall = handler.invoke(argsOf("recall_memory", JsValue.Obj(linkedMapOf("query" to JsValue.Str("过敏"))))) as JsValue.Obj
        val queryNamed = handler.invoke(argsOf("query_person_relation", JsValue.Obj(linkedMapOf("name" to JsValue.Str("小宝"))))) as JsValue.Obj
        handler.invoke(argsOf("query_person_relation"))

        assertEquals(0, probe.confirmationArgs.size)
        assertTrue(probe.dispatched[0] is AgentCommand.GetGallerySummary)
        assertEquals("过敏", (probe.dispatched[1] as AgentCommand.RecallMemory).query)
        assertEquals("小宝", (probe.dispatched[2] as AgentCommand.QueryPersonRelation).name)
        assertEquals(null, (probe.dispatched[3] as AgentCommand.QueryPersonRelation).name)
        assertEquals(true, (summary.entries["ok"] as JsValue.Bool).value)
        assertEquals("done", (recall.entries["message"] as JsValue.Str).value)
        assertEquals(true, (queryNamed.entries["ok"] as JsValue.Bool).value)
    }

    @Test
    fun `confirmed write methods map params enforce risk levels and cap preview ids`() = runTest {
        val probe = Probe()
        val handler = probe.handler()

        val deleteRes = handler.invoke(
            argsOf("delete_media", JsValue.Obj(linkedMapOf("ids" to JsValue.Arr(listOf(JsValue.Num(11.0), JsValue.Num(22.0))))))
        ) as JsValue.Obj
        assertEquals(true, (deleteRes.entries["ok"] as JsValue.Bool).value)
        assertEquals("done", (deleteRes.entries["message"] as JsValue.Str).value)

        handler.invoke(argsOf("delete_media", JsValue.Obj(linkedMapOf("ids" to JsValue.Arr((1L..10L).map { JsValue.Num(it.toDouble()) })))))
        handler.invoke(argsOf("favorite_media", JsValue.Obj(linkedMapOf("id" to JsValue.Num(9.0), "favorite" to JsValue.Bool(false)))))
        handler.invoke(argsOf("select_media", JsValue.Obj(linkedMapOf("id" to JsValue.Num(8.0), "selected" to JsValue.Bool(true)))))
        handler.invoke(argsOf("remember_fact", JsValue.Obj(linkedMapOf("content" to JsValue.Str("小宝对花粉过敏"), "category" to JsValue.Str("健康")))))
        handler.invoke(argsOf("forget_fact", JsValue.Obj(linkedMapOf("fact_id" to JsValue.Num(7.0)))))
        handler.invoke(argsOf("forget_fact", JsValue.Obj(linkedMapOf("query" to JsValue.Str("花粉")))))
        handler.invoke(argsOf("remember_person_relation", JsValue.Obj(linkedMapOf("name" to JsValue.Str("小宝"), "relation" to JsValue.Str("女儿")))))
        handler.invoke(argsOf("forget_person_relation", JsValue.Obj(linkedMapOf("name" to JsValue.Str("小宝")))))

        assertEquals(CommandRisk.DESTRUCTIVE, probe.confirmationArgs[0].risk)
        assertEquals(listOf("11", "22"), probe.confirmationArgs[0].previewIds)
        assertEquals(10, probe.confirmationArgs[1].targetCount)
        assertEquals(CapabilityDispatchHandler.MAX_PREVIEW_IDS, probe.confirmationArgs[1].previewIds.size)
        assertTrue(probe.confirmationArgs.drop(2).all { it.risk == CommandRisk.REVERSIBLE_WRITE })

        assertEquals(listOf("11", "22"), (probe.dispatched[0] as AgentCommand.DeleteMedia).mediaIds)
        assertEquals("9" to false, (probe.dispatched[2] as AgentCommand.FavoriteMedia).let { it.mediaId to it.favorite })
        assertEquals("8" to true, (probe.dispatched[3] as AgentCommand.SelectMedia).let { it.mediaId to it.selected })
        assertEquals(listOf("9"), probe.confirmationArgs[2].previewIds)
        assertEquals(listOf("8"), probe.confirmationArgs[3].previewIds)
        val fact = probe.dispatched[4] as AgentCommand.RememberFact
        assertEquals("小宝对花粉过敏", fact.content)
        assertEquals("健康", fact.category)
        assertEquals("JS_DISPATCH", fact.source)
        assertEquals(7L, (probe.dispatched[5] as AgentCommand.ForgetFact).factId)
        assertEquals(null, (probe.dispatched[5] as AgentCommand.ForgetFact).query)
        assertEquals(null, (probe.dispatched[6] as AgentCommand.ForgetFact).factId)
        assertEquals("花粉", (probe.dispatched[6] as AgentCommand.ForgetFact).query)
        val rel = probe.dispatched[7] as AgentCommand.RememberPersonRelation
        assertEquals("小宝" to "女儿", rel.name to rel.relation)
        assertEquals("小宝", (probe.dispatched[8] as AgentCommand.ForgetPersonRelation).name)
    }

    @Test
    fun `rejected timed-out and failed writes throw JsBridgeException and guard dispatch`() = runTest {
        val rejected = Probe()
        listOf(
            argsOf("delete_media", JsValue.Obj(linkedMapOf("ids" to JsValue.Arr(listOf(JsValue.Num(1.0)))))),
            argsOf("remember_fact", JsValue.Obj(linkedMapOf("content" to JsValue.Str("秘密")))),
        ).forEach { args ->
            try {
                rejected.handler(answer = { false }).invoke(args)
                fail("expected JsBridgeException")
            } catch (e: JsBridgeException) {
                assertTrue(e.message!!.contains("rejected"))
            }
        }
        assertTrue(rejected.dispatched.isEmpty())

        val timedOut = Probe()
        try {
            timedOut.handler(answer = { awaitCancellation() }, timeoutMs = 50).invoke(
                argsOf("favorite_media", JsValue.Obj(linkedMapOf("id" to JsValue.Num(7.0), "favorite" to JsValue.Bool(true))))
            )
            fail("expected JsBridgeException")
        } catch (e: JsBridgeException) {
            assertTrue(e.message!!.contains("timed out") || e.message!!.contains("rejected"))
        }
        assertTrue(timedOut.dispatched.isEmpty())

        val failedDispatch = Probe()
        try {
            failedDispatch.handler(
                action = AgentAction.Error(commandId = 1, errorCode = AgentErrorCode.INTERNAL_ERROR, message = "写操作失败")
            ).invoke(argsOf("select_media", JsValue.Obj(linkedMapOf("id" to JsValue.Num(3.0), "selected" to JsValue.Bool(true)))))
            fail("expected JsBridgeException")
        } catch (e: JsBridgeException) {
            assertEquals("写操作失败", e.message)
        }
    }

    @Test
    fun `unknown method and missing required params throw before confirmation or dispatch`() = runTest {
        val cases = listOf(
            argsOf("hack_everything") to "unsupported method",
            argsOf("delete_media") to "ids",
            argsOf("remember_fact") to "content",
            argsOf("forget_fact") to "fact_id",
            argsOf("remember_person_relation", JsValue.Obj(linkedMapOf("name" to JsValue.Str("小宝")))) to "relation",
            argsOf("remember_person_relation", JsValue.Obj(linkedMapOf("relation" to JsValue.Str("女儿")))) to "name",
            argsOf("forget_person_relation") to "name",
        )
        cases.forEach { (args, expectedToken) ->
            val probe = Probe()
            try {
                probe.handler().invoke(args)
                fail("expected JsBridgeException for $args")
            } catch (e: JsBridgeException) {
                assertTrue("msg=${e.message}", e.message!!.contains(expectedToken))
            }
            assertTrue(probe.dispatched.isEmpty())
            assertEquals(0, probe.confirmationArgs.size)
        }
    }

    @Test
    fun `concurrent write confirmations are serialized and second pops after first`() = runTest {
        val dispatched = mutableListOf<AgentCommand>()
        var confirmationCalls = 0
        var inConfirmation = 0
        var maxConcurrentConfirmations = 0
        val firstConfirmationEntered = CompletableDeferred<Unit>()
        val releaseFirstConfirmation = CompletableDeferred<Unit>()

        val handler = CapabilityDispatchHandler(
            dispatch = { command ->
                dispatched.add(command)
                Result.success(AgentAction.TextReply(commandId = 1, message = "ok"))
            },
            requestConfirmation = { _, _, _, _ ->
                val index = ++confirmationCalls
                inConfirmation++
                maxConcurrentConfirmations = maxOf(maxConcurrentConfirmations, inConfirmation)
                try {
                    if (index == 1) {
                        firstConfirmationEntered.complete(Unit)
                        releaseFirstConfirmation.await()
                    }
                } finally {
                    inConfirmation--
                }
                true
            },
        )

        val first = async { handler.invoke(argsOf("delete_media", JsValue.Obj(linkedMapOf("ids" to JsValue.Arr(listOf(JsValue.Num(1.0))))))) }
        val second = async { handler.invoke(argsOf("favorite_media", JsValue.Obj(linkedMapOf("id" to JsValue.Num(2.0), "favorite" to JsValue.Bool(true))))) }

        firstConfirmationEntered.await()
        runCurrent()
        assertEquals(1, confirmationCalls)

        releaseFirstConfirmation.complete(Unit)
        first.await()
        second.await()
        assertEquals(2, confirmationCalls)
        assertEquals(2, dispatched.size)
        assertEquals(1, maxConcurrentConfirmations)
    }
}
