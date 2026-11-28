package dev.hermesvoice.platform

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import dev.hermesvoice.models.finder.DeviceProfile

/** Reads the phone's name, memory and chip for "Find the right model". */
internal fun androidDeviceProfile(context: Context): DeviceProfile {
    val memory = runCatching {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        info.totalMem
    }.getOrNull()?.takeIf { it > 0 }

    val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
    val model = Build.MODEL
    val name = if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model"

    // minSdk is 31, so the SoC fields are always there; some makers leave them blank.
    val socMaker = Build.SOC_MANUFACTURER.takeUnless { it.isBlank() || it == Build.UNKNOWN }
    val soc = Build.SOC_MODEL.takeUnless { it.isBlank() || it == Build.UNKNOWN }
    val chip = soc ?: Build.HARDWARE.takeUnless { it.isBlank() }

    return DeviceProfile(
        name = name,
        memoryBytes = memory,
        chip = chip,
        accelerator = accelerator(socMaker, soc),
    )
}

/**
 * Every phone here has a GPU the AI runtimes can use. An NPU is only named where the chip is
 * known to carry one the runtimes reach: Snapdragon 8-series and Google Tensor.
 */
private fun accelerator(socMaker: String?, soc: String?): String {
    val npu = when {
        soc == null -> false
        socMaker.equals("QTI", ignoreCase = true) && soc.startsWith("SM8") -> true
        socMaker.equals("Google", ignoreCase = true) -> true
        else -> false
    }
    return if (npu) "GPU + NPU" else "GPU"
}
