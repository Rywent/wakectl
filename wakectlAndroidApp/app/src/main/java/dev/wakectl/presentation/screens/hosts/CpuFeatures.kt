package dev.wakectl.presentation.screens.hosts

internal fun cpuFeaturesCategory(features: List<String>): SystemCategory? {
    val flags = features.distinct().sorted()
    if (flags.isEmpty()) return null

    val groups = flags.groupBy { flag ->
        when {
            flag.startsWith("avx") || flag.startsWith("sse") || flag.startsWith("sve") ||
                flag.startsWith("sme_") || flag.startsWith("sme2") || flag.startsWith("amx_") ||
                flag in vectorFlags -> FeatureGroup.VECTOR
            flag in cryptoFlags -> FeatureGroup.CRYPTO
            flag in virtualizationFlags -> FeatureGroup.VIRTUALIZATION
            flag in protectionFlags -> FeatureGroup.PROTECTION
            flag in powerFlags -> FeatureGroup.POWER
            else -> FeatureGroup.OTHER
        }
    }

    return SystemCategory("CPU FEATURES", "${flags.size} flags",
        FeatureGroup.entries.mapNotNull { group -> groups[group]?.let { SystemGroup(group.title, flags = it) } })
}

private enum class FeatureGroup(val title: String) {
    VECTOR("Vector and matrix instructions"),
    CRYPTO("Cryptography and random numbers"),
    VIRTUALIZATION("Virtualization"),
    PROTECTION("Memory and protection"),
    POWER("Power and frequency"),
    OTHER("Other CPU flags"),
}

private val vectorFlags = setOf("asimd", "f16c", "fma", "fma4", "mmx", "neon", "pni", "sme", "ssse3", "xop")
private val cryptoFlags = setOf(
    "aes", "pclmulqdq", "pmull", "rdrand", "rdseed", "rng", "sha1", "sha2", "sha3",
    "sha512", "sha_ni", "sm3", "sm4", "vaes", "vpclmulqdq",
)
private val virtualizationFlags = setOf(
    "ept", "ept_ad", "hypervisor", "npt", "svm", "vmx", "vpid",
)
private val protectionFlags = setOf(
    "ibt", "la57", "nx", "pae", "pku", "smep", "smap", "ssbd", "stibp", "user_shstk", "umip",
)
private val powerFlags = setOf("aperfmperf", "cpb", "est", "hwp", "hwp_epp", "monitor", "tm", "tm2")
