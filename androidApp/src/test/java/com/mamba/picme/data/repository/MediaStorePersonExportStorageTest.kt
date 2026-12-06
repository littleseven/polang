package com.mamba.picme.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MediaStorePersonExportStorageTest {
    @Test
    fun `single-result sort order does not inject LIMIT into provider query`() {
        assertEquals("_id DESC", personExportSortOrder(limitOne = true))
        assertFalse(personExportSortOrder(limitOne = true).contains("LIMIT"))
    }

    @Test
    fun `folder list keeps capture-date ordering`() {
        assertEquals(
            "datetaken DESC, date_added DESC",
            personExportSortOrder(limitOne = false)
        )
    }
}
