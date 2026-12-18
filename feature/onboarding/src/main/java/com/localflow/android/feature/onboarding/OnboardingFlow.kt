package com.localflow.android.feature.onboarding

import com.localflow.android.model.OnboardingStep
import com.localflow.android.model.VpnDetectionStatus
import com.localflow.android.model.VpnUserChoice

/** How a user declaration differs from the independently observed Android VPN state. */
enum class VpnMismatch {
    NONE,
    CLAIMED_YES_BUT_NOT_DETECTED,
    CLAIMED_NO_BUT_DETECTED,
}

/**
 * Pure setup-wizard flow decisions. Kept free of Android types so the step rules can be unit
 * tested without a device. The declaration is never used as VPN evidence: [VpnMismatch] is only
 * advisory copy on top of the observed [VpnDetectionStatus].
 */
object OnboardingFlow {
    val stepCount: Int = OnboardingStep.entries.size

    fun nextStep(step: Int): Int = OnboardingStep.clampIndex(step + 1)

    fun previousStep(step: Int): Int = OnboardingStep.clampIndex(step - 1)

    fun progressFraction(step: Int): Float =
        ((OnboardingStep.clampIndex(step) + 1).toFloat() / stepCount).coerceIn(0f, 1f)

    fun vpnMismatch(choice: VpnUserChoice?, status: VpnDetectionStatus): VpnMismatch = when {
        choice == null -> VpnMismatch.NONE
        choice == VpnUserChoice.YES && status == VpnDetectionStatus.NOT_DETECTED ->
            VpnMismatch.CLAIMED_YES_BUT_NOT_DETECTED
        choice == VpnUserChoice.NO && status == VpnDetectionStatus.DETECTED ->
            VpnMismatch.CLAIMED_NO_BUT_DETECTED
        else -> VpnMismatch.NONE
    }

    /**
     * Whether the wizard's Continue action is meaningful for the step.
     * App selection is optional; the server step needs a saved target or a valid draft; the test
     * step needs an actual finished report (a running or failed test never counts as success).
     */
    fun canContinue(
        step: Int,
        hasVpnChoice: Boolean,
        hasServerTarget: Boolean,
        hasValidDraft: Boolean,
        hasReport: Boolean,
        isTesting: Boolean,
    ): Boolean = when (OnboardingStep.fromIndex(step)) {
        OnboardingStep.WELCOME -> true
        OnboardingStep.VPN_CHOICE -> hasVpnChoice
        OnboardingStep.NETWORK_OVERVIEW -> true
        OnboardingStep.SHARING_APP -> true
        OnboardingStep.SERVER_ADDRESS -> hasServerTarget || hasValidDraft
        OnboardingStep.CONNECTIVITY_TEST -> hasReport && !isTesting
        OnboardingStep.RESULT -> true
        OnboardingStep.FINISH -> true
    }

    /** The result step only offers Continue once there is a real report to describe. */
    fun canOpenResult(hasReport: Boolean): Boolean = hasReport

    fun vpnStatusHeadline(status: VpnDetectionStatus, mismatch: VpnMismatch): String = when {
        mismatch == VpnMismatch.CLAIMED_YES_BUT_NOT_DETECTED ->
            "No VPN was detected, even though you selected that your VPN is running."
        mismatch == VpnMismatch.CLAIMED_NO_BUT_DETECTED ->
            "A VPN is active, even though you selected that you do not use one."
        status == VpnDetectionStatus.DETECTED -> "A VPN connection was detected on this device."
        status == VpnDetectionStatus.NOT_DETECTED -> "No VPN connection was detected on this device."
        status == VpnDetectionStatus.CHECKING -> "Checking Android network state…"
        status == VpnDetectionStatus.UNKNOWN -> "VPN status could not be determined right now."
        else -> ""
    }
}
