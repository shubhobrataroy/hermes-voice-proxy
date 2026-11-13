/// Disk-backed [ModelManager]: resumable single-connection downloads with
/// SHA-256 verification and `.tar.bz2` unpacking.
///
/// Layout: `<root>/<id>/<file.path>` final files, `<file.path>.part` while a
/// file is arriving (its length is the resume offset), `.installed` marker
/// written last.
library;

import 'dart:async';
import 'dart:collection';
import 'dart:convert';
import 'dart:io';
import 'dart:isolate';

import 'package:crypto/crypto.dart';
import 'package:http/http.dart' as http;

import 'model_catalog.dart';
import 'model_types.dart';
import 'tar_bz2.dart';

const int _mb = 1024 * 1024;
const int _storageHeadroom = 128 * _mb;
const Duration _stallTimeout = Duration(seconds: 30);
const Duration _progressInterval = Duration(milliseconds: 250);
const String _markerName = '.installed';
const String _checksumMessage =
    'Checksum failed. Retry to download a fresh copy.';

class FileModelManager implements ModelManager {
  FileModelManager({
    required this.root,
    List<ModelSpec> catalog = defaultModelCatalog,
    http.Client? client,
    int Function(Directory)? freeSpace,
    this.attempts = 4,
    this.retryDelay = const Duration(seconds: 1),
    this.hashInIsolate = true,
  }) : _catalog = List.unmodifiable(catalog),
       _client = client ?? http.Client(),
       _ownsClient = client == null,
       // ignore: prefer_initializing_formals
       _freeSpace = freeSpace {
    for (final s in _catalog) {
      _statuses[s.id] = ModelStatus(totalBytes: s.downloadBytes);
    }
  }

  final Directory root;
  final int attempts;
  final Duration retryDelay;
  final bool hashInIsolate;

  final List<ModelSpec> _catalog;
  final http.Client _client;
  final bool _ownsClient;
  final int Function(Directory)? _freeSpace;

  final Map<String, ModelStatus> _statuses = {};
  final Map<String, _Job> _jobs = {};
  final StreamController<Map<String, ModelStatus>> _changes =
      StreamController.broadcast();
  final Map<String, Stopwatch> _lastEmit = {};
  bool _disposed = false;

  @override
  List<ModelSpec> get catalog => _catalog;

  @override
  Map<String, ModelStatus> get statuses => UnmodifiableMapView(_statuses);

  @override
  Stream<Map<String, ModelStatus>> get changes => _changes.stream;

  @override
  ModelSpec? spec(String id) {
    for (final s in _catalog) {
      if (s.id == id) return s;
    }
    return null;
  }

  Directory _dir(ModelSpec s) => Directory(_join(root.path, s.id));

  @override
  String? installedPath(String id) {
    final s = spec(id);
    if (s == null || _statuses[id]?.phase != ModelPhase.installed) return null;
    return _dir(s).path;
  }

  // ------------------------------------------------------------------ init

  @override
  Future<void> init() async {
    for (final s in _catalog) {
      if (_jobs.containsKey(s.id)) continue;
      _statuses[s.id] = await _statusFromDisk(s);
    }
    _emit();
  }

  Future<ModelStatus> _statusFromDisk(ModelSpec s) async {
    final total = s.downloadBytes;
    if (!s.available || s.files.isEmpty) return ModelStatus(totalBytes: total);
    if (await _markerValid(s)) {
      return ModelStatus(
        phase: ModelPhase.installed,
        receivedBytes: total,
        totalBytes: total,
      );
    }
    if (await File(_join(_dir(s).path, _markerName)).exists()) {
      return ModelStatus(totalBytes: total); // installed under an old pin
    }
    final bytes = await _bytesOnDisk(s);
    if (bytes > 0) {
      return ModelStatus(
        phase: ModelPhase.paused,
        receivedBytes: bytes.clamp(0, total),
        totalBytes: total,
      );
    }
    return ModelStatus(totalBytes: total);
  }

  Future<int> _bytesOnDisk(ModelSpec s) async {
    var sum = 0;
    for (final f in s.files) {
      final path = _join(_dir(s).path, f.path);
      final fin = File(path);
      if (await fin.exists()) {
        final len = await fin.length();
        if (len == f.size) {
          sum += len;
          continue;
        }
      }
      final part = File('$path.part');
      if (await part.exists()) {
        sum += (await part.length()).clamp(0, f.size);
      }
    }
    return sum;
  }

  Map<String, Object?> _markerBody(ModelSpec s) => {
    'total': s.downloadBytes,
    'extracted': true,
    'files': [
      for (final f in s.files) {'path': f.path, 'sha256': f.sha256},
    ],
  };

