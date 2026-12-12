package com.mamba.picme.domain.tag.scan

import com.mamba.picme.domain.tag.ClusteringConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingClusterAccumulatorTest {

    @Test
    fun `accumulator triggers at batchSize, supports manual reset, and defaults to config batch`() {
        val acc = StreamingClusterAccumulator(batchSize = 20)
        repeat(19) { idx -> assertFalse("call #$idx", acc.onFacePhoto()) }
        assertTrue("20th call triggers", acc.onFacePhoto())
        repeat(19) { idx -> assertFalse("after auto-reset #$idx", acc.onFacePhoto()) }
        assertTrue("40th call triggers", acc.onFacePhoto())

        repeat(10) { acc.onFacePhoto() }
        acc.reset()
        repeat(19) { idx -> assertFalse("post-reset #$idx", acc.onFacePhoto()) }
        assertTrue(acc.onFacePhoto())

        val defaultAcc = StreamingClusterAccumulator()
        repeat(ClusteringConfig.STREAMING_CLUSTER_BATCH - 1) { defaultAcc.onFacePhoto() }
        assertTrue(defaultAcc.onFacePhoto())
    }
}
