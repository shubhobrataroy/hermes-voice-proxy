import 'dart:async';

import 'package:hermes_voice_proxy/models/model_types.dart';

/// In-memory [ModelManager] that records calls.
class FakeModelManager implements ModelManager {
  FakeModelManager(this.catalog, {Map<String, ModelStatus>? initial})
    : _statuses = {
        for (final m in catalog) m.id: const ModelStatus(),
        ...?initial,
      };

  @override
  final List<ModelSpec> catalog;
  final Map<String, ModelStatus> _statuses;
  final _controller = StreamController<Map<String, ModelStatus>>.broadcast();

  final List<String> downloads = [];
  final List<String> cancels = [];
  final List<String> deletes = [];

  @override
  Map<String, ModelStatus> get statuses => Map.unmodifiable(_statuses);

  @override
  Stream<Map<String, ModelStatus>> get changes => _controller.stream;

  void setStatus(String id, ModelStatus status) {
    _statuses[id] = status;
    _controller.add(statuses);
  }

  @override
  Future<void> init() async {}

  @override
  Future<void> download(String id) async => downloads.add(id);

  @override
  Future<void> cancel(String id) async => cancels.add(id);

  @override
  Future<void> delete(String id) async {
    deletes.add(id);
    setStatus(id, const ModelStatus());
  }

  @override
  String? installedPath(String id) =>
      _statuses[id]?.phase == ModelPhase.installed ? '/fake/$id' : null;

  @override
  ModelSpec? spec(String id) {
    for (final m in catalog) {
      if (m.id == id) return m;
    }
    return null;
  }

  @override
  Future<void> dispose() async => _controller.close();
}
