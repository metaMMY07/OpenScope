import 'package:flutter/material.dart';

Map<String, dynamic> objectMap(Object? value) =>
    value is Map
        ? value.map((key, value) => MapEntry(key.toString(), value))
        : <String, dynamic>{};
List<Map<String, dynamic>> objectList(Object? value) =>
    value is List
        ? value.whereType<Map>().map(objectMap).toList()
        : <Map<String, dynamic>>[];
int? count(Object? value) => value is num && value >= 0 ? value.toInt() : null;
String text(Object? value) => value is String ? value : '';

String compactCount(int? value) {
  if (value == null) return '—';
  if (value >= 100000000) return '${(value / 100000000).toStringAsFixed(1)}亿';
  if (value >= 10000) return '${(value / 10000).toStringAsFixed(1)}万';
  return value.toString();
}

String durationLabel(int? seconds) {
  if (seconds == null) return '';
  final hours = seconds ~/ 3600;
  final minutes = (seconds ~/ 60) % 60;
  final rest = (seconds % 60).toString().padLeft(2, '0');
  return hours > 0
      ? '$hours:${minutes.toString().padLeft(2, '0')}:$rest'
      : '$minutes:$rest';
}

String dateLabel(int? timestamp, {bool includeTime = false}) {
  if (timestamp == null) return '';
  final date = DateTime.fromMillisecondsSinceEpoch(timestamp * 1000).toLocal();
  final label =
      '${date.year}-${date.month.toString().padLeft(2, '0')}-${date.day.toString().padLeft(2, '0')}';
  return includeTime
      ? '$label ${date.hour.toString().padLeft(2, '0')}:${date.minute.toString().padLeft(2, '0')}'
      : label;
}

/// Images use no account headers. Accept only Bilibili's image origin.
String? imageUrl(Object? value) {
  var url = text(value);
  if (url.startsWith('//')) url = 'https:$url';
  var uri = Uri.tryParse(url);
  if (uri == null || uri.userInfo.isNotEmpty) {
    return null;
  }
  if (uri.host != 'hdslb.com' && !uri.host.endsWith('.hdslb.com')) return null;
  // Some public Bilibili responses still use HTTP image links. Only this
  // validated image origin is upgraded; requests themselves remain HTTPS.
  if (uri.scheme == 'http' && uri.port == 80) {
    uri = uri.replace(scheme: 'https', port: uri.hasPort ? 443 : null);
  }
  if (uri.scheme != 'https' || uri.port != 443) return null;
  return uri.toString();
}

ColorScheme hostColors(Map<String, dynamic> values, bool dark) {
  Color color(String key, Color fallback) =>
      count(values[key]) is int ? Color(count(values[key])!) : fallback;
  final base = ColorScheme.fromSeed(
    seedColor: color('primary', const Color(0xff6750a4)),
    brightness: dark ? Brightness.dark : Brightness.light,
  );
  return base.copyWith(
    primary: color('primary', base.primary),
    onPrimary: color('onPrimary', base.onPrimary),
    primaryContainer: color('primaryContainer', base.primaryContainer),
    onPrimaryContainer: color('onPrimaryContainer', base.onPrimaryContainer),
    secondary: color('secondary', base.secondary),
    onSecondary: color('onSecondary', base.onSecondary),
    secondaryContainer: color('secondaryContainer', base.secondaryContainer),
    onSecondaryContainer: color(
      'onSecondaryContainer',
      base.onSecondaryContainer,
    ),
    surface: color('surface', base.surface),
    onSurface: dark ? Colors.white : color('onSurface', base.onSurface),
    onSurfaceVariant:
        dark
            ? const Color(0xffe6e6e6)
            : color('onSurfaceVariant', base.onSurfaceVariant),
    surfaceContainerLow: color('surfaceContainerLow', base.surfaceContainerLow),
    surfaceContainer: color('surfaceContainer', base.surfaceContainer),
    surfaceContainerHigh: color(
      'surfaceContainerHigh',
      base.surfaceContainerHigh,
    ),
    outline: color('outline', base.outline),
    outlineVariant: color('outlineVariant', base.outlineVariant),
    error: color('error', base.error),
    onError: color('onError', base.onError),
  );
}

class VideoDetail {
  VideoDetail(Map<String, dynamic> data)
    : bvid =
          text(data['bvid']).isNotEmpty
              ? text(data['bvid'])
              : 'av${count(data['aid']) ?? 0}',
      aid = count(data['aid']) ?? 0,
      title = text(data['title']),
      description = text(data['description']),
      cover = imageUrl(data['cover']),
      publishedAt = count(data['publishedAt']),
      author = objectMap(data['author']),
      stats = objectMap(data['stats']),
      pages = objectList(data['pages']),
      cid = count(data['cid']) ?? 0,
      library = objectMap(data['library']),
      series = objectMap(data['series']);
  final String bvid, title, description;
  final String? cover;
  final int aid, cid;
  final int? publishedAt;
  final Map<String, dynamic> author, stats, library, series;
  final List<Map<String, dynamic>> pages;
  int? stat(String key) => count(stats[key]);
}