  Future<bool> _markerValid(ModelSpec s) async {
    try {
      final file = File(_join(_dir(s).path, _markerName));
      if (!await file.exists()) return false;
      final got = jsonDecode(await file.readAsString());
      return jsonEncode(got) == jsonEncode(_markerBody(s));
    } catch (_) {
      return false;
    }
  }

  Future<void> _writeMarker(ModelSpec s) async {
    final dir = _dir(s).path;
    final tmp = File(_join(dir, '$_markerName.tmp'));
    await tmp.writeAsString(jsonEncode(_markerBody(s)), flush: true);
    await tmp.rename(_join(dir, _markerName));
  }

  // -------------------------------------------------------------- download

  @override
  Future<void> download(String id) {
    final s = spec(id);
    if (s == null || _disposed) return Future.value();
    final running = _jobs[id];
    if (running != null) return running.future;
    if (_statuses[id]?.phase == ModelPhase.installed) return Future.value();
    final job = _Job();
    _jobs[id] = job;
    job.future = _run(s, job).whenComplete(() {
      if (identical(_jobs[id], job)) _jobs.remove(id);
    });
    return job.future;
  }

  Future<void> _run(ModelSpec s, _Job job) async {
    try {
      await Future<void>.value();
      if (!s.available) {
        _set(s.id, _statuses[s.id]!.copyWith(error: s.unavailableReason));
        return;
      }
      if (s.files.isEmpty) {
        _set(s.id, _statuses[s.id]!.copyWith(error: 'Nothing to download.'));
        return;
      }
      final dir = _dir(s);
      await dir.create(recursive: true);
      if (await _markerValid(s)) {
        _set(
          s.id,
          ModelStatus(
            phase: ModelPhase.installed,
            receivedBytes: s.downloadBytes,
            totalBytes: s.downloadBytes,
          ),
        );
        return;
      }
      // A stale marker (changed pin) means every file in the folder was
      // verified against the old pin: start over.
      if (await File(_join(dir.path, _markerName)).exists()) {
        await dir.delete(recursive: true);
        await dir.create(recursive: true);
      }

      final onDisk = await _bytesOnDisk(s);
      _set(
        s.id,
        ModelStatus(
          phase: ModelPhase.downloading,
          receivedBytes: onDisk,
          totalBytes: s.downloadBytes,
        ),
        force: true,
      );
      await _checkSpace(s, dir, onDisk);

      for (final f in s.files) {
        job.check();
        await _fetchFile(s, f, dir, job);
      }
      for (final f in s.files.where((f) => f.extract)) {
        job.check();
        await _unpack(s, f, dir, job);
      }
      job.check();
      await _writeMarker(s);
      _set(
        s.id,
        ModelStatus(
          phase: ModelPhase.installed,
          receivedBytes: s.downloadBytes,
          totalBytes: s.downloadBytes,
        ),
        force: true,
      );
    } on _Cancelled {
      await _settle(s, null);
    } on _Fail catch (e) {
      await _settle(s, e.message);
    } on FileSystemException catch (e) {
      await _settle(s, 'Storage error: ${e.osError?.message ?? e.message}.');
    } catch (e) {
      await _settle(s, 'Download failed: $e');
    }
  }

  /// Ends an attempt: paused when partial data remains, else not installed.
  Future<void> _settle(ModelSpec s, String? error) async {
    int bytes;
    try {
      bytes = await _bytesOnDisk(s);
    } catch (_) {
      bytes = 0;
    }
    _set(
      s.id,
      ModelStatus(
        phase: bytes > 0 ? ModelPhase.paused : ModelPhase.notInstalled,
        receivedBytes: bytes,
        totalBytes: s.downloadBytes,
        error: error,
      ),
      force: true,
    );
  }

  Future<void> _checkSpace(ModelSpec s, Directory dir, int onDisk) async {
    final free = _freeSpace;
    if (free == null) return;
    var need = s.downloadBytes - onDisk + s.workingBytes + _storageHeadroom;
    for (final f in s.files.where((f) => f.extract)) {
      final done = await File(_join(dir.path, f.path)).exists();
      if (!done) need += 2 * f.size;
    }
    final have = free(dir);
    if (have < need) {
      final mb = ((need - have) / _mb).ceil();
      throw _Fail('Not enough storage. Free at least $mb MB and retry.');
    }
  }

