package com.localflow.android.feature.onboarding

import com.localflow.android.model.OnboardingStep
import com.localflow.android.model.VpnDetectionStatus
import com.localflow.android.model.VpnUserChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingFlowTest {
    @Test
    fun `steps clamp at both ends`() {
        assertEquals(0, OnboardingFlow.previousStep(0))
        assertEquals(1, OnboardingFlow.nextStep(0))
        assertEquals(OnboardingStep.LastIndex, OnboardingFlow.nextStep(OnboardingStep.LastIndex))
        assertEquals(OnboardingStep.LastIndex - 1, OnboardingFlow.previousStep(OnboardingStep.LastIndex))
    }

    @Test
    fun `progress grows monotonically and ends at one`() {
        var previous = 0f
        OnboardingStep.entries.forEach { step ->
            val fraction = OnboardingFlow.progressFraction(step.index)
            assertTrue(fraction >= previous)
            assertTrue(fraction in 0f..1f)
            previous = fraction
        }
        assertEquals(1f, previous, 0.0001f)
    }

    @Test
    fun `vpn mismatch only compares declaration with observed state`() {
        assertEquals(VpnMismatch.NONE, OnboardingFlow.vpnMismatch(null, VpnDetectionStatus.DETECTED))
        assertEquals(
            VpnMismatch.CLAIMED_YES_BUT_NOT_DETECTED,
            OnboardingFlow.vpnMismatch(VpnUserChoice.YES, VpnDetectionStatus.NOT_DETECTED),
        )
        assertEquals(
            VpnMismatch.CLAIMED_NO_BUT_DETECTED,
            OnboardingFlow.vpnMismatch(VpnUserChoice.NO, VpnDetectionStatus.DETECTED),
        )
        assertEquals(VpnMismatch.NONE, OnboardingFlow.vpnMismatch(VpnUserChoice.YES, VpnDetectionStatus.DETECTED))
        assertEquals(VpnMismatch.NONE, OnboardingFlow.vpnMismatch(VpnUserChoice.NO, VpnDetectionStatus.NOT_DETECTED))
        assertEquals(VpnMismatch.NONE, OnboardingFlow.vpnMismatch(VpnUserChoice.YES, VpnDetectionStatus.UNKNOWN))
    }

    @Test
    fun `vpn step requires a declaration but not a matching observed state`() {
        assertFalse(canContinue(OnboardingStep.VPN_CHOICE, hasVpnChoice = false))
        assertTrue(canContinue(OnboardingStep.VPN_CHOICE, hasVpnChoice = true))
    }

    @Test
    fun `server step accepts a saved target or a valid draft`() {
        assertFalse(canContinue(OnboardingStep.SERVER_ADDRESS, hasServerTarget = false, hasValidDraft = false))
        assertTrue(canContinue(OnboardingStep.SERVER_ADDRESS, hasServerTarget = true, hasValidDraft = false))
        assertTrue(canContinue(OnboardingStep.SERVER_ADDRESS, hasServerTarget = false, hasValidDraft = true))
    }

    @Test
    fun `test step never continues while testing or without a report`() {
        assertFalse(canContinue(OnboardingStep.CONNECTIVITY_TEST, hasReport = false, isTesting = false))
        assertFalse(canContinue(OnboardingStep.CONNECTIVITY_TEST, hasReport = true, isTesting = true))
        assertTrue(canContinue(OnboardingStep.CONNECTIVITY_TEST, hasReport = true, isTesting = false))
    }

    @Test
    fun `optional steps always continue`() {
        assertTrue(canContinue(OnboardingStep.WELCOME))
        assertTrue(canContinue(OnboardingStep.NETWORK_OVERVIEW))
        assertTrue(canContinue(OnboardingStep.SHARING_APP))
        assertTrue(canContinue(OnboardingStep.RESULT))
        assertTrue(canContinue(OnboardingStep.FINISH))
    }

    private fun canContinue(
        step: OnboardingStep,
        hasVpnChoice: Boolean = false,
        hasServerTarget: Boolean = false,
        hasValidDraft: Boolean = false,
        hasReport: Boolean = false,
        isTesting: Boolean = false,
    ): Boolean = OnboardingFlow.canContinue(
        step = step.index,
        hasVpnChoice = hasVpnChoice,
        hasServerTarget = hasServerTarget,
        hasValidDraft = hasValidDraft,
        hasReport = hasReport,
        isTesting = isTesting,
    )
}
