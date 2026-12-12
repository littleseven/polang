package com.mamba.picme.features.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [QA] 相机面板状态机单元测试
 */
class CameraStateTest {

    private lateinit var panelState: CameraPanelState

    @Before
    fun setUp() {
        panelState = CameraPanelState()
    }

    @Test
    fun `initial state and close helpers respect primary vs beauty sub-panel boundaries`() {
        assertFalse(panelState.showFilterSelector)
        assertFalse(panelState.showBeautySelector)
        assertFalse(panelState.showRatioSelector)
        assertFalse(panelState.showSceneSelector)
        assertFalse(panelState.showGridSelector)
        assertFalse(panelState.showFacialRefinement)
        assertFalse(panelState.showMakeupAdjustment)
        assertFalse(panelState.showBodyManagement)

        panelState.showFilterSelector = true
        panelState.showBeautySelector = true
        panelState.showRatioSelector = true
        panelState.showSceneSelector = true
        panelState.showGridSelector = true
        panelState.showFacialRefinement = true
        panelState.showMakeupAdjustment = true
        panelState.showBodyManagement = true

        panelState.closePrimaryPanels()
        assertFalse(panelState.showFilterSelector)
        assertFalse(panelState.showBeautySelector)
        assertFalse(panelState.showRatioSelector)
        assertFalse(panelState.showSceneSelector)
        assertFalse(panelState.showGridSelector)
        assertTrue(panelState.showFacialRefinement)
        assertTrue(panelState.showMakeupAdjustment)
        assertTrue(panelState.showBodyManagement)

        panelState.showFilterSelector = true
        panelState.closeBeautySubPanels()
        assertTrue(panelState.showFilterSelector)
        assertFalse(panelState.showFacialRefinement)
        assertFalse(panelState.showMakeupAdjustment)
        assertFalse(panelState.showBodyManagement)
    }

    @Test
    fun `closeAllPanels resets every panel including pro panel`() {
        panelState.showFilterSelector = true
        panelState.showBeautySelector = true
        panelState.showRatioSelector = true
        panelState.showFacialRefinement = true
        panelState.showMakeupAdjustment = true
        panelState.showBodyManagement = true
        panelState.showProPanel = true

        panelState.closeAllPanels()

        assertFalse(panelState.showFilterSelector)
        assertFalse(panelState.showBeautySelector)
        assertFalse(panelState.showRatioSelector)
        assertFalse(panelState.showSceneSelector)
        assertFalse(panelState.showGridSelector)
        assertFalse(panelState.showFacialRefinement)
        assertFalse(panelState.showMakeupAdjustment)
        assertFalse(panelState.showBodyManagement)
        assertFalse(panelState.showProPanel)
    }

    @Test
    fun `toggleFacialRefinement and toggleBodyManagement are mutually exclusive and toggleable`() {
        panelState.showFilterSelector = true
        panelState.showBeautySelector = true
        panelState.showMakeupAdjustment = true
        panelState.showBodyManagement = true

        panelState.toggleFacialRefinement()
        assertTrue(panelState.showFacialRefinement)
        assertFalse(panelState.showFilterSelector)
        assertFalse(panelState.showBeautySelector)
        assertFalse(panelState.showMakeupAdjustment)
        assertFalse(panelState.showBodyManagement)

        panelState.toggleFacialRefinement()
        assertFalse(panelState.showFacialRefinement)

        panelState.showFilterSelector = true
        panelState.showFacialRefinement = true
        panelState.showMakeupAdjustment = true

        panelState.toggleBodyManagement()
        assertTrue(panelState.showBodyManagement)
        assertFalse(panelState.showFilterSelector)
        assertFalse(panelState.showFacialRefinement)
        assertFalse(panelState.showMakeupAdjustment)

        panelState.toggleBodyManagement()
        assertFalse(panelState.showBodyManagement)
    }

    @Test
    fun `openMakeupEntry and toggleMakeupAdjustment handle entry switching and idempotent close`() {
        panelState.showFilterSelector = true
        panelState.showFacialRefinement = true

        panelState.openMakeupEntry(MakeupEntry.LIP_COLOR)
        assertTrue(panelState.showMakeupAdjustment)
        assertEquals(MakeupEntry.LIP_COLOR, panelState.activeMakeupEntry)
        assertFalse(panelState.showFilterSelector)
        assertFalse(panelState.showFacialRefinement)

        panelState.openMakeupEntry(MakeupEntry.BLUSH)
        assertTrue(panelState.showMakeupAdjustment)
        assertEquals(MakeupEntry.BLUSH, panelState.activeMakeupEntry)

        panelState.openMakeupEntry(MakeupEntry.BLUSH)
        assertFalse(panelState.showMakeupAdjustment)

        panelState.toggleMakeupAdjustment()
        assertTrue(panelState.showMakeupAdjustment)
        assertEquals(MakeupEntry.BLUSH, panelState.activeMakeupEntry)
    }

    @Test
    fun `togglePrimaryPanel enforces mutual exclusion and toggles off when already visible`() {
        panelState.showBeautySelector = true
        panelState.showProPanel = true

        togglePrimaryPanel(
            isCurrentlyVisible = panelState.showRatioSelector,
            closeAllPanels = panelState::closeAllPanels,
            onPanelVisibilityChanged = { isVisible -> panelState.showRatioSelector = isVisible }
        )
        assertTrue(panelState.showRatioSelector)
        assertFalse(panelState.showBeautySelector)
        assertFalse(panelState.showProPanel)

        togglePrimaryPanel(
            isCurrentlyVisible = panelState.showFilterSelector,
            closeAllPanels = panelState::closeAllPanels,
            onPanelVisibilityChanged = { isVisible -> panelState.showFilterSelector = isVisible }
        )
        assertTrue(panelState.showFilterSelector)
        assertFalse(panelState.showRatioSelector)

        togglePrimaryPanel(
            isCurrentlyVisible = panelState.showFilterSelector,
            closeAllPanels = panelState::closeAllPanels,
            onPanelVisibilityChanged = { isVisible -> panelState.showFilterSelector = isVisible }
        )
        assertFalse(panelState.showFilterSelector)
    }
}
