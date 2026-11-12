import 'dart:io';
import 'dart:typed_data';

import 'package:archive/archive.dart';
import 'package:crypto/crypto.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hermes_voice_proxy/models/model_manager_impl.dart';
import 'package:hermes_voice_proxy/models/model_types.dart';

Uint8List _bytes(int n, [int seed = 7]) =>
    Uint8List.fromList(List.generate(n, (i) => (i * 31 + seed) & 0xff));

String _sha(List<int> b) => sha256.convert(b).toString();

class _Behaviour {
  bool ignoreRange = false;
  int? dropAfter; // drop the connection once after this many body bytes
  final List<int> statuses = []; // answered before serving normally
  String? badContentRange;
  int chunk = 16 * 1024;
  Duration delay = Duration.zero;
  Uint8List? override; // serve different bytes than the pinned ones
}

class _Server {
  late final HttpServer http;
  final Map<String, Uint8List> files = {};
  final Map<String, _Behaviour> behaviour = {};
  final List<String?> ranges = [];
  int requests = 0;

  Future<void> start() async {
    http = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
    http.listen(_serve);
  }

  String url(String name) => 'http://127.0.0.1:${http.port}/$name';

  _Behaviour on(String name) => behaviour.putIfAbsent(name, _Behaviour.new);

  Future<void> _serve(HttpRequest req) async {
    requests++;
    final name = req.uri.path.substring(1);
    final b = on(name);
    final res = req.response;
    final data = b.override ?? files[name];
    final range = req.headers.value('range');
    ranges.add(range);
    if (b.statuses.isNotEmpty) {
      res.statusCode = b.statuses.removeAt(0);
      await res.close();
      return;
    }
    if (data == null) {
      res.statusCode = 404;
      await res.close();
      return;
    }
    var start = 0;
    if (range != null && !b.ignoreRange) {
      start = int.parse(RegExp(r'bytes=(\d+)-').firstMatch(range)!.group(1)!);
      res.statusCode = 206;
      res.headers.set(
        'content-range',
        b.badContentRange ?? 'bytes $start-${data.length - 1}/${data.length}',
      );
    }
    final drop = b.dropAfter;
    if (drop != null) {
      // Raw response that promises the whole body, sends part, then dies.
      b.dropAfter = null;
      final status = res.statusCode == 206 ? '206 Partial Content' : '200 OK';
      final sock = await res.detachSocket(writeHeaders: false);
      final head =
          'HTTP/1.1 $status\r\ncontent-length: ${data.length - start}\r\n'
          '${res.statusCode == 206 ? 'content-range: bytes $start-${data.length - 1}/${data.length}\r\n' : ''}'
          '\r\n';
      sock.add(head.codeUnits);
      sock.add(data.sublist(start, start + drop));
      await sock.flush();
      sock.destroy();
      return;
    }
    res.contentLength = data.length - start;
    var sent = 0;
    try {
      while (start + sent < data.length) {
        var n = b.chunk;
        n = n.clamp(0, data.length - start - sent);
        res.add(data.sublist(start + sent, start + sent + n));
        sent += n;
        await res.flush();
        if (b.delay > Duration.zero) await Future<void>.delayed(b.delay);
      }
      await res.close();
    } catch (_) {}
  }

  Future<void> stop() => http.close(force: true);
}

