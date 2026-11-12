/// Streaming `.tar.bz2` extraction, disk to disk.
library;

import 'package:archive/archive_io.dart';

/// Unpacks the `.tar.bz2` at [archivePath] into [outDir].
///
/// The archive is decompressed lazily while it is read from disk and each
/// entry is written straight to its file, so a large archive never sits in
/// memory. Entries whose path would land outside [outDir] (`../x`, absolute
/// paths, links pointing out) are never written. Throws on a damaged archive.
///
/// Top-level so it can run in a background isolate with `Isolate.run`.
Future<void> extractTarBz2(String archivePath, String outDir) =>
    extractFileToDisk(archivePath, outDir, throwOnError: true);
