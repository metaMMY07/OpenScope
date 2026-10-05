import 'dart:async';
import 'dart:math' as math;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'detail_models.dart';
import 'reading_models.dart';
import 'reader_comments.dart';

class ReadingBridge {
  static const channel = MethodChannel('openscope/reading/v1');
  Future<Object?> call(String method, [Map<String, Object?>? args]) =>
      channel.invokeMethod(method, args);
}

class OpenScopeReadingApp extends StatefulWidget {
  const OpenScopeReadingApp({super.key});
  @override
  State<OpenScopeReadingApp> createState() => _OpenScopeReadingAppState();
}

class _OpenScopeReadingAppState extends State<OpenScopeReadingApp> {
  final bridge = ReadingBridge();
  Map<String, dynamic>? config;
  String? error;
  @override
  void initState() {
    super.initState();
    unawaited(_bootstrap());
  }

  Future<void> _bootstrap() async {
    try {
      final data = objectMap(await bridge.call('bootstrap'));
      if (mounted) {
        setState(() {
          config = data;
          error = null;
        });
      }
    } on PlatformException catch (e) {
      if (mounted) setState(() => error = e.message ?? '页面暂时无法打开');
    }
  }

  @override
  Widget build(BuildContext context) {
    final colors = hostColors(
      objectMap(config?['colors']),
      config?['dark'] == true,
    );
    return MaterialApp(
      title: 'OpenScope',
      initialRoute: '/',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        useMaterial3: true,
        colorScheme: colors,
        scaffoldBackgroundColor: colors.surface,
        dividerTheme: DividerThemeData(
          color: colors.outlineVariant.withValues(alpha: .5),
          thickness: 1,
        ),
        filledButtonTheme: FilledButtonThemeData(
          style: FilledButton.styleFrom(minimumSize: const Size(48, 40)),
        ),
      ),
      home:
          config == null
              ? Scaffold(
                body: SafeArea(
                  child: Center(
                    child:
                        error == null
                            ? const CircularProgressIndicator()
                            : Column(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Text(error!),
                                TextButton(
                                  onPressed: _bootstrap,
                                  child: const Text('重试'),
                                ),
                                TextButton(
                                  onPressed: () => bridge.call('close'),
                                  child: const Text('返回'),
                                ),
                              ],
                            ),
                  ),
                ),
              )
              : ReadingDetailScreen(
                bridge: bridge,
                entry: objectMap(config!['entry']),
                tablet: config!['tablet'] == true,
              ),
    );
  }
}

/// A lazily laid-out reader. Loaded content never embeds an official page or runs its scripts.
class ReadingDetailScreen extends StatefulWidget {
  const ReadingDetailScreen({
    super.key,
    required this.bridge,
    required this.entry,
    this.tablet = false,
  });
  final ReadingBridge bridge;
  final Map<String, dynamic> entry;
  final bool tablet;
  @override
  State<ReadingDetailScreen> createState() => _ReadingDetailScreenState();
}

class _ReadingDetailScreenState extends State<ReadingDetailScreen> {
  final scroll = ScrollController();
  final readerKey = GlobalKey(debugLabel: 'reader-scroll');
  final galleryKey = GlobalKey(debugLabel: 'reader-gallery');
  ReaderDetail? detail;
  String? error, errorCode;
  bool loading = true, libraryBusy = false;
  int request = 0;
  double fontSize = 18;
  @override
  void initState() {
    super.initState();
    ReadingBridge.channel.setMethodCallHandler((call) async {
      if (call.method == 'officialVerified' && mounted) {
        await _load(refresh: true);
      }
    });
    unawaited(_load());
  }

  @override
  void dispose() {
    request++;
    ReadingBridge.channel.setMethodCallHandler(null);
    scroll.dispose();
    super.dispose();
  }

