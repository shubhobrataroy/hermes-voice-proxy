/// Free disk space for a folder, via `statvfs` (Android/Linux, 64-bit).
library;

import 'dart:ffi';
import 'dart:io';

import 'package:ffi/ffi.dart';

typedef _StatvfsC = Int32 Function(Pointer<Utf8> path, Pointer<Uint64> buf);
typedef _StatvfsDart = int Function(Pointer<Utf8> path, Pointer<Uint64> buf);

/// Usable bytes on the volume holding [dir]. Returns a very large number
/// when it cannot be determined, so a failed probe never blocks a download.
int freeSpaceOf(Directory dir) {
  const unknown = 1 << 60;
  if (!(Platform.isAndroid || Platform.isLinux) || sizeOf<IntPtr>() != 8) {
    return unknown;
  }
  final path = dir.path.toNativeUtf8();
  // struct statvfs starts with f_bsize, f_frsize, f_blocks, f_bfree,
  // f_bavail: five 64-bit fields on 64-bit Linux. Over-allocate generously.
  final buf = calloc<Uint64>(32);
  try {
    final statvfs = DynamicLibrary.process()
        .lookupFunction<_StatvfsC, _StatvfsDart>('statvfs');
    if (statvfs(path, buf) != 0) return unknown;
    final frsize = buf[1];
    final bavail = buf[4];
    if (frsize <= 0 || bavail < 0) return unknown;
    return frsize * bavail;
  } catch (_) {
    return unknown;
  } finally {
    calloc.free(buf);
    calloc.free(path);
  }
}
