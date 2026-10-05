import 'package:flutter/material.dart';

import 'detail_models.dart';

/// Public image URLs are loaded without account credentials. Keep them on TLS.
String? douyinImageUrl(Object? value) {
  var source = text(value);
  if (source.startsWith('//')) source = 'https:$source';
  var uri = Uri.tryParse(source);
  if (uri == null || uri.userInfo.isNotEmpty) return null;
  if (uri.scheme == 'http' && uri.port == 80) {
    uri = uri.replace(scheme: 'https', port: 443);
  }
  if (uri.scheme != 'https' || uri.port != 443 || uri.host.isEmpty) return null;
  return uri.toString();
}

class DouyinQueueItem {
  DouyinQueueItem(Map<String, dynamic> data)
    : id = text(data['id']),
      title = text(data['title']),
      author = text(data['author']),
      cover = douyinImageUrl(data['cover']);

  final String id;
  final String title;
  final String author;
  final String? cover;

  bool get isUsable => id.isNotEmpty;
}

class DouyinAuthor {
  DouyinAuthor(Map<String, dynamic> data)
    : name = text(data['name']),
      avatar = douyinImageUrl(data['avatar']),
      description = text(data['description']);

  final String name;
  final String? avatar;
  final String description;
}

class DouyinDetail {
  DouyinDetail(Map<String, dynamic> data)
    : schemaVersion = count(data['schemaVersion']) ?? 0,
      id = text(data['id']),
      title = text(data['title']),
      description = text(data['description']),
      cover = douyinImageUrl(data['cover']),
      publishedAt = count(data['publishedAt']),
      durationMs = count(data['durationMs']),
      width = count(data['width']),
      height = count(data['height']),
      presentation = text(data['presentation']) == 'short' ? 'short' : 'long',
      author = DouyinAuthor(objectMap(data['author'])),
      stats = objectMap(data['stats']),
      library = objectMap(data['library']),
      notice = text(data['notice']);

  final int schemaVersion;
  final String id, title, description, presentation, notice;
  final String? cover;
  final int? publishedAt, durationMs, width, height;
  final DouyinAuthor author;
  final Map<String, dynamic> stats, library;

  bool get isShort => presentation == 'short';
  int? stat(String key) => count(stats[key]);
  double? get aspectRatio =>
      width != null && height != null && width! > 0 && height! > 0
          ? width! / height!
          : null;
  String get durationText =>
      durationMs == null ? '' : durationLabel(durationMs! ~/ 1000);
  String get publishedText => dateLabel(publishedAt);
}

ColorScheme douyinHostColors(Map<String, dynamic> values, bool dark) =>
    hostColors(values, dark);
