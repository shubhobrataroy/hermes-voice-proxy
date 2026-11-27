package dev.hermesvoice.platform

import okio.Path

/** Unpacks downloaded model archives. Implemented per platform. */
interface ArchiveExtractor {
    /**
     * Unpacks the `.tar.bz2` at [archive] into [outDir], disk to disk, so a large archive
     * never sits in memory. Entries whose path would land outside [outDir] (`../x`, absolute
     * paths, links pointing out) are never written. Throws on a damaged archive.
     *
     * Runs on a background dispatcher; safe to call from the main thread.
     */
    suspend fun extractTarBz2(archive: Path, outDir: Path)
}