  Future<void> _load({bool refresh = false}) async {
    final token = ++request;
    setState(() {
      loading = true;
      error = null;
      errorCode = null;
    });
    try {
      final value = ReaderDetail(
        objectMap(await widget.bridge.call('detail', {'refresh': refresh})),
      );
      if (!mounted || request != token) return;
      setState(() {
        detail = value;
        loading = false;
      });
    } on PlatformException catch (e) {
      if (!mounted || request != token || e.code == 'CANCELLED') return;
      setState(() {
        loading = false;
        error = e.message ?? '正文暂时无法加载';
        errorCode = e.code;
      });
    }
  }

  Future<void> _action(String method, [Map<String, Object?>? args]) async {
    try {
      await widget.bridge.call(method, args);
    } on PlatformException catch (e) {
      if (mounted) _message(e.message ?? '暂时无法完成此操作');
    }
  }

  void _message(String value) {
    ScaffoldMessenger.of(context).hideCurrentSnackBar();
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(value)));
  }

  Future<void> _library(String action) async {
    if (libraryBusy || detail == null) return;
    setState(() => libraryBusy = true);
    try {
      final flags = objectMap(
        await widget.bridge.call('library', {'action': action}),
      );
      if (mounted) {
        setState(() {
          detail!.library.clear();
          detail!.library.addAll(flags);
        });
      }
    } on PlatformException catch (e) {
      if (mounted) _message(e.message ?? '保存失败');
    } finally {
      if (mounted) setState(() => libraryBusy = false);
    }
  }

  void _readerSettings() {
    showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder:
          (sheetContext) => StatefulBuilder(
            builder:
                (context, updateSheet) => SafeArea(
                  child: Padding(
                    padding: const EdgeInsets.all(24),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          '阅读字号',
                          style: Theme.of(context).textTheme.titleLarge,
                        ),
                        Slider(
                          value: fontSize,
                          min: 16,
                          max: 24,
                          divisions: 8,
                          label: '${fontSize.round()}',
                          onChanged: (value) {
                            updateSheet(() => fontSize = value);
                            setState(() {});
                          },
                        ),
                        Text(
                          '字号随系统设置缩放，正文保持清晰的段落间距。',
                          style: Theme.of(context).textTheme.bodyMedium,
                        ),
                      ],
                    ),
                  ),
                ),
          ),
    );
  }

  void _viewImage(String url) {
    final current = detail;
    if (current == null) return;
    final images = current.allImages;
    final index = images.indexOf(url);
    if (index < 0) return;
    Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder:
            (_) => ReadingImageViewer(
              images: images,
              index: index,
              bridge: widget.bridge,
            ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final data = detail;
    final platform = data?.platform ?? text(widget.entry['platform']);
    return Scaffold(
      appBar: AppBar(
        title: Text(platformLabel(platform)),
        leading: IconButton(
          tooltip: '返回',
          onPressed: () => _action('close'),
          icon: const Icon(Icons.arrow_back_rounded),
        ),
        actions: [
          IconButton(
            tooltip: '阅读字号',
            onPressed: _readerSettings,
            icon: const Icon(Icons.text_fields_rounded),
          ),
          PopupMenuButton<String>(
            tooltip: '更多',
            onSelected: (value) => _action(value),
            itemBuilder:
                (_) => [
                  const PopupMenuItem(value: 'share', child: Text('分享')),
                  const PopupMenuItem(value: 'official', child: Text('打开官方页')),
                ],
          ),
        ],
      ),
      body: SafeArea(
        top: false,
        child: LayoutBuilder(
          builder: (context, constraints) {
            if (widget.tablet &&
                data != null &&
                platform == 'XHS' &&
                data.images.isNotEmpty &&
                constraints.maxWidth >= 900 &&
                MediaQuery.orientationOf(context) == Orientation.landscape &&
                constraints.maxWidth > constraints.maxHeight) {
              return _xhsTablet(data, constraints);
            }
            if (widget.tablet &&
                data != null &&
                platform == 'ZHIHU' &&
                constraints.maxWidth >= 1000 &&
                MediaQuery.orientationOf(context) == Orientation.landscape &&
                constraints.maxWidth > constraints.maxHeight) {
              return _zhihuTablet(data);
            }
            return Align(
              alignment: Alignment.topCenter,
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 760),
                child: _reader(data, platform),
              ),
            );
          },
        ),
      ),
    );
  }

  Widget _xhsTablet(ReaderDetail data, BoxConstraints viewport) {
    final colors = Theme.of(context).colorScheme;
    final sideWidth = (math.min(viewport.maxWidth, 1600) * .42).clamp(
      360.0,
      560.0,
    );
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 1600),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(20, 8, 20, 20),
          child: Row(
            key: const ValueKey('xhs-tablet-two-pane'),
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Expanded(
                child: Material(
                  color: colors.surfaceContainerLow,
                  borderRadius: BorderRadius.circular(24),
                  clipBehavior: Clip.antiAlias,
                  child: LayoutBuilder(
                    builder:
                        (context, gallery) => ReaderGallery(
                          key: galleryKey,
                          images: data.images,
                          onOpen: _viewImage,
                          height: gallery.maxHeight,
                          showNavigation: true,
                        ),
                  ),
                ),
              ),
              const SizedBox(width: 24),
              SizedBox(
                width: sideWidth,
                child: Column(
                  children: [
                    Expanded(
                      child: _reader(
                        data,
                        data.platform,
                        showGallery: false,
                        showActions: false,
                      ),
                    ),
                    Padding(
                      padding: const EdgeInsets.only(top: 8),
                      child: _actions(data),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _zhihuTablet(ReaderDetail data) {
    final colors = Theme.of(context).colorScheme;
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 1180),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(24, 8, 24, 16),
          child: Row(
            key: const ValueKey('zhihu-tablet-reading'),
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Expanded(
                child: _reader(
                  data,
                  data.platform,
                  showHeader: false,
                  showActions: false,
                ),
              ),
              const SizedBox(width: 24),
              SizedBox(
                width: 288,
                child: Material(
                  color: colors.surfaceContainerLow,
                  borderRadius: BorderRadius.circular(24),
                  clipBehavior: Clip.antiAlias,
                  child: SingleChildScrollView(
                    key: const PageStorageKey('zhihu-context'),
                    padding: const EdgeInsets.all(20),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          '关于这篇内容',
                          style: Theme.of(context).textTheme.titleMedium,
                        ),
                        const SizedBox(height: 20),
                        _metadata(data, data.platform, includeTitle: false),
                        _actions(data),
                        const SizedBox(height: 8),
                        TextButton.icon(
                          onPressed: _readerSettings,
                          icon: const Icon(Icons.text_fields_rounded),
                          label: const Text('阅读字号'),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _reader(
    ReaderDetail? data,
    String platform, {
    bool showGallery = true,
    bool showHeader = true,
    bool showActions = true,
  }) => Scrollbar(
    controller: scroll,
    child: CustomScrollView(
      key: readerKey,
      controller: scroll,
      cacheExtent: 400,
      slivers: [
        if (loading)
          const SliverToBoxAdapter(
            child: LinearProgressIndicator(minHeight: 2),
          ),
        if (data == null)
          SliverPadding(
            padding: const EdgeInsets.all(20),
            sliver: SliverToBoxAdapter(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    text(widget.entry['title']),
                    style: Theme.of(context).textTheme.headlineSmall,
                  ),
                  const SizedBox(height: 24),
                  Text(
                    error ?? '正在读取正文…',
                    style: Theme.of(context).textTheme.bodyLarge,
                  ),
                  if (!loading) ...[
                    const SizedBox(height: 16),
                    Wrap(
                      spacing: 12,
                      runSpacing: 8,
                      children: [
                        FilledButton.tonal(
                          onPressed: _load,
                          child: const Text('重试'),
                        ),
                        OutlinedButton(
                          onPressed:
                              () => _action('official', {
                                'login': errorCode == 'LOGIN_REQUIRED',
                              }),
                          child: Text(
                            errorCode == 'LOGIN_REQUIRED' ? '官方页登录' : '打开官方页',
                          ),
                        ),
                      ],
                    ),
                  ],
                ],
              ),
            ),
          ),
        if (data != null) ...[
          if (showGallery && platform == 'XHS' && data.images.isNotEmpty)
            SliverToBoxAdapter(
              child: ReaderGallery(
                key: galleryKey,
                images: data.images,
                onOpen: _viewImage,
                showNavigation: widget.tablet,
              ),
            ),
          SliverPadding(
            padding: const EdgeInsets.fromLTRB(20, 20, 20, 12),
            sliver: SliverToBoxAdapter(
              child:
                  showHeader
                      ? _metadata(data, platform)
                      : Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          SelectableText(
                            data.title,
                            style: Theme.of(context).textTheme.headlineSmall
                                ?.copyWith(fontWeight: FontWeight.w700),
                          ),
                          const SizedBox(height: 12),
                          const Divider(),
                        ],
                      ),
            ),
          ),
          SliverPadding(
            padding: const EdgeInsets.symmetric(horizontal: 20),
            sliver: SliverList.builder(
              itemCount: data.blocks.length,
              itemBuilder:
                  (context, index) => ReaderBlock(
                    block: data.blocks[index],
                    platform: platform,
                    fontSize: fontSize,
                    onImage: _viewImage,
                    onOfficial: () => _action('official'),
                    onLink: (url) => _action('official', {'url': url}),
                  ),
            ),
          ),
          if (showActions)
            SliverPadding(
              padding: const EdgeInsets.fromLTRB(16, 20, 16, 40),
              sliver: SliverToBoxAdapter(child: _actions(data)),
            ),
          if (error != null)
            SliverToBoxAdapter(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Text(error!),
              ),
            ),
          if (platform == 'ZHIHU')
            SliverPadding(
              padding: const EdgeInsets.fromLTRB(20, 8, 20, 24),
              sliver: SliverList.builder(
                itemCount: 1,
                itemBuilder:
                    (_, index) => ReaderCommentsSection(
                      key: ValueKey('zhihu-comments:$request'),
                      total: count(data.stats['comments']),
                      call: widget.bridge.call,
                      onOfficial: () => _action('official'),
                    ),
              ),
            ),
          const SliverToBoxAdapter(child: SizedBox(height: 24)),
        ],
      ],
    ),
  );

  Widget _metadata(
    ReaderDetail data,
    String platform, {
    bool includeTitle = true,
  }) {
    final colors = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            if (data.avatar != null)
              Padding(
                padding: const EdgeInsets.only(right: 12),
                child: ClipOval(
                  child: ReaderImage(
                    url: data.avatar!,
                    width: 44,
                    height: 44,
                    fit: BoxFit.cover,
                  ),
                ),
              ),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    data.author,
                    style: Theme.of(context).textTheme.titleMedium,
                  ),
                  if (data.authorDescription.isNotEmpty)
                    Text(
                      data.authorDescription,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                  if (data.publishedAt != null)
                    Text(
                      dateLabel(data.publishedAt, includeTime: true),
                      style: Theme.of(context).textTheme.bodySmall?.copyWith(
                        color: colors.onSurfaceVariant,
                      ),
                    ),
                ],
              ),
            ),
          ],
        ),
        const SizedBox(height: 20),
        if (includeTitle)
          SelectableText(
            data.title,
            style: Theme.of(
              context,
            ).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w700),
          ),
        if (data.stats.isNotEmpty) ...[
          const SizedBox(height: 14),
          Wrap(
            spacing: 16,
            runSpacing: 8,
            children: [
              for (final stat in data.stats.entries)
                if (count(stat.value) != null)
                  Text(
                    '${_statLabel(stat.key, platform)} ${compactCount(count(stat.value))}',
                    style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                      color: colors.onSurfaceVariant,
                    ),
                  ),
            ],
          ),
        ],
        if (data.notice.isNotEmpty || data.limited) ...[
          const SizedBox(height: 16),
          Container(
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(
              color: colors.surfaceContainerHigh,
              borderRadius: BorderRadius.circular(20),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  data.notice.isNotEmpty
                      ? data.notice
                      : '此内容仅返回可阅读的部分，请在官方页继续查看。',
                ),
                TextButton(
                  onPressed: () => _action('official'),
                  child: const Text('在官方页继续'),
                ),
              ],
            ),
          ),
        ],
        const SizedBox(height: 16),
        Divider(color: colors.outlineVariant),
      ],
    );
  }

  Widget _actions(ReaderDetail data) {
    final colors = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: colors.surfaceContainerLow,
        borderRadius: BorderRadius.circular(24),
      ),
      child: Wrap(
        spacing: 8,
        runSpacing: 4,
        children: [
          TextButton.icon(
            onPressed: libraryBusy ? null : () => _library('favorite'),
            icon: Icon(
              data.library['favorite'] == true
                  ? Icons.bookmark_rounded
                  : Icons.bookmark_border_rounded,
            ),
            label: Text(
              data.library['favorite'] == true ? '已收藏 · 本地' : '收藏 · 本地',
            ),
          ),
          TextButton.icon(
            onPressed: libraryBusy ? null : () => _library('later'),
            icon: const Icon(Icons.schedule_rounded),
            label: Text(data.library['later'] == true ? '已加入稍后' : '稍后再看'),
          ),
          TextButton.icon(
            onPressed: () => _action('official'),
            icon: const Icon(Icons.chat_bubble_outline_rounded),
            label: const Text('官方页评论'),
          ),
        ],
      ),
    );
  }
}

