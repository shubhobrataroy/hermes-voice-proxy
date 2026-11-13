package dev.hermesvoice.platform

import android.os.StatFs
import java.io.File

/** Usable bytes on the volume holding [dir], or null when it cannot be read. */
fun freeSpaceBytes(dir: File): Long? = try {
    StatFs(dir.path).availableBytes
} catch (_: Exception) {
    null
}
