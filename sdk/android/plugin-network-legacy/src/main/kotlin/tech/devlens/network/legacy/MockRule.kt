package tech.devlens.network.legacy

/**
 * Deprecated facade typealias preserved for source compatibility with the
 * pre-0.4 `tech.devlens:plugin-network` artifact. Resolves to the neutral
 * [tech.devlens.network.MockRule] from `:plugin-network`.
 *
 * New code should depend on `tech.devlens:plugin-network` and reference
 * [tech.devlens.network.MockRule] directly. This alias will be removed
 * before 1.0.
 */
@Deprecated(
    "Use tech.devlens.network.MockRule from :plugin-network. This facade will be removed before 1.0.",
    level = DeprecationLevel.WARNING
)
typealias MockRule = tech.devlens.network.MockRule

/**
 * Deprecated facade typealias preserved for source compatibility with the
 * pre-0.4 `tech.devlens:plugin-network` artifact. Resolves to the neutral
 * [tech.devlens.network.MockRuleStore] from `:plugin-network`.
 *
 * New code should depend on `tech.devlens:plugin-network` and reference
 * [tech.devlens.network.MockRuleStore] directly. This alias will be removed
 * before 1.0.
 */
@Deprecated(
    "Use tech.devlens.network.MockRuleStore from :plugin-network. This facade will be removed before 1.0.",
    level = DeprecationLevel.WARNING
)
typealias MockRuleStore = tech.devlens.network.MockRuleStore