String _statLabel(String key, String platform) => switch (key) {
  'likes' => platform == 'ZHIHU' ? '赞同' : '点赞',
  'favorites' => '收藏',
  'comments' => '评论',
  'shares' => '分享',
  'views' => '阅读',
  _ => key,
};

class ReaderBlock extends StatelessWidget {
  const ReaderBlock({
    super.key,
    required this.block,
    required this.platform,
    required this.fontSize,
    required this.onImage,
    required this.onOfficial,
    required this.onLink,
  });
  final Map<String, dynamic> block;
  final String platform;
  final double fontSize;
  final ValueChanged<String> onImage, onLink;
  final VoidCallback onOfficial;
  @override
  Widget build(BuildContext context) {
    final kind = text(block['type']), value = text(block['text']);
    final colors = Theme.of(context).colorScheme;
    Widget child;
    if (kind == 'image') {
      final url = readingImageUrl(block['url'], platform);
      child =
          url == null
              ? const Text('图片需在官方页查看')
              : GestureDetector(
                onTap: () => onImage(url),
                child: ClipRRect(
                  borderRadius: BorderRadius.circular(16),
                  child: ReaderImage(url: url, fit: BoxFit.fitWidth),
                ),
              );
    } else if (kind == 'unsupported') {
      child = OutlinedButton.icon(
        onPressed: onOfficial,
        icon: const Icon(Icons.open_in_new_rounded),
        label: Text(value.isEmpty ? '在官方页查看此内容' : value),
      );
    } else if (kind == 'link') {
      child = TextButton(
        onPressed: () => onLink(text(block['url'])),
        child: Text(value, textAlign: TextAlign.start),
      );
    } else {
      child = SelectableText(
        value,
        style: TextStyle(
          fontSize: kind == 'heading' ? fontSize + 4 : fontSize,
          height: 1.65,
          fontWeight: kind == 'heading' ? FontWeight.w700 : FontWeight.w400,
          fontFamily: kind == 'code' ? 'monospace' : null,
          color: colors.onSurface,
        ),
      );
      if (kind == 'quote' || kind == 'code') {
        child = Container(
          padding: const EdgeInsets.all(16),
          decoration: BoxDecoration(
            color: colors.surfaceContainerLow,
            borderRadius: BorderRadius.circular(16),
            border:
                kind == 'quote'
                    ? Border.all(color: colors.outlineVariant)
                    : null,
          ),
          child: child,
        );
      }
    }
    return Padding(padding: const EdgeInsets.only(bottom: 18), child: child);
  }
}