  Future<void> _fetchFile(
    ModelSpec s,
    ModelFile f,
    Directory dir,
    _Job job,
  ) async {
    final path = _join(dir.path, f.path);
    final fin = File(path);
    final part = File('$path.part');
    if (await fin.exists()) {
      if (await fin.length() == f.size) {
        job.done += f.size;
        job.current = 0;
        return;
      }
      await fin.delete();
    }
    await fin.parent.create(recursive: true);

    var failures = 0;
    while (true) {
      job.check();
      var offset = await part.exists() ? await part.length() : 0;
      if (offset > f.size) {
        await part.delete();
        offset = 0;
      }
      job.current = offset;
      if (offset == f.size) break;
      try {
        await _attempt(s, f, part, offset, job);
        final got = await part.length();
        if (got == f.size) break;
        throw const _Retry('The connection ended early.');
      } on _Retry catch (e) {
        failures = await _retryOrFail(e.message, part, offset, failures, job);
      } on SocketException catch (e) {
        failures = await _retryOrFail(
          'Connection lost (${e.message}).',
          part,
          offset,
          failures,
          job,
        );
      } on http.ClientException catch (e) {
        failures = await _retryOrFail(
          'Connection lost (${e.message}).',
          part,
          offset,
          failures,
          job,
        );
      } on HttpException catch (e) {
        failures = await _retryOrFail(
          'Connection lost (${e.message}).',
          part,
          offset,
          failures,
          job,
        );
      } on TimeoutException {
        failures = await _retryOrFail(
          'The server stopped responding.',
          part,
          offset,
          failures,
          job,
        );
      }
    }

    // Fully received: verify.
    job.check();
    _set(
      s.id,
      _statuses[s.id]!.copyWith(phase: ModelPhase.verifying),
      force: true,
    );
    final digest = await _sha256Of(part.path);
    job.check();
    if (digest != f.sha256.toLowerCase()) {
      await part.delete();
      throw const _Fail(_checksumMessage);
    }
    await part.rename(path);
    job.done += f.size;
    job.current = 0;
    _set(
      s.id,
      _statuses[s.id]!.copyWith(
        phase: ModelPhase.downloading,
        receivedBytes: job.done,
      ),
      force: true,
    );
  }

  Future<bool> _progressed(File part, int offset) async =>
      await part.exists() && await part.length() > offset;

  /// Counts a transient failure; fails once [attempts] is used up, else waits
  /// `retryDelay * failures`. Progress since the attempt began resets the
  /// count. Returns the new failure count.
  Future<int> _retryOrFail(
    String message,
    File part,
    int offset,
    int failures,
    _Job job,
  ) async {
    var n = failures + 1;
    if (await _progressed(part, offset)) n = 1;
    if (n >= attempts) throw _Fail('$message Check your connection and retry.');
    await job.delay(retryDelay * n);
    return n;
  }

  /// One HTTP request, streaming the body into [part].
  Future<void> _attempt(
    ModelSpec s,
    ModelFile f,
    File part,
    int offset,
    _Job job,
  ) async {
    final req = http.Request('GET', Uri.parse(f.url));
    if (offset > 0) req.headers['Range'] = 'bytes=$offset-';
    final resp = await _client.send(req).timeout(_stallTimeout);
    if (job.cancelled) {
      await resp.stream.listen(null).cancel();
      throw const _Cancelled();
    }

    Future<void> drop() => resp.stream.listen(null).cancel();

    var mode = FileMode.append;
    switch (resp.statusCode) {
      case 206:
        final range = RegExp(r'^\s*bytes\s+(\d+)-')
            .firstMatch(resp.headers['content-range'] ?? '');
        if (range == null || int.parse(range.group(1)!) != offset) {
          await drop();
          if (await part.exists()) await part.delete();
          throw const _Fail(
            'The server sent the wrong part of the file. '
            'Retry to download a fresh copy.',
          );
        }
      case 200:
        // Range ignored: restart this file from zero on the same response.
        mode = FileMode.write;
        offset = 0;
      case 416:
        await drop();
        if (await part.exists()) await part.delete();
        throw const _Fail(
          'The partial download was rejected. '
          'Retry to download a fresh copy.',
        );
      case 408 || 429:
        await drop();
        throw _Retry('The server is busy (HTTP ${resp.statusCode}).');
      case >= 500:
        await drop();
        throw _Retry('The server had a problem (HTTP ${resp.statusCode}).');
      case 404:
        await drop();
        throw const _Fail('The model file was not found on the server.');
      default:
        await drop();
        throw _Fail('Download failed (HTTP ${resp.statusCode}).');
    }

    final raf = await part.open(mode: mode);
    var written = offset;
    job.current = offset;
    try {
      final done = Completer<void>();
      late final StreamSubscription<List<int>> sub;
      sub = resp.stream
          .timeout(_stallTimeout)
          .listen(
            (chunk) async {
              sub.pause();
              try {
                if (written + chunk.length > f.size) {
                  await sub.cancel();
                  if (!done.isCompleted) {
                    done.completeError(
                      const _Fail(
                        'The download exceeds expected size. '
                        'Retry to download a fresh copy.',
                      ),
                    );
                  }
                  return;
                }
                await raf.writeFrom(chunk);
                written += chunk.length;
                job.current = written;
                _progress(s.id, job);
                if (!done.isCompleted) sub.resume();
              } catch (e, st) {
                await sub.cancel();
                if (!done.isCompleted) done.completeError(e, st);
              }
            },
            onDone: () {
              if (!done.isCompleted) done.complete();
            },
            onError: (Object e, StackTrace st) {
              if (!done.isCompleted) done.completeError(e, st);
            },
            cancelOnError: true,
          );
      job.cancelSignal.future.then((_) async {
        await sub.cancel();
        if (!done.isCompleted) done.complete();
      });
      await done.future;
    } on _Fail catch (e) {
      await raf.close();
      if (e.message.contains('exceeds expected size')) {
        if (await part.exists()) await part.delete();
      }
      rethrow;
    } finally {
      try {
        await raf.close();
      } catch (_) {}
    }
    job.check();
  }

