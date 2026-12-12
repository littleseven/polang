package com.mamba.picme.data.download

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 校验 [LlmModelDownloadManager.decideFileResumeAction] 的续传盘点决策。
 */
class FileResumeActionTest {

    @Test
    fun `decideFileResumeAction handles verified dest, valid partial, preallocated full, corrupt, and unknown size`() {
        data class Case(val name: String, val destExists: Boolean, val partLength: Long?, val expectedSize: Long, val expected: FileResumeAction)

        val cases = listOf(
            Case("dest exists no part", true, null, 100, FileResumeAction.SKIP_COMPLETED),
            Case("dest exists with part", true, 50, 100, FileResumeAction.SKIP_COMPLETED),
            Case("missing part", false, null, 100, FileResumeAction.RESTART_DOWNLOAD),
            Case("shorter part resumes", false, 50, 100, FileResumeAction.RESUME_PARTIAL),
            Case("full-length preallocated part restarts", false, 100, 100, FileResumeAction.RESTART_DOWNLOAD),
            Case("over-length part restarts", false, 150, 100, FileResumeAction.RESTART_DOWNLOAD),
            Case("zero-length part restarts", false, 0, 100, FileResumeAction.RESTART_DOWNLOAD),
            Case("unknown expected size restarts", false, 50, 0, FileResumeAction.RESTART_DOWNLOAD),
        )
        for (c in cases) {
            assertEquals(
                c.name,
                c.expected,
                LlmModelDownloadManager.decideFileResumeAction(c.destExists, c.partLength, c.expectedSize),
            )
        }
    }
}