class ReaderImage extends StatelessWidget {
  const ReaderImage({
    super.key,
    required this.url,
    this.width,
    this.height,
    this.fit = BoxFit.contain,
  });
  final String url;
  final double? width, height;
  final BoxFit fit;
  @override
  Widget build(BuildContext context) {
    final decodeWidth = ((width?.isFinite == true
                ? width!
                : MediaQuery.sizeOf(context).width) *
            MediaQuery.devicePixelRatioOf(context))
        .round()
        .clamp(128, 1440);
    return Image.network(
      url,
      width: width,
      height: height,
      fit: fit,
      cacheWidth: decodeWidth,
      filterQuality: FilterQuality.medium,
      gaplessPlayback: true,
      loadingBuilder:
          (context, child, progress) =>
              progress == null
                  ? child
                  : SizedBox(
                    width: width,
                    height: height ?? 180,
                    child: Center(
                      child: CircularProgressIndicator(
                        strokeWidth: 2,
                        value:
                            progress.expectedTotalBytes == null
                                ? null
                                : progress.cumulativeBytesLoaded /
                                    progress.expectedTotalBytes!,
                      ),
                    ),
                  ),
      errorBuilder:
          (_, _, _) => SizedBox(
            height: height ?? 180,
            width: width,
            child: const Center(
              child: Icon(Icons.image_not_supported_outlined),
            ),
          ),
    );
  }
}

