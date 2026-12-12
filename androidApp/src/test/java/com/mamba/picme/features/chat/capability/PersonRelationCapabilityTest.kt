package com.mamba.picme.features.chat.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.local.entity.PersonRelationEntity
import com.mamba.picme.data.repository.PersonRepository
import com.mamba.picme.data.repository.RelationDisplayItem
import com.mamba.picme.domain.person.RelationPredicate
import com.mamba.picme.domain.person.RelationSource
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PersonRelationCapabilityTest {

    private val repository = mockk<PersonRepository>()
    private val capability = PersonRelationCapability(repository)
    private val context = AgentContext(scene = AgentScene.CHAT)
    private val person = PersonEntity(personId = 1L, name = "大宝")

    private fun stubDeclared() {
        coEvery { repository.resolveByName("大宝") } returns person
        coEvery { repository.declareRelation(any(), any(), any(), any()) } answers {
            PersonRepository.DeclareRelationResult.Declared(
                PersonRelationEntity(
                    relationId = 1L,
                    subjectPersonId = person.personId,
                    objectPersonId = 9L,
                    predicate = secondArg<RelationPredicate>().name,
                    source = RelationSource.CHAT_DECLARATION.name,
                    customLabel = arg(3)
                )
            )
        }
    }

    @Test
    fun `remember normalizes enum kinship partner and customLabel relations`() = runBlocking {
        stubDeclared()
        val cases = listOf(
            Triple("child", RelationPredicate.CHILD to null, "已记住：大宝是你的孩子"),
            Triple("女儿", RelationPredicate.DAUGHTER to null, "已记住：大宝是你的女儿"),
            Triple("发小", RelationPredicate.OTHER to "发小", "已记住：大宝是你的发小"),
            Triple("女朋友", RelationPredicate.PARTNER to null, null),
        )
        cases.forEach { (relation, expected, expectedReply) ->
            val result = capability.execute(AgentCommand.RememberPersonRelation(name = "大宝", relation = relation), context, null).getOrNull()
            assertTrue("relation=$relation", result is AgentAction.TextReply)
            if (expectedReply != null) assertEquals(expectedReply, (result as AgentAction.TextReply).message)
            coVerify { repository.declareRelation(1L, expected.first, RelationSource.CHAT_DECLARATION, expected.second) }
        }
    }

    @Test
    fun `query lists all relations empty hint and scoped person`() = runBlocking {
        coEvery { repository.listRelationsToSelf(null) } returns listOf(
            RelationDisplayItem(1L, 12L, "张天爱", RelationPredicate.OTHER, "前女友"),
            RelationDisplayItem(2L, 10L, "白冰", RelationPredicate.PARTNER),
            RelationDisplayItem(3L, 1L, "大宝", RelationPredicate.SON)
        )
        val allMsg = (capability.execute(AgentCommand.QueryPersonRelation(name = null), context, null).getOrNull() as AgentAction.TextReply).message
        assertTrue(allMsg.contains("已记住 3 条人物关系"))
        assertTrue(allMsg.contains("张天爱") && allMsg.contains("前女友"))
        assertTrue(allMsg.contains("白冰") && allMsg.contains("恋人"))
        assertTrue(allMsg.contains("大宝") && allMsg.contains("儿子"))

        coEvery { repository.listRelationsToSelf(null) } returns emptyList()
        val emptyMsg = (capability.execute(AgentCommand.QueryPersonRelation(name = null), context, null).getOrNull() as AgentAction.TextReply).message
        assertTrue(emptyMsg.contains("还没有记住任何人物关系"))

        coEvery { repository.listRelationsToSelf("张天爱") } returns listOf(
            RelationDisplayItem(1L, 12L, "张天爱", RelationPredicate.OTHER, "前女友")
        )
        val scopedMsg = (capability.execute(AgentCommand.QueryPersonRelation(name = "张天爱"), context, null).getOrNull() as AgentAction.TextReply).message
        assertTrue(scopedMsg.contains("「张天爱」的") && scopedMsg.contains("前女友"))
    }
}