  Future<String> _sha256Of(String path) =>
      hashInIsolate ? Isolate.run(() => _hashFile(path)) : _hashFile(path);

  Future<void> _unpack(
    ModelSpec s,
    ModelFile f,
    Directory dir,
    _Job job,
  ) async {
    _set(
      s.id,
      _statuses[s.id]!.copyWith(
        phase: ModelPhase.unpacking,
        receivedBytes: s.downloadBytes,
      ),
      force: true,
    );
    final archive = _join(dir.path, f.path);
    if (!await File(archive).exists()) {
      throw const _Fail('The downloaded archive is missing. Retry.');
    }
    try {
      if (hashInIsolate) {
        await Isolate.run(() => extractTarBz2(archive, dir.path));
      } else {
        await extractTarBz2(archive, dir.path);
      }
    } on FileSystemException {
      rethrow;
    } catch (e) {
      // A damaged archive passed its checksum only if the pin is wrong.
      await File(archive).delete();
      throw _Fail('Could not unpack the model ($e). Retry to download again.');
    }
    await File(archive).delete();
  }

  // --------------------------------------------------------- cancel/delete

  @override
  Future<void> cancel(String id) async {
    final job = _jobs[id];
    if (job == null) return;
    job.cancel();
    await job.future;
  }

  @override
  Future<void> delete(String id) async {
    final s = spec(id);
    if (s == null) return;
    await cancel(id);
    final dir = _dir(s);
    if (await dir.exists()) await dir.delete(recursive: true);
    _set(id, ModelStatus(totalBytes: s.downloadBytes), force: true);
  }

  @override
  Future<void> dispose() async {
    final jobs = _jobs.values.toList();
    for (final j in jobs) {
      j.cancel();
    }
    await Future.wait(jobs.map((j) => j.future));
    _disposed = true;
    await _changes.close();
    if (_ownsClient) _client.close();
  }

  // -------------------------------------------------------------- statuses

  void _progress(String id, _Job job) {
    final cur = _statuses[id]!;
    _set(id, cur.copyWith(receivedBytes: job.done + job.current));
  }

  /// Stores [status]; emits at most every 250 ms unless [force].
  void _set(String id, ModelStatus status, {bool force = false}) {
    _statuses[id] = status;
    final sw = _lastEmit.putIfAbsent(id, Stopwatch.new);
    if (!force && sw.isRunning && sw.elapsed < _progressInterval) return;
    sw
      ..reset()
      ..start();
    _emit();
  }

  void _emit() {
    if (_disposed || _changes.isClosed) return;
    _changes.add(Map.unmodifiable(Map.of(_statuses)));
  }
}

// ----------------------------------------------------------------- helpers

String _join(String a, String b) => a.endsWith(Platform.pathSeparator)
    ? '$a$b'
    : '$a${Platform.pathSeparator}$b';

Future<String> _hashFile(String path) async =>
    (await sha256.bind(File(path).openRead()).first).toString();

class _Job {
  late Future<void> future;
  final Completer<void> cancelSignal = Completer<void>();
  bool cancelled = false;

  /// Bytes of fully received files, and of the file in flight.
  int done = 0;
  int current = 0;

  void cancel() {
    cancelled = true;
    if (!cancelSignal.isCompleted) cancelSignal.complete();
  }

  void check() {
    if (cancelled) throw const _Cancelled();
  }

  /// Waits [d], returning early (and throwing) when cancelled.
  Future<void> delay(Duration d) async {
    await Future.any<void>([Future<void>.delayed(d), cancelSignal.future]);
    check();
  }
}

class _Cancelled implements Exception {
  const _Cancelled();
}

class _Fail implements Exception {
  const _Fail(this.message);
  final String message;
}

class _Retry implements Exception {
  const _Retry(this.message);
  final String message;
}