class ReaderGallery extends StatefulWidget {
  const ReaderGallery({
    super.key,
    required this.images,
    required this.onOpen,
    this.height,
    this.showNavigation = false,
  });
  final List<String> images;
  final ValueChanged<String> onOpen;
  final double? height;
  final bool showNavigation;
  @override
  State<ReaderGallery> createState() => _ReaderGalleryState();
}

class _ReaderGalleryState extends State<ReaderGallery> {
  int index = 0;
  final pages = PageController();
  @override
  void dispose() {
    pages.dispose();
    super.dispose();
  }

  @override
  void didUpdateWidget(ReaderGallery oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (index >= widget.images.length && widget.images.isNotEmpty) {
      index = widget.images.length - 1;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && pages.hasClients) pages.jumpToPage(index);
      });
    }
  }

  void _turn(int page) => pages.animateToPage(
    page,
    duration: const Duration(milliseconds: 260),
    curve: Curves.easeOutCubic,
  );
  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder:
        (context, viewport) => SizedBox(
          height: widget.height ?? math.min(viewport.maxWidth * 1.15, 540),
          child: Stack(
            children: [
              PageView.builder(
                controller: pages,
                itemCount: widget.images.length,
                onPageChanged: (value) => setState(() => index = value),
                itemBuilder:
                    (_, i) => GestureDetector(
                      onTap: () => widget.onOpen(widget.images[i]),
                      child: SizedBox.expand(
                        child: ReaderImage(url: widget.images[i]),
                      ),
                    ),
              ),
              if (widget.showNavigation && widget.images.length > 1) ...[
                Positioned(
                  left: 12,
                  top: 0,
                  bottom: 0,
                  child: Center(
                    child: IconButton.filledTonal(
                      tooltip: '上一张',
                      onPressed: index > 0 ? () => _turn(index - 1) : null,
                      style: IconButton.styleFrom(
                        backgroundColor: Colors.black.withValues(alpha: .6),
                        foregroundColor: Colors.white,
                      ),
                      icon: const Icon(Icons.chevron_left_rounded),
                    ),
                  ),
                ),
                Positioned(
                  right: 12,
                  top: 0,
                  bottom: 0,
                  child: Center(
                    child: IconButton.filledTonal(
                      tooltip: '下一张',
                      onPressed:
                          index < widget.images.length - 1
                              ? () => _turn(index + 1)
                              : null,
                      style: IconButton.styleFrom(
                        backgroundColor: Colors.black.withValues(alpha: .6),
                        foregroundColor: Colors.white,
                      ),
                      icon: const Icon(Icons.chevron_right_rounded),
                    ),
                  ),
                ),
              ],
              Positioned(
                bottom: 12,
                right: 16,
                child: Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 12,
                    vertical: 6,
                  ),
                  decoration: BoxDecoration(
                    color: Colors.black.withValues(alpha: .65),
                    borderRadius: BorderRadius.circular(16),
                  ),
                  child: Text(
                    '${index + 1} / ${widget.images.length}',
                    style: const TextStyle(color: Colors.white),
                  ),
                ),
              ),
            ],
          ),
        ),
  );
}

