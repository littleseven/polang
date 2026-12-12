package com.mamba.picme.data.repository

import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.local.entity.PersonRelationEntity
import com.mamba.picme.domain.person.RelationPredicate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RelationDisplayItemTest {
    private fun person(id: Long, name: String?) = PersonEntity(personId = id, name = name)

    private fun relation(predicate: String, customLabel: String?) = PersonRelationEntity(
        relationId = 1, subjectPersonId = 5, objectPersonId = 1,
        predicate = predicate, source = "RENAME_DIALOG", customLabel = customLabel
    )

    @Test
    fun `from validates predicate, trims customLabel, and falls back unnamed person to hash id`() {
        assertNull(RelationDisplayItem.from(person(5, "小宝"), null))
        assertNull(RelationDisplayItem.from(person(5, "小宝"), relation("BOGUS", null)))

        val daughter = RelationDisplayItem.from(person(5, "小宝"), relation("DAUGHTER", null))!!
        assertEquals(RelationPredicate.DAUGHTER, daughter.predicate)
        assertNull(daughter.customLabel)
        assertEquals("小宝", daughter.subjectName)
        assertEquals(5L, daughter.subjectPersonId)

        assertNull(RelationDisplayItem.from(person(5, "小宝"), relation("OTHER", "   "))!!.customLabel)
        assertEquals("小甜甜", RelationDisplayItem.from(person(5, "小宝"), relation("OTHER", "  小甜甜  "))!!.customLabel)
        assertEquals("#5", RelationDisplayItem.from(person(5, null), relation("SON", null))!!.subjectName)
    }
}
