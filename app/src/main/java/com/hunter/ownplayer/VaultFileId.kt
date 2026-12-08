package com.hunter.ownplayer

/**
 * Validates IDs before they are used to construct paths inside Private Vault.
 * Vault item IDs are generated as canonical UUID strings.
 */
internal object VaultFileId {
    private val canonicalUuid = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    )

    fun isValid(value: String): Boolean = canonicalUuid.matches(value)
}
