package com.openband.app.model

import kotlinx.coroutines.flow.StateFlow

enum class StepsAccess { NOT_AVAILABLE, NEEDS_PERMISSION, ALLOWED }

/**
 * Steps counted by the phone, not by the band, so steps without the phone are missing. They are stored as
 * [MeasurementKind.STEPS]. Implemented by :app for the screens.
 */
interface PhoneSteps {
    val access: StateFlow<StepsAccess>
    /** Opens Android's question. [access] changes when the person allows it. */
    fun askPermission()
}
