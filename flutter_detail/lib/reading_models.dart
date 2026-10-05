import 'detail_models.dart';

String platformLabel(String platform) => platform == 'XHS' ? '小红书' : '知乎';

String? readingImageUrl(Object? value, String platform) {
  var valueString = text(value);
  if (valueString.startsWith('//')) valueString = 'https:$valueString';
  var uri = Uri.tryParse(valueString);
  if (uri == null || uri.userInfo.isNotEmpty) return null;
  final roots =
      platform == 'XHS'
          ? ['xhscdn.com', 'xiaohongshu.com']
          : ['zhimg.com', 'zhihu.com'];
  if (!roots.any((root) => uri!.host == root || uri.host.endsWith('.$root'))) {
    return null;
  }
  if (uri.scheme == 'http' && uri.port == 80) {
    uri = uri.replace(scheme: 'https', port: uri.hasPort ? 443 : null);
  }
  if (uri.scheme != 'https' || uri.port != 443) return null;
  return uri.toString();
}

class ReaderDetail {
  ReaderDetail(Map<String, dynamic> data)
    : platform = text(data['platform']),
      title = text(data['title']),
      author = text(data['author']),
      authorDescription = text(data['authorDescription']),
      publishedAt = count(data['publishedAt']),
      avatar = readingImageUrl(data['avatar'], text(data['platform'])),
      stats = objectMap(data['stats']),
      library = objectMap(data['library']),
      blocks = objectList(data['blocks']),
      images =
          objectList(data['images'])
              .map((e) => readingImageUrl(e['url'], text(data['platform'])))
              .whereType<String>()
              .toList(),
      limited = data['limited'] == true,
      notice = text(data['notice']);
  final String platform, title, author, authorDescription, notice;
  final String? avatar;
  final int? publishedAt;
  final bool limited;
  final Map<String, dynamic> stats, library;
  final List<Map<String, dynamic>> blocks;
  final List<String> images;
  List<String> get allImages =>
      {
        ...images,
        ...blocks
            .where((b) => b['type'] == 'image')
            .map((b) => readingImageUrl(b['url'], platform))
            .whereType<String>(),
      }.toList();
}
