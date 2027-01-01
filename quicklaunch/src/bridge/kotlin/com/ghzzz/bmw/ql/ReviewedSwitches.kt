package com.ghzzz.bmw.ql

import com.ghzzz.bmw.ql.domain.QuickConfig
import com.ghzzz.bmw.ql.nativeprefs.QuickWire.Request
import com.ghzzz.bmw.ql.nativeprefs.QuickWire.State
import com.ghzzz.bmw.ql.nativeprefs.QuickWire.Toggle
import com.ghzzz.bmw.ql.storage.ConfigRepository
import com.ghzzz.bmw.ql.storage.RevisionConflict

/** A typed projection. Even a valid caller cannot supply a replacement value or an app target. */
internal fun QuickConfig.forSettingsHost() = State(revision, enabled, crownReversed, haptics)

internal fun Request.matches(config: QuickConfig): Boolean =
    toggle != null && revision == config.revision && expected == config.forSettingsHost().value(toggle)

internal suspend fun ConfigRepository.applyReviewed(request: Request, reviewed: QuickConfig): QuickConfig {
    if (!request.matches(reviewed)) throw RevisionConflict()
    // The transaction compares the same version the user saw, including concurrent selection changes.
    return update(reviewed.revision) { current ->
        if (current != reviewed || !request.matches(current)) throw RevisionConflict()
        when (requireNotNull(request.toggle)) {
            Toggle.ENABLED -> current.copy(enabled = !current.enabled)
            Toggle.REVERSED -> current.copy(crownReversed = !current.crownReversed)
            Toggle.HAPTICS -> current.copy(haptics = !current.haptics)
        }
    }
}
