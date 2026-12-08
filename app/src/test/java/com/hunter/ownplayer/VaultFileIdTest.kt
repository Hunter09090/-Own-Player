package com.hunter.ownplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultFileIdTest {
    @Test
    fun acceptsCanonicalUuid() {
        assertTrue(VaultFileId.isValid("550e8400-e29b-41d4-a716-446655440000"))
    }

    @Test
    fun rejectsPathTraversalAndUnexpectedNames() {
        assertFalse(VaultFileId.isValid("../private_vault/secret"))
        assertFalse(VaultFileId.isValid("../../outside"))
        assertFalse(VaultFileId.isValid("not-a-uuid"))
        assertFalse(VaultFileId.isValid(""))
    }
}