class ReadingImageViewer extends StatefulWidget {
  const ReadingImageViewer({
    super.key,
    required this.images,
    required this.index,
    required this.bridge,
  });
  final List<String> images;
  final int index;
  final ReadingBridge bridge;
  @override
  State<ReadingImageViewer> createState() => _ReadingImageViewerState();
}

class _ReadingImageViewerState extends State<ReadingImageViewer> {
  late final pages = PageController(initialPage: widget.index);
  late int index = widget.index;
  bool saving = false;
  @override
  void dispose() {
    pages.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    if (saving) return;
    setState(() => saving = true);
    try {
      await widget.bridge.call('saveImage', {'url': widget.images[index]});
      if (mounted) {
        ScaffoldMessenger.of(
          context,
        ).showSnackBar(const SnackBar(content: Text('已保存到相册')));
      }
    } on PlatformException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(
          context,
        ).showSnackBar(SnackBar(content: Text(e.message ?? '图片暂时保存失败')));
      }
    } finally {
      if (mounted) setState(() => saving = false);
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: Colors.black,
    appBar: AppBar(
      backgroundColor: Colors.black,
      foregroundColor: Colors.white,
      title: Text('${index + 1} / ${widget.images.length}'),
      actions: [
        IconButton(
          tooltip: '保存图片',
          onPressed: saving ? null : _save,
          icon:
              saving
                  ? const SizedBox(
                    width: 20,
                    height: 20,
                    child: CircularProgressIndicator(
                      strokeWidth: 2,
                      color: Colors.white,
                    ),
                  )
                  : const Icon(Icons.download_rounded),
        ),
      ],
    ),
    body: SafeArea(
      child: PageView.builder(
        controller: pages,
        itemCount: widget.images.length,
        onPageChanged: (value) => setState(() => index = value),
        itemBuilder:
            (_, i) => _ZoomImage(
              key: ValueKey(widget.images[i]),
              url: widget.images[i],
            ),
      ),
    ),
  );
}

