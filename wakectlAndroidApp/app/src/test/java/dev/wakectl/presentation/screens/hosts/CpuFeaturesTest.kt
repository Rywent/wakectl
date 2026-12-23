package dev.wakectl.presentation.screens.hosts

import org.junit.Assert.assertEquals
import org.junit.Test

class CpuFeaturesTest {
    @Test
    fun groupsFlagsAndCopiesTheirOriginalNames() {
        val category = requireNotNull(cpuFeaturesCategory(
            listOf("vmx", "sme", "unknown_flag", "avx2", "aes", "smep", "avx2"),
        ))

        assertEquals("6 flags", category.summary)
        assertEquals(
            """
            # CPU FEATURES

            ## Vector and matrix instructions

            `avx2`, `sme`

            ## Cryptography and random numbers

            `aes`

            ## Virtualization

            `vmx`

            ## Memory and protection

            `smep`

            ## Other CPU flags

            `unknown_flag`
            """.trimIndent(),
            category.clipboardText(),
        )
    }

    @Test
    fun copiesFieldsWithTheirGroupNames() {
        val category = SystemCategory("MEMORY", "32 GiB", listOf(
            SystemGroup(null, listOf(SystemField("Type", "DDR5"))),
            SystemGroup("DIMM A2", listOf(SystemField("Capacity", "16 GiB"))),
        ))

        assertEquals("# MEMORY\n\n- **Type:** DDR5\n\n## DIMM A2\n\n- **Capacity:** 16 GiB", category.clipboardText())
    }

    @Test
    fun copiesTheOverviewAndAllSectionsInDisplayOrder() {
        val details = SystemDetails(
            overview = listOf(SystemField("OS", "Arch Linux"), SystemField("GPU", "Card_1\nCard [2]")),
            categories = listOf(
                SystemCategory("MEMORY", "32 GiB", listOf(SystemGroup(null, listOf(SystemField("Type", "DDR5"))))),
                SystemCategory("GRAPHICS", null, emptyList()),
            ),
        )

        assertEquals(
            """
            # SYSTEM INFORMATION

            - **OS:** Arch Linux
            - **GPU:**
              - Card\_1
              - Card \[2\]

            ## MEMORY

            - **Type:** DDR5

            ## GRAPHICS

            No information reported
            """.trimIndent(),
            details.clipboardText(),
        )
    }
}
