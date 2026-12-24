package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SelectionLookupPolicyRareTest {

    private fun cp(v: Int): String = String(Character.toChars(v))

    @Test
    fun `supplementary single rare ideograph is a valid lookup term`() {
        assertTrue(SelectionLookupPolicy.isLookupTerm(cp(0x20000)), "U+20000 must be treated as a dictionary lookup term")
        assertTrue(SelectionLookupPolicy.isLookupTerm(cp(0x30EDE)), "Ext G U+30EDE must be treated as a lookup term")
        assertTrue(SelectionLookupPolicy.isLookupTerm("  " + cp(0x20BB7) + "  "), "trimmed Ext B word should pass")
    }

    @Test
    fun `cjk lookup count limit counts clusters not UTF-16 units`() {
        val fourteen = buildString { repeat(14) { append(cp(0x20000 + it)) } }
        val fifteen = fourteen + cp(0x20020)
        assertTrue(SelectionLookupPolicy.isLookupTerm(fourteen), "14 supplementary CJK clusters must pass CJK limit")
        assertFalse(SelectionLookupPolicy.isLookupTerm(fifteen), "15 CJK clusters must exceed CJK lookup limit")
    }

    @Test
    fun `punctuation only or surrogate halves are rejected`() {
        assertFalse(SelectionLookupPolicy.isLookupTerm("。"), "single sentence mark is not a lookup term by default")
        val loneHigh = "\uD840"
        assertFalse(SelectionLookupPolicy.isLookupTerm(loneHigh), "isolated surrogate must not be a lookup term")
    }
}