void main() {
  late _Server server;
  late Directory tmp;
  late List<FileModelManager> managers;

  setUp(() async {
    server = _Server();
    await server.start();
    tmp = await Directory.systemTemp.createTemp('model_mgr_test');
    managers = [];
  });

  tearDown(() async {
    for (final m in managers) {
      await m.dispose();
    }
    await server.stop();
    await tmp.delete(recursive: true);
  });

  FileModelManager make(
    List<ModelSpec> catalog, {
    int Function(Directory)? freeSpace,
    int attempts = 4,
  }) {
    final m = FileModelManager(
      root: tmp,
      catalog: catalog,
      freeSpace: freeSpace,
      attempts: attempts,
      retryDelay: const Duration(milliseconds: 5),
      hashInIsolate: false,
    );
    managers.add(m);
    return m;
  }

  ModelFile fileOf(
    String name,
    Uint8List data, {
    String? path,
    bool extract = false,
    String? sha,
  }) {
    server.files[name] = data;
    return ModelFile(
      url: server.url(name),
      size: data.length,
      sha256: sha ?? _sha(data),
      path: path ?? name,
      extract: extract,
    );
  }

  ModelSpec modelOf(String id, List<ModelFile> files, {String? unavailable}) =>
      ModelSpec(
        id: id,
        name: id,
        kind: ModelKind.tts,
        runtime: ModelRuntime.none,
        summary: '',
        files: files,
        unavailableReason: unavailable,
      );

  Future<void> waitFor(bool Function() cond) async {
    final sw = Stopwatch()..start();
    while (!cond()) {
      if (sw.elapsed > const Duration(seconds: 10)) fail('timed out');
      await Future<void>.delayed(const Duration(milliseconds: 5));
    }
  }

  const size = 300 * 1024;

  test(
    'full download verifies, writes marker, exposes installedPath',
    () async {
      final data = _bytes(size);
      final spec = modelOf('m', [fileOf('a.bin', data)]);
      final m = make([spec]);
      await m.init();
      expect(m.statuses['m']!.phase, ModelPhase.notInstalled);
      expect(m.installedPath('m'), isNull);
      await m.download('m');
      final st = m.statuses['m']!;
      expect(st.phase, ModelPhase.installed);
      expect(st.error, isNull);
      expect(st.receivedBytes, size);
      final dir = m.installedPath('m')!;
      expect(File('$dir/a.bin').readAsBytesSync(), data);
      expect(File('$dir/a.bin.part').existsSync(), isFalse);
      expect(File('$dir/.installed').existsSync(), isTrue);
    },
  );

  test('progress is monotonic and ends installed', () async {
    final data = _bytes(size);
    final spec = modelOf('m', [fileOf('a.bin', data)]);
    server.on('a.bin').delay = const Duration(milliseconds: 10);
    final m = make([spec]);
    await m.init();
    final seen = <ModelStatus>[];
    final sub = m.changes.listen((s) => seen.add(s['m']!));
    await m.download('m');
    await Future<void>.delayed(Duration.zero);
    await sub.cancel();
    expect(seen, isNotEmpty);
    var last = 0;
    for (final s in seen) {
      expect(s.receivedBytes, greaterThanOrEqualTo(last));
      last = s.receivedBytes;
    }
    expect(seen.last.phase, ModelPhase.installed);
    expect(seen.any((s) => s.phase == ModelPhase.verifying), isTrue);
    expect(seen.length, lessThan(40)); // throttled, not one per chunk
  });

  test('cancel keeps the part file; download resumes with Range', () async {
    final data = _bytes(size);
    final spec = modelOf('m', [fileOf('a.bin', data)]);
    server.on('a.bin').delay = const Duration(milliseconds: 25);
    final m = make([spec]);
    await m.init();
    final done = m.download('m');
    final part = File('${tmp.path}/m/a.bin.part');
    await waitFor(() => part.existsSync() && part.lengthSync() > 40 * 1024);
    await m.cancel('m');
    await done;
    final st = m.statuses['m']!;
    expect(st.phase, ModelPhase.paused);
    expect(st.error, isNull);
    final kept = part.lengthSync();
    expect(kept, greaterThan(0));
    expect(kept, lessThan(size));
    expect(st.receivedBytes, kept);

    server.on('a.bin').delay = Duration.zero;
    server.ranges.clear();
    await m.download('m');
    expect(server.ranges, ['bytes=$kept-']);
    expect(m.statuses['m']!.phase, ModelPhase.installed);
    expect(File('${tmp.path}/m/a.bin').readAsBytesSync(), data);
  });

  test('a fresh manager after restart sees paused and installed', () async {
    final a = _bytes(size);
    final b = _bytes(size, 9);
    final partial = modelOf('p', [fileOf('p.bin', a)]);
    final whole = modelOf('w', [fileOf('w.bin', b)]);
    final first = make([partial, whole]);
    await first.init();
    await first.download('w');
    Directory('${tmp.path}/p').createSync();
    File('${tmp.path}/p/p.bin.part').writeAsBytesSync(a.sublist(0, 1000));

    final second = make([partial, whole]);
    await second.init();
    expect(second.statuses['p']!.phase, ModelPhase.paused);
    expect(second.statuses['p']!.receivedBytes, 1000);
    expect(second.statuses['p']!.totalBytes, size);
    expect(second.statuses['w']!.phase, ModelPhase.installed);
    expect(second.installedPath('w'), isNotNull);
    await second.download('p');
    expect(File('${tmp.path}/p/p.bin').readAsBytesSync(), a);
  });

  test('a changed catalogue pin invalidates an old install', () async {
    final data = _bytes(size);
    final first = make([
      modelOf('m', [fileOf('a.bin', data)]),
    ]);
    await first.init();
    await first.download('m');
    final other = _bytes(size, 99);
    final changed = make([
      modelOf('m', [fileOf('a.bin', other)]),
    ]);
    await changed.init();
    expect(changed.statuses['m']!.phase, isNot(ModelPhase.installed));
    await changed.download('m');
    expect(changed.statuses['m']!.phase, ModelPhase.installed);
    expect(File('${tmp.path}/m/a.bin').readAsBytesSync(), other);
  });

  test('server ignoring Range still yields a correct file', () async {
    final data = _bytes(size);
    final spec = modelOf('m', [fileOf('a.bin', data)]);
    Directory('${tmp.path}/m').createSync();
    File('${tmp.path}/m/a.bin.part').writeAsBytesSync(_bytes(5000, 1));
    server.on('a.bin').ignoreRange = true;
    final m = make([spec]);
    await m.init();
    await m.download('m');
    expect(m.statuses['m']!.phase, ModelPhase.installed);
    expect(File('${tmp.path}/m/a.bin').readAsBytesSync(), data);
    expect(server.ranges.first, 'bytes=5000-');
  });

  test('wrong checksum -> error and partial removed', () async {
    final data = _bytes(size);
    final spec = modelOf('m', [fileOf('a.bin', data, sha: _sha(_bytes(10)))]);
    final m = make([spec]);
    await m.init();
    await m.download('m');
    final st = m.statuses['m']!;
    expect(st.phase, ModelPhase.notInstalled);
    expect(st.error, 'Checksum failed. Retry to download a fresh copy.');
    expect(File('${tmp.path}/m/a.bin.part').existsSync(), isFalse);
    expect(File('${tmp.path}/m/a.bin').existsSync(), isFalse);
  });

  test('a dropped connection is retried and resumes', () async {
    final data = _bytes(size);
    final spec = modelOf('m', [fileOf('a.bin', data)]);
    server.on('a.bin').dropAfter = 100 * 1024;
    final m = make([spec]);
    await m.init();
    await m.download('m');
    expect(m.statuses['m']!.phase, ModelPhase.installed);
    expect(File('${tmp.path}/m/a.bin').readAsBytesSync(), data);
    expect(server.ranges.length, 2);
    expect(server.ranges.last, startsWith('bytes='));
    expect(server.ranges.last, isNot('bytes=0-'));
  });

  test('a 500 then success', () async {
    final data = _bytes(size);
    final spec = modelOf('m', [fileOf('a.bin', data)]);
    server.on('a.bin').statuses.addAll([500, 503]);
    final m = make([spec]);
    await m.init();
    await m.download('m');
    expect(m.statuses['m']!.phase, ModelPhase.installed);
    expect(server.requests, 3);
  });

  test('persistent 500 gives up after the attempts', () async {
    final spec = modelOf('m', [fileOf('a.bin', _bytes(1000))]);
    server.on('a.bin').statuses.addAll(List.filled(10, 500));
    final m = make([spec], attempts: 3);
    await m.init();
    await m.download('m');
    expect(m.statuses['m']!.phase, ModelPhase.notInstalled);
    expect(m.statuses['m']!.error, isNotNull);
    expect(server.requests, 3);
  });

  test('404 -> error, not installed', () async {
    final spec = modelOf('m', [fileOf('a.bin', _bytes(1000))]);
    server.files.remove('a.bin');
    final m = make([spec]);
    await m.init();
    await m.download('m');
    expect(m.statuses['m']!.phase, ModelPhase.notInstalled);
    expect(m.statuses['m']!.error, contains('not found'));
    expect(server.requests, 1);
  });

  test('mismatched Content-Range is rejected and partial discarded', () async {
    final data = _bytes(size);
    final spec = modelOf('m', [fileOf('a.bin', data)]);
    Directory('${tmp.path}/m').createSync();
    File('${tmp.path}/m/a.bin.part').writeAsBytesSync(data.sublist(0, 2000));
    server.on('a.bin').badContentRange = 'bytes 0-${size - 1}/$size';
    final m = make([spec]);
    await m.init();
    expect(m.statuses['m']!.receivedBytes, 2000);
    await m.download('m');
    final st = m.statuses['m']!;
    expect(st.phase, ModelPhase.notInstalled);
    expect(st.error, isNotNull);
    expect(File('${tmp.path}/m/a.bin.part').existsSync(), isFalse);
  });

  test('416 deletes the partial and asks for a fresh retry', () async {
    final data = _bytes(size);
    final spec = modelOf('m', [fileOf('a.bin', data)]);
    Directory('${tmp.path}/m').createSync();
    File('${tmp.path}/m/a.bin.part').writeAsBytesSync(data.sublist(0, 2000));
    server.on('a.bin').statuses.add(416);
    final m = make([spec]);
    await m.init();
    await m.download('m');
    expect(m.statuses['m']!.error, contains('fresh copy'));
    expect(File('${tmp.path}/m/a.bin.part').existsSync(), isFalse);
    await m.download('m');
    expect(m.statuses['m']!.phase, ModelPhase.installed);
    expect(m.statuses['m']!.error, isNull);
  });

  test('a body longer than the pinned size is refused', () async {
    final data = _bytes(size);
    final spec = modelOf('m', [fileOf('a.bin', data)]);
    server.on('a.bin').override = _bytes(size + 5000);
    final m = make([spec]);
    await m.init();
    await m.download('m');
    expect(m.statuses['m']!.error, contains('exceeds expected size'));
    expect(m.statuses['m']!.phase, ModelPhase.notInstalled);
  });

  test('delete removes everything', () async {
    final spec = modelOf('m', [fileOf('a.bin', _bytes(size))]);
    final m = make([spec]);
    await m.init();
    await m.download('m');
    await m.delete('m');
    expect(Directory('${tmp.path}/m').existsSync(), isFalse);
    expect(m.statuses['m']!.phase, ModelPhase.notInstalled);
    expect(m.installedPath('m'), isNull);
  });

  test('delete during a download cancels and clears', () async {
    final spec = modelOf('m', [fileOf('a.bin', _bytes(size))]);
    server.on('a.bin').delay = const Duration(milliseconds: 25);
    final m = make([spec]);
    await m.init();
    final f = m.download('m');
    final part = File('${tmp.path}/m/a.bin.part');
    await waitFor(() => part.existsSync() && part.lengthSync() > 0);
    await m.delete('m');
    await f;
    expect(Directory('${tmp.path}/m').existsSync(), isFalse);
    expect(m.statuses['m']!.phase, ModelPhase.notInstalled);
  });

  test('unavailable model cannot be downloaded', () async {
    final spec = modelOf('m', [
      fileOf('a.bin', _bytes(1000)),
    ], unavailable: 'Not in this build');
    final m = make([spec]);
    await m.init();
    await m.download('m');
    expect(m.statuses['m']!.phase, ModelPhase.notInstalled);
    expect(m.statuses['m']!.error, 'Not in this build');
    expect(server.requests, 0);
  });

  test('concurrent download calls share one future', () async {
    final spec = modelOf('m', [fileOf('a.bin', _bytes(size))]);
    final m = make([spec]);
    await m.init();
    final a = m.download('m');
    final b = m.download('m');
    expect(identical(a, b), isTrue);
    await Future.wait([a, b]);
    expect(server.requests, 1);
  });

  test('a multi-file model resumes at the right file', () async {
    final a = _bytes(size);
    final b = _bytes(size, 3);
    final spec = modelOf('m', [fileOf('a.bin', a), fileOf('b.bin', b)]);
    Directory('${tmp.path}/m').createSync();
    File('${tmp.path}/m/a.bin').writeAsBytesSync(a);
    File('${tmp.path}/m/b.bin.part').writeAsBytesSync(b.sublist(0, 4096));
    final m = make([spec]);
    await m.init();
    expect(m.statuses['m']!.receivedBytes, size + 4096);
    expect(m.statuses['m']!.phase, ModelPhase.paused);
    await m.download('m');
    expect(server.ranges, ['bytes=4096-']);
    expect(m.statuses['m']!.phase, ModelPhase.installed);
    expect(File('${tmp.path}/m/b.bin').readAsBytesSync(), b);
  });

  Uint8List tarBz2(Map<String, List<int>> entries) {
    final archive = Archive();
    entries.forEach(
      (name, bytes) => archive.add(ArchiveFile.bytes(name, bytes)),
    );
    final tar = TarEncoder().encodeBytes(archive);
    return Uint8List.fromList(BZip2Encoder().encodeBytes(tar));
  }

  test('tar.bz2 is extracted, archive removed, traversal blocked', () async {
    final payload = _bytes(50000);
    final data = tarBz2({
      'pkg/model.onnx': payload,
      'pkg/data/tokens.txt': 'hello'.codeUnits,
      '../evil.txt': 'bad'.codeUnits,
    });
    final spec = modelOf('m', [fileOf('model.tar.bz2', data, extract: true)]);
    final m = make([spec]);
    await m.init();
    await m.download('m');
    expect(m.statuses['m']!.error, isNull);
    expect(m.statuses['m']!.phase, ModelPhase.installed);
    final dir = m.installedPath('m')!;
    expect(File('$dir/pkg/model.onnx').readAsBytesSync(), payload);
    expect(File('$dir/pkg/data/tokens.txt').readAsStringSync(), 'hello');
    expect(File('$dir/model.tar.bz2').existsSync(), isFalse);
    expect(File('${tmp.path}/evil.txt').existsSync(), isFalse);
    expect(File('${tmp.parent.path}/evil.txt').existsSync(), isFalse);
    expect(File('$dir/../evil.txt').existsSync(), isFalse);
  });

  test(
    're-extracts when the app died after the archive was verified',
    () async {
      final data = tarBz2({'pkg/a.txt': 'x'.codeUnits});
      final spec = modelOf('m', [fileOf('model.tar.bz2', data, extract: true)]);
      Directory('${tmp.path}/m').createSync();
      File('${tmp.path}/m/model.tar.bz2').writeAsBytesSync(data);
      final m = make([spec]);
      await m.init();
      expect(m.statuses['m']!.phase, ModelPhase.paused);
      await m.download('m');
      expect(server.requests, 0);
      expect(m.statuses['m']!.phase, ModelPhase.installed);
      expect(File('${tmp.path}/m/pkg/a.txt').readAsStringSync(), 'x');
    },
  );

  test('insufficient storage is reported before downloading', () async {
    final spec = modelOf('m', [fileOf('a.bin', _bytes(size))]);
    final m = make([spec], freeSpace: (_) => 10 * 1024 * 1024);
    await m.init();
    await m.download('m');
    final st = m.statuses['m']!;
    expect(st.phase, ModelPhase.notInstalled);
    expect(st.error, startsWith('Not enough storage. Free at least '));
    expect(st.error, endsWith(' MB and retry.'));
    expect(server.requests, 0);
  });

  test('enough storage lets the download proceed', () async {
    final spec = modelOf('m', [fileOf('a.bin', _bytes(size))]);
    final m = make([spec], freeSpace: (_) => 1 << 40);
    await m.init();
    await m.download('m');
    expect(m.statuses['m']!.phase, ModelPhase.installed);
  });
}
