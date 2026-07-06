package tech.devlens.network.legacy

/**
 * Deprecated facade typealias preserved for source compatibility with the
 * pre-0.4 `tech.devlens:plugin-network` artifact. Resolves to the neutral
 * [tech.devlens.network.HttpTransaction] from `:plugin-network`.
 *
 * New code should depend on `tech.devlens:plugin-network` and reference
 * [tech.devlens.network.HttpTransaction] directly. This alias will be removed
 * before 1.0.
 */
@Deprecated(
    "Use tech.devlens.network.HttpTransaction from :plugin-network. This facade will be removed before 1.0.",
    level = DeprecationLevel.WARNING
)
typealias HttpTransaction = tech.devlens.network.HttpTransaction
