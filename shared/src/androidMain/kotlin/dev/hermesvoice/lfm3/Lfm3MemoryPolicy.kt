package dev.hermesvoice.lfm3

/** GPU compilation can exhaust memory on phones with around 6 GB of RAM. */
internal fun lfm3DepthOptions(totalRamKiB: Long?): List<String> =
    if (totalRamKiB == null || totalRamKiB <= 6L * 1024 * 1024) listOf("cpu")
    else listOf("gpu16", "cpu")

internal fun deviceDepthOptions(): List<String> {
    val total = runCatching {
        java.io.File("/proc/meminfo").useLines { lines ->
            lines.first { it.startsWith("MemTotal:") }.split(Regex("\\s+"))[1].toLong()
        }
    }.getOrNull()
    return lfm3DepthOptions(total)
}
