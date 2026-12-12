package com.mamba.picme.domain.tag.scan

import com.mamba.picme.domain.tag.ClusteringConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DbscanRefinementPolicyTest {

    @Test
    fun `shouldRunRefinement runs on final batch or when mid-scan count reaches threshold`() {
        assertTrue(DbscanRefinementPolicy.shouldRunRefinement(0, isFinalBatch = true))
        assertTrue(DbscanRefinementPolicy.shouldRunRefinement(5, isFinalBatch = true))
        assertFalse(DbscanRefinementPolicy.shouldRunRefinement(ClusteringConfig.RE_CLUSTER_THRESHOLD - 1, isFinalBatch = false))
        assertTrue(DbscanRefinementPolicy.shouldRunRefinement(ClusteringConfig.RE_CLUSTER_THRESHOLD, isFinalBatch = false))
    }
}
