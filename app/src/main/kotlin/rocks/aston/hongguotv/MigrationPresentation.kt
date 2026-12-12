package rocks.aston.hongguotv

import rocks.aston.hongguotv.core.model.MigrationReport

/** Ambiguous browser-era UI preferences remain archived until ordinary native actions replace them. */
internal fun MigrationReport.needsUserAttention(): Boolean = !complete &&
    (warnings.isEmpty() || warnings.any { it.code != "WEB_STORAGE_CONFLICT" })

internal fun MigrationReport.actionableWarnings() = warnings.filter { it.code != "WEB_STORAGE_CONFLICT" }
