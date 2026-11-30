package com.mamba.picme.features.chat.openui

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiEditableTableStateTest {
    private val columns = listOf(
        OpenUiEditColumn(type = "text", key = "name", header = "名称"),
        OpenUiEditColumn(type = "number", key = "count", header = "数量"),
    )
    private val rows = listOf(OpenUiEditRow(id = "r1", cells = listOf("旧", "1")))

    @Test
    fun `restores edited cells and number type from state json`() {
        val json = JSONArray().put(
            org.json.JSONObject()
                .put("id", "r1")
                .put("values", org.json.JSONObject().put("name", "新").put("count", 2.5)),
        ).toString()
        val edits = parseEditableTableEdits(columns, rows, json)
        assertEquals("新", edits["r1|name"])
        assertEquals("2.5", edits["r1|count"])
        val output = buildEditableTableJson(columns, rows, edits)
        val values = JSONArray(output).getJSONObject(0).getJSONObject("values")
        assertEquals("新", values.getString("name"))
        assertEquals(2.5, values.getDouble("count"), 0.0)
    }

    @Test
    fun `invalid json and missing rows degrade to empty edits`() {
        assertTrue(parseEditableTableEdits(columns, rows, "not-json").isEmpty())
        assertTrue(parseEditableTableEdits(columns, rows, "[]").isEmpty())
    }
}