class _ZoomImage extends StatefulWidget {
  const _ZoomImage({super.key, required this.url});
  final String url;
  @override
  State<_ZoomImage> createState() => _ZoomImageState();
}

class _ZoomImageState extends State<_ZoomImage>
    with SingleTickerProviderStateMixin {
  final transform = TransformationController();
  late final animationController = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 200),
  );
  Animation<Matrix4>? animation;
  Offset tapPosition = Offset.zero;
  bool zoomed = false;
  @override
  void initState() {
    super.initState();
    animationController.addListener(() {
      if (animation != null) transform.value = animation!.value;
    });
  }

  @override
  void dispose() {
    animationController.dispose();
    transform.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => GestureDetector(
    onDoubleTapDown: (details) => tapPosition = details.localPosition,
    onDoubleTap: () {
      animationController.stop();
      final target =
          zoomed
              ? Matrix4.identity()
              : (Matrix4.identity()
                ..translate(-tapPosition.dx, -tapPosition.dy)
                ..scale(2.0));
      animation = Matrix4Tween(begin: transform.value, end: target).animate(
        CurvedAnimation(
          parent: animationController,
          curve: Curves.easeOutCubic,
        ),
      );
      setState(() {
        zoomed = !zoomed;
      });
      animationController.forward(from: 0);
    },
    child: InteractiveViewer(
      transformationController: transform,
      minScale: 1,
      maxScale: 4,
      panEnabled: zoomed,
      onInteractionStart: (_) => animationController.stop(),
      onInteractionEnd:
          (_) => setState(
            () => zoomed = transform.value.getMaxScaleOnAxis() > 1.05,
          ),
      child: Center(child: ReaderImage(url: widget.url)),
    ),
  );
}
