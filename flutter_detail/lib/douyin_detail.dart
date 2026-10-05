import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'detail_models.dart';
import 'douyin_models.dart';

void main() => runApp(const DouyinDetailApp());

class DouyinDetailBridge {
  static const channel = MethodChannel('openscope/douyin_detail/v1');

  Future<Object?> call(String method, [Map<String, Object?>? arguments]) =>
      channel.invokeMethod(method, arguments);
}

class DouyinDetailApp extends StatefulWidget {
  const DouyinDetailApp({super.key});

  @override
  State<DouyinDetailApp> createState() => _DouyinDetailAppState();
}

class _DouyinDetailAppState extends State<DouyinDetailApp> {
  final bridge = DouyinDetailBridge();
  Map<String, dynamic>? bootstrap;
  String? error;

  @override
  void initState() {
    super.initState();
    unawaited(_bootstrap());
  }

  Future<void> _bootstrap() async {
    try {
      final data = objectMap(await bridge.call('bootstrap'));
      if (data['schemaVersion'] != 1) {
        throw const FormatException('不支持的抖音详情数据版本');
      }
      if (mounted) {
        setState(() {
          bootstrap = data;
          error = null;
        });
      }
    } on PlatformException catch (failure) {
      if (mounted) setState(() => error = failure.message ?? '详情页暂时无法打开');
    } on FormatException catch (failure) {
      if (mounted) setState(() => error = failure.message);
    }
  }

  @override
  Widget build(BuildContext context) {
    final dark = bootstrap?['dark'] == true;
    final colors = douyinHostColors(objectMap(bootstrap?['colors']), dark);
    return MaterialApp(
      title: 'OpenScope',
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
          bootstrap == null
              ? _BootstrapStatus(
                error: error,
                onRetry: _bootstrap,
                onClose: () => bridge.call('close'),
              )
              : DouyinDetailScreen(
                bridge: bridge,
                entry: objectMap(bootstrap!['entry']),
                queue: objectList(bootstrap!['queue']),
              ),
    );
  }
}

class _BootstrapStatus extends StatelessWidget {
  const _BootstrapStatus({
    required this.error,
    required this.onRetry,
    required this.onClose,
  });

  final String? error;
  final VoidCallback onRetry;
  final VoidCallback onClose;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: SafeArea(
      child: Center(
        child:
            error == null
                ? const CircularProgressIndicator()
                : Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 24),
                      child: Text(error!, textAlign: TextAlign.center),
                    ),
                    TextButton(onPressed: onRetry, child: const Text('重试')),
                    TextButton(onPressed: onClose, child: const Text('返回')),
                  ],
                ),
      ),
    ),
  );
}

class DouyinDetailScreen extends StatefulWidget {
  const DouyinDetailScreen({
    super.key,
    required this.bridge,
    required this.entry,
    this.queue = const [],
    this.nativePlayer = true,
  });

  final DouyinDetailBridge bridge;
  final Map<String, dynamic> entry;
  final List<Map<String, dynamic>> queue;
  final bool nativePlayer;

  @override
  DouyinDetailScreenState createState() => DouyinDetailScreenState();
}

class DouyinDetailScreenState extends State<DouyinDetailScreen> {
  late final List<DouyinQueueItem> items;
  final PageController pages = PageController();
  GlobalKey _nativePlayerKey = GlobalKey(debugLabel: 'douyin-player');
  DouyinDetail? detail;
  int activeIndex = 0;
  int selection = 0;
  int playRequest = 0;
  int? playDurationMs;
  bool loading = true;
  bool videoPending = true;
  bool wasShort = false;
  bool? modeOverride;
  bool fullscreen = false;
  bool controlsVisible = false;
  bool libraryBusy = false;
  String? detailError;
  String? playError;

  DouyinQueueItem get activeItem => items[activeIndex];
  bool get shortMode => modeOverride ?? detail?.isShort ?? wasShort;
  double get _playerAspectRatio => detail?.aspectRatio ?? 16 / 9;

  @override
  void initState() {
    super.initState();
    final entry = DouyinQueueItem(widget.entry);
    final seen = <String>{};
    items = [
      for (final map in widget.queue)
        if (DouyinQueueItem(map).isUsable && seen.add(text(map['id'])))
          DouyinQueueItem(map),
    ];
    if (entry.isUsable && seen.add(entry.id)) items.add(entry);
    if (items.isEmpty) {
      items.add(
        DouyinQueueItem({'id': '', 'title': text(widget.entry['title'])}),
      );
    }
    final entryIndex = items.indexWhere((item) => item.id == entry.id);
    activeIndex = entryIndex < 0 ? 0 : entryIndex;
    DouyinDetailBridge.channel.setMethodCallHandler(handleNativeCall);
    unawaited(_selectIndex(activeIndex));
  }

  @override
  void dispose() {
    DouyinDetailBridge.channel.setMethodCallHandler(null);
    pages.dispose();
    super.dispose();
  }

  Future<void> handleNativeCall(MethodCall call) async {
    if (!mounted) return;
    switch (call.method) {
      case 'fullscreenChanged':
        setState(() => fullscreen = call.arguments == true);
      case 'controlsVisibility':
        final event = objectMap(call.arguments);
        if (count(event['selection']) != selection) return;
        final visible = event['visible'] == true;
        if (visible != controlsVisible) {
          setState(() => controlsVisible = visible);
        }
      case 'officialVerified':
      case 'officialReturned':
        unawaited(_refreshDetail());
      case 'playbackState':
        final event = objectMap(call.arguments);
        if (count(event['selection']) != selection) return;
        final state = text(event['state']);
        setState(() {
          videoPending = state == 'buffering';
          if (state == 'ready' || state == 'ended' || state == 'idle') {
            videoPending = false;
          }
          if (state == 'error') {
            videoPending = false;
            playError =
                text(event['message']).isEmpty
                    ? '视频暂时无法播放'
                    : text(event['message']);
          } else if (state == 'ready') {
            playError = null;
          }
        });
      case 'verticalSwipe':
        final event = objectMap(call.arguments);
        if (count(event['selection']) != selection || !shortMode) {
          return;
        }
        final rawDirection = event['direction'];
        final direction = rawDirection is num ? rawDirection.toInt() : null;
        if (direction == null || direction == 0) return;
        final next = activeIndex + (direction > 0 ? 1 : -1);
        if (next < 0 || next >= items.length) {
          _notice(next < 0 ? '已经是本次搜索结果的第一条' : '已到本次搜索结果末尾');
          return;
        }
        unawaited(_selectIndex(next, animatePage: true));
    }
  }

  Future<void> _selectIndex(int index, {bool animatePage = false}) async {
    if (index < 0 || index >= items.length) return;
    final item = items[index];
    final token = ++selection;
    ++playRequest;
    setState(() {
      activeIndex = index;
      detail = null;
      modeOverride = null;
      controlsVisible = false;
      _nativePlayerKey = GlobalKey(debugLabel: 'douyin-player-$token');
      loading = true;
      videoPending = true;
      detailError = null;
      playError = null;
      playDurationMs = null;
      libraryBusy = false;
    });

    // Let Flutter detach the old platform view before native selection releases it.
    await WidgetsBinding.instance.endOfFrame;
    if (!mounted || token != selection) return;
    if (animatePage && pages.hasClients) {
      await pages.animateToPage(
        index,
        duration: const Duration(milliseconds: 220),
        curve: Curves.easeOutCubic,
      );
      if (!mounted || token != selection) return;
    }

    try {
      await widget.bridge.call('select', {'id': item.id, 'selection': token});
      final loaded = await _fetchDetail(item.id, token);
      if (!mounted || token != selection) return;
      setState(() {
        detail = loaded;
        wasShort = modeOverride ?? loaded.isShort;
        loading = false;
      });
      if (loaded.notice.isNotEmpty) _notice(loaded.notice);
      if (shortMode) _alignShortPage(index);
      unawaited(_play(token));
    } on PlatformException catch (failure) {
      if (!mounted || token != selection) return;
      setState(() {
        loading = false;
        videoPending = false;
        detailError = failure.message ?? '视频信息暂时无法加载';
      });
    } on FormatException catch (failure) {
      if (!mounted || token != selection) return;
      setState(() {
        loading = false;
        videoPending = false;
        detailError = failure.message;
      });
    }
  }

  void _alignShortPage(int index) {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && pages.hasClients && pages.page?.round() != index) {
        pages.jumpToPage(index);
      }
    });
  }

  Future<void> _play(int token, {bool? shortMode}) async {
    final current = detail;
    if (current == null || token != selection) return;
    final requestedMode = shortMode ?? this.shortMode;
    final request = ++playRequest;
    setState(() {
      videoPending = true;
      playError = null;
    });
    try {
      final result = objectMap(
        await widget.bridge.call('play', {
          'id': current.id,
          'selection': token,
          'shortMode': requestedMode,
        }),
      );
      if (!mounted || token != selection || request != playRequest) return;
      setState(() {
        playDurationMs = count(result['durationMs']);
        // A mode-only native play call can keep the same ready player and emit no
        // new event. Use the state returned by the command to settle its spinner.
        videoPending =
            widget.nativePlayer && text(result['state']) == 'buffering';
      });
    } on PlatformException catch (failure) {
      if (!mounted ||
          token != selection ||
          request != playRequest ||
          failure.code == 'CANCELLED') {
        return;
      }
      setState(() {
        videoPending = false;
        playError = failure.message ?? '视频暂时无法播放';
      });
    }
  }

  Future<void> _refreshDetail() async {
    final current = detail;
    if (current == null) {
      unawaited(_selectIndex(activeIndex));
      return;
    }
    final token = selection;
    final currentMode = shortMode;
    try {
      final updated = await _fetchDetail(current.id, token, refresh: true);
      if (!mounted || token != selection) return;
      setState(() {
        detail = updated;
        // Detail refresh is metadata-only; changing native gesture mode here
        // would desynchronize Dart/native or require replacing the player.
        modeOverride = currentMode;
        wasShort = currentMode;
      });
      if (shortMode) _alignShortPage(activeIndex);
      if (updated.notice.isNotEmpty) _notice(updated.notice);
    } on PlatformException catch (failure) {
      if (!mounted || token != selection) return;
      _notice(failure.message ?? '官方页面返回后刷新失败');
    } on FormatException catch (failure) {
      if (!mounted || token != selection) return;
      _notice(failure.message);
    }
  }

  Future<DouyinDetail> _fetchDetail(
    String id,
    int token, {
    bool refresh = false,
  }) async {
    final raw = objectMap(
      await widget.bridge.call('detail', {
        'id': id,
        'selection': token,
        if (refresh) 'refresh': true,
      }),
    );
    final loaded = DouyinDetail(raw);
    if (loaded.schemaVersion != 1) {
      throw const FormatException('视频详情数据格式不受支持');
    }
    if (loaded.id != id) {
      throw const FormatException('返回的视频与当前选择不一致');
    }
    return loaded;
  }

  Future<void> _retryPlay() async {
    final current = detail;
    if (current == null) {
      unawaited(_selectIndex(activeIndex));
      return;
    }
    final token = selection;
    final request = ++playRequest;
    setState(() {
      videoPending = true;
      playError = null;
    });
    try {
      final updated = await _fetchDetail(current.id, token, refresh: true);
      if (!mounted || token != selection || request != playRequest) return;
      setState(() {
        detail = updated;
        wasShort = modeOverride ?? updated.isShort;
      });
      if (shortMode) _alignShortPage(activeIndex);
      await _play(token);
    } on PlatformException catch (failure) {
      if (!mounted || token != selection || request != playRequest) return;
      setState(() {
        videoPending = false;
        playError = failure.message ?? '视频地址刷新失败，请打开官方页面恢复';
      });
    } on FormatException catch (failure) {
      if (!mounted || token != selection || request != playRequest) return;
      setState(() {
        videoPending = false;
        playError = failure.message;
      });
    }
  }

  Future<void> _setViewingMode(bool short) async {
    final current = detail;
    if (current == null || short == shortMode) return;
    final token = selection;
    ++playRequest;
    setState(() {
      modeOverride = short;
      wasShort = short;
      videoPending = true;
      playError = null;
    });
    if (short) _alignShortPage(activeIndex);
    await _play(token, shortMode: short);
  }

  Future<void> _library(String action) async {
    if (libraryBusy || detail == null) return;
    final token = selection;
    setState(() => libraryBusy = true);
    try {
      final flags = objectMap(
        await widget.bridge.call('library', {'action': action}),
      );
      if (mounted && token == selection && detail != null) {
        setState(() {
          detail = DouyinDetail({
            'schemaVersion': 1,
            'id': detail!.id,
            'title': detail!.title,
            'description': detail!.description,
            'cover': detail!.cover,
            'publishedAt': detail!.publishedAt,
            'durationMs': detail!.durationMs,
            'width': detail!.width,
            'height': detail!.height,
            'presentation': detail!.presentation,
            'author': {
              'name': detail!.author.name,
              'avatar': detail!.author.avatar,
              'description': detail!.author.description,
            },
            'stats': detail!.stats,
            'library': flags,
            'notice': detail!.notice,
          });
        });
      }
    } on PlatformException catch (failure) {
      _notice(failure.message ?? '本地保存失败');
    } finally {
      if (mounted) setState(() => libraryBusy = false);
    }
  }

  Future<void> _official() async {
    try {
      await widget.bridge.call('official');
    } on PlatformException catch (failure) {
      _notice(failure.message ?? '暂时无法打开抖音官方页面');
    }
  }

  Future<void> _share() async {
    try {
      await widget.bridge.call('share');
    } on PlatformException catch (failure) {
      _notice(failure.message ?? '暂时无法分享');
    }
  }

  Future<void> _setFullscreen(bool enabled) async {
    try {
      await widget.bridge.call('fullscreen', {'enabled': enabled});
      if (mounted) setState(() => fullscreen = enabled);
    } on PlatformException catch (failure) {
      _notice(failure.message ?? '暂时无法切换全屏');
    }
  }

  Future<void> _back() async {
    if (fullscreen) {
      await _setFullscreen(false);
      return;
    }
    await widget.bridge.call('close');
  }

  void _notice(String message) {
    if (!mounted || message.isEmpty) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text(message), behavior: SnackBarBehavior.floating),
    );
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop) unawaited(_back());
      },
      child: Scaffold(
        backgroundColor: fullscreen || wasShort ? Colors.black : colors.surface,
        body: SafeArea(top: !fullscreen, bottom: !fullscreen, child: _body()),
      ),
    );
  }

  Widget _body() {
    if (fullscreen) return _fullscreenView();
    if (detail == null) return wasShort ? _shortView() : _statusView();
    if (shortMode) return _shortView();
    return _longView();
  }

  Widget _statusView() => Center(
    child: ConstrainedBox(
      constraints: const BoxConstraints(maxWidth: 420),
      child: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            if (loading) ...[
              const CircularProgressIndicator(),
              const SizedBox(height: 16),
              Text('正在读取视频详情', style: Theme.of(context).textTheme.bodyLarge),
            ] else ...[
              const Icon(Icons.error_outline_rounded, size: 36),
              const SizedBox(height: 12),
              Text(detailError ?? '视频信息暂时无法加载', textAlign: TextAlign.center),
              const SizedBox(height: 12),
              FilledButton.icon(
                onPressed: () => unawaited(_selectIndex(activeIndex)),
                icon: const Icon(Icons.refresh_rounded),
                label: const Text('重试'),
              ),
              TextButton(
                onPressed: () => unawaited(_official()),
                child: const Text('打开抖音官方页面'),
              ),
              TextButton(
                onPressed: () => unawaited(_back()),
                child: const Text('返回'),
              ),
            ],
          ],
        ),
      ),
    ),
  );

  Widget _toolbar({String title = '抖音视频'}) => Material(
    color: Theme.of(context).colorScheme.surface,
    child: SizedBox(
      height: 56,
      child: Row(
        children: [
          IconButton(
            tooltip: '返回',
            onPressed: () => unawaited(_back()),
            icon: const Icon(Icons.arrow_back_rounded),
          ),
          Expanded(
            child: Text(
              title,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: Theme.of(context).textTheme.titleMedium,
            ),
          ),
          IconButton(
            tooltip: '分享',
            onPressed: () => unawaited(_share()),
            icon: const Icon(Icons.ios_share_rounded),
          ),
        ],
      ),
    ),
  );

  Widget _longView() => Column(
    children: [
      _toolbar(),
      Expanded(
        child: LayoutBuilder(
          builder: (context, constraints) {
            if (constraints.maxWidth >= 840) {
              return Row(
                children: [
                  Expanded(
                    flex: 6,
                    child: Center(
                      child: ConstrainedBox(
                        constraints: const BoxConstraints(maxWidth: 960),
                        child: AspectRatio(
                          aspectRatio: _playerAspectRatio,
                          child: _playerFrame(),
                        ),
                      ),
                    ),
                  ),
                  VerticalDivider(
                    width: 1,
                    color: Theme.of(
                      context,
                    ).colorScheme.outlineVariant.withValues(alpha: .5),
                  ),
                  Expanded(flex: 5, child: _detailsScroll()),
                ],
              );
            }
            return _detailsScroll(
              includePlayer: true,
              playerMaxHeight: constraints.maxHeight * .48,
            );
          },
        ),
      ),
    ],
  );

  Widget _detailsScroll({
    bool includePlayer = false,
    double? playerMaxHeight,
  }) => CustomScrollView(
    key: const ValueKey('douyin-long-details'),
    slivers: [
      if (includePlayer)
        SliverToBoxAdapter(
          child: LayoutBuilder(
            builder: (context, constraints) {
              final height = math.min(
                constraints.maxWidth / _playerAspectRatio,
                playerMaxHeight ?? constraints.maxHeight,
              );
              return Center(
                child: SizedBox(
                  width: height * _playerAspectRatio,
                  height: height,
                  child: _playerFrame(),
                ),
              );
            },
          ),
        ),
      SliverToBoxAdapter(child: _detailsIntro()),
      SliverToBoxAdapter(child: _queueHeading()),
      _queueSliver(),
      const SliverToBoxAdapter(child: SizedBox(height: 28)),
    ],
  );

  Widget _detailsIntro() {
    final info = detail!;
    final colors = Theme.of(context).colorScheme;
    final duplicateDescription =
        info.description.trim().isNotEmpty &&
        info.description.trim() == info.title.trim();
    final duration = playDurationMs ?? info.durationMs;
    final durationText =
        duration == null ? '' : durationLabel(duration ~/ 1000);
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 18, 16, 14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(info.title, style: Theme.of(context).textTheme.headlineSmall),
          const SizedBox(height: 10),
          Wrap(
            spacing: 14,
            runSpacing: 6,
            children: [
              if (info.publishedText.isNotEmpty)
                _MetaLabel(
                  icon: Icons.calendar_today_rounded,
                  text: info.publishedText,
                ),
              if (durationText.isNotEmpty)
                _MetaLabel(icon: Icons.schedule_rounded, text: durationText),
              if (shortMode)
                const _MetaLabel(icon: Icons.bolt_rounded, text: '短视频'),
            ],
          ),
          const SizedBox(height: 18),
          _authorLine(info.author),
          if (info.author.description.isNotEmpty) ...[
            const SizedBox(height: 8),
            Text(
              info.author.description,
              style: Theme.of(context).textTheme.bodyMedium,
            ),
          ],
          if (!duplicateDescription) ...[
            const SizedBox(height: 18),
            Text(
              info.description.isEmpty ? '简介暂不可用' : info.description,
              style: Theme.of(context).textTheme.bodyLarge?.copyWith(
                height: 1.55,
                color: colors.onSurface,
              ),
            ),
          ],
          if (info.notice.isNotEmpty) ...[
            const SizedBox(height: 12),
            Text(info.notice, style: Theme.of(context).textTheme.bodyMedium),
          ],
          const SizedBox(height: 16),
          _stats(info),
          const SizedBox(height: 16),
          _libraryActions(info),
          const SizedBox(height: 8),
          SizedBox(
            width: double.infinity,
            child: FilledButton.tonalIcon(
              onPressed: () => unawaited(_official()),
              icon: const Icon(Icons.chat_bubble_outline_rounded),
              label: const Text('在抖音官方页查看评论'),
            ),
          ),
          if (playError != null) ...[
            const SizedBox(height: 12),
            _PlaybackError(message: playError!, onRetry: _retryPlay),
          ],
        ],
      ),
    );
  }

  Widget _authorLine(DouyinAuthor author) => Row(
    children: [
      CircleAvatar(
        radius: 22,
        foregroundImage:
            author.avatar == null ? null : NetworkImage(author.avatar!),
        onForegroundImageError: author.avatar == null ? null : (_, _) {},
        child:
            author.avatar == null
                ? const Icon(Icons.person_outline_rounded)
                : null,
      ),
      const SizedBox(width: 12),
      Expanded(
        child: Text(
          author.name.isEmpty ? '作者信息暂不可用' : author.name,
          style: Theme.of(context).textTheme.titleMedium,
        ),
      ),
      IconButton(
        tooltip: '打开抖音官方页',
        onPressed: () => unawaited(_official()),
        icon: const Icon(Icons.open_in_new_rounded),
      ),
    ],
  );

  Widget _stats(DouyinDetail info) {
    const labels = <String, String>{
      'views': '播放',
      'likes': '点赞',
      'comments': '评论',
      'favorites': '收藏',
      'shares': '分享',
    };
    final chips = [
      for (final entry in labels.entries)
        if (info.stat(entry.key) case final value?)
          Chip(
            avatar: Icon(_statIcon(entry.key), size: 18),
            label: Text('${labels[entry.key]} ${compactCount(value)}'),
            visualDensity: VisualDensity.compact,
          ),
    ];
    return chips.isEmpty
        ? Text('暂无公开统计数据', style: Theme.of(context).textTheme.bodyMedium)
        : Wrap(spacing: 6, runSpacing: 4, children: chips);
  }

  IconData _statIcon(String key) => switch (key) {
    'views' => Icons.play_arrow_rounded,
    'likes' => Icons.favorite_border_rounded,
    'comments' => Icons.chat_bubble_outline_rounded,
    'favorites' => Icons.bookmark_border_rounded,
    'shares' => Icons.ios_share_rounded,
    _ => Icons.analytics_outlined,
  };

  Widget _libraryActions(DouyinDetail info) => Wrap(
    spacing: 8,
    runSpacing: 8,
    children: [
      OutlinedButton.icon(
        onPressed: libraryBusy ? null : () => unawaited(_library('favorite')),
        icon: Icon(
          info.library['favorite'] == true
              ? Icons.favorite_rounded
              : Icons.favorite_border_rounded,
        ),
        label: Text(info.library['favorite'] == true ? '已收藏 · 本地' : '收藏 · 本地'),
      ),
      OutlinedButton.icon(
        onPressed: libraryBusy ? null : () => unawaited(_library('later')),
        icon: Icon(
          info.library['later'] == true
              ? Icons.schedule_rounded
              : Icons.watch_later_outlined,
        ),
        label: Text(info.library['later'] == true ? '已加入稍后看' : '稍后再看'),
      ),
      OutlinedButton.icon(
        onPressed: () => unawaited(_setViewingMode(true)),
        icon: const Icon(Icons.smartphone_rounded),
        label: const Text('短视频模式'),
      ),
    ],
  );

  Widget _queueHeading() => Padding(
    padding: const EdgeInsets.fromLTRB(16, 18, 16, 8),
    child: Row(
      children: [
        Expanded(
          child: Text('本次搜索结果', style: Theme.of(context).textTheme.titleMedium),
        ),
        Text(
          '${activeIndex + 1} / ${items.length}',
          style: Theme.of(context).textTheme.bodySmall,
        ),
      ],
    ),
  );

  Widget _queueSliver() {
    final length = math.max(0, items.length - 1);
    if (length == 0) {
      return const SliverToBoxAdapter(
        child: Padding(
          padding: EdgeInsets.fromLTRB(16, 4, 16, 18),
          child: Text('本次搜索结果中没有其他视频'),
        ),
      );
    }
    return SliverPadding(
      padding: const EdgeInsets.symmetric(horizontal: 12),
      sliver: SliverList(
        delegate: SliverChildBuilderDelegate((context, row) {
          final index = row < activeIndex ? row : row + 1;
          final item = items[index];
          return _queueTile(item, index);
        }, childCount: length),
      ),
    );
  }

  Widget _queueTile(DouyinQueueItem item, int index) => Padding(
    padding: const EdgeInsets.only(bottom: 8),
    child: Material(
      color: Theme.of(context).colorScheme.surfaceContainerLow,
      borderRadius: BorderRadius.circular(16),
      clipBehavior: Clip.antiAlias,
      child: InkWell(
        key: ValueKey('douyin-queue-${item.id}'),
        onTap: () => unawaited(_selectIndex(index)),
        child: Padding(
          padding: const EdgeInsets.all(10),
          child: Row(
            children: [
              _coverThumb(item.cover),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      item.title.isEmpty ? '无标题视频' : item.title,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: Theme.of(context).textTheme.bodyLarge,
                    ),
                    if (item.author.isNotEmpty) ...[
                      const SizedBox(height: 4),
                      Text(
                        item.author,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: Theme.of(context).textTheme.bodySmall,
                      ),
                    ],
                  ],
                ),
              ),
              const SizedBox(width: 8),
              const Icon(Icons.play_circle_outline_rounded),
            ],
          ),
        ),
      ),
    ),
  );

  Widget _coverThumb(String? url) => ClipRRect(
    borderRadius: BorderRadius.circular(10),
    child: SizedBox(
      width: 88,
      height: 58,
      child:
          url == null
              ? ColoredBox(
                color: Theme.of(context).colorScheme.surfaceContainerHigh,
                child: const Icon(Icons.movie_outlined),
              )
              : Image.network(
                url,
                fit: BoxFit.cover,
                errorBuilder:
                    (_, _, _) => const ColoredBox(
                      color: Colors.black12,
                      child: Icon(Icons.movie_outlined),
                    ),
              ),
    ),
  );

  Widget _playerFrame({bool showFullscreenButton = true}) => Stack(
    key: const ValueKey('douyin-player-frame'),
    fit: StackFit.expand,
    children: [
      const ColoredBox(color: Colors.black),
      if (detail?.cover case final cover?)
        Image.network(
          cover,
          fit: BoxFit.contain,
          errorBuilder: (_, _, _) => const SizedBox.shrink(),
        ),
      if (widget.nativePlayer && detail != null && !loading)
        KeyedSubtree(
          key: const ValueKey('douyin-active-player'),
          child: AndroidView(
            key: _nativePlayerKey,
            viewType: 'openscope/douyin_player',
            layoutDirection: TextDirection.ltr,
            creationParamsCodec: const StandardMessageCodec(),
          ),
        )
      else if (!widget.nativePlayer)
        const KeyedSubtree(
          key: ValueKey('douyin-active-player'),
          child: ColoredBox(
            color: Color(0xff202124),
            child: Center(
              child: Icon(
                Icons.play_circle_outline_rounded,
                color: Colors.white70,
                size: 48,
              ),
            ),
          ),
        ),
      if ((loading || videoPending) && detailError == null && playError == null)
        const Center(
          child: CircularProgressIndicator(
            color: Colors.white,
            strokeWidth: 2.5,
          ),
        ),
      if (detailError != null || playError != null)
        Positioned.fill(
          child: ColoredBox(
            color: Colors.black.withValues(alpha: .72),
            child: Center(
              child: _PlaybackError(
                message: detailError ?? playError!,
                onRetry:
                    detailError == null
                        ? _retryPlay
                        : () => _selectIndex(activeIndex),
                onOfficial: _official,
                foreground: Colors.white,
              ),
            ),
          ),
        ),
      if (showFullscreenButton)
        Positioned(
          top: 4,
          right: 4,
          child: IconButton.filledTonal(
            tooltip: '全屏',
            onPressed: () => unawaited(_setFullscreen(true)),
            icon: const Icon(Icons.fullscreen_rounded),
          ),
        ),
    ],
  );

  Widget _shortView() => Builder(
    builder: (context) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted &&
            shortMode &&
            pages.hasClients &&
            pages.page?.round() != activeIndex) {
          pages.jumpToPage(activeIndex);
        }
      });
      return PageView.builder(
        key: const ValueKey('douyin-short-pages'),
        controller: pages,
        physics: const NeverScrollableScrollPhysics(),
        itemCount: items.length,
        itemBuilder: (context, index) {
          if (index == activeIndex) return _shortActivePage();
          return _shortPlaceholder(items[index], index);
        },
      );
    },
  );

  Widget _shortActivePage() => LayoutBuilder(
    builder: (context, constraints) {
      final ratio = detail?.aspectRatio ?? 9 / 16;
      final width = math.min(
        math.min(constraints.maxWidth, 560.0),
        constraints.maxHeight * ratio,
      );
      final height = ratio > 0 ? width / ratio : constraints.maxHeight;
      final metadataBottom =
          controlsVisible
              ? math.max(8.0, (constraints.maxHeight - height) / 2 + 84)
              : 8.0;
      return Stack(
        key: const ValueKey('douyin-short-active-page'),
        fit: StackFit.expand,
        children: [
          const ColoredBox(color: Colors.black),
          Center(
            child: SizedBox(
              width: width,
              height: height,
              child: Stack(
                fit: StackFit.expand,
                children: [
                  if (detail?.cover case final cover?)
                    Image.network(
                      cover,
                      fit: BoxFit.contain,
                      errorBuilder: (_, _, _) => const SizedBox.shrink(),
                    ),
                  if (widget.nativePlayer && detail != null && !loading)
                    KeyedSubtree(
                      key: const ValueKey('douyin-active-player'),
                      child: AndroidView(
                        key: _nativePlayerKey,
                        viewType: 'openscope/douyin_player',
                        layoutDirection: TextDirection.ltr,
                        creationParamsCodec: const StandardMessageCodec(),
                      ),
                    )
                  else if (!widget.nativePlayer)
                    const KeyedSubtree(
                      key: ValueKey('douyin-active-player'),
                      child: ColoredBox(
                        color: Color(0xff202124),
                        child: Center(
                          child: Icon(
                            Icons.play_circle_outline_rounded,
                            color: Colors.white70,
                            size: 48,
                          ),
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ),
          IgnorePointer(
            child: DecoratedBox(
              decoration: BoxDecoration(
                gradient: LinearGradient(
                  begin: Alignment.topCenter,
                  end: Alignment.bottomCenter,
                  colors: [
                    Colors.black.withValues(alpha: .36),
                    Colors.transparent,
                    Colors.transparent,
                    Colors.black.withValues(alpha: .62),
                  ],
                  stops: const [0, .16, .55, 1],
                ),
              ),
            ),
          ),
          Positioned(
            top: 4,
            left: 4,
            right: 4,
            child: Row(
              children: [
                IconButton.filledTonal(
                  tooltip: '返回',
                  onPressed: () => unawaited(_back()),
                  icon: const Icon(Icons.arrow_back_rounded),
                ),
                const Spacer(),
                Text(
                  '${activeIndex + 1} / ${items.length}',
                  style: const TextStyle(color: Colors.white),
                ),
                const SizedBox(width: 8),
                IconButton.filledTonal(
                  tooltip: '全屏',
                  onPressed: () => unawaited(_setFullscreen(true)),
                  icon: const Icon(Icons.fullscreen_rounded),
                ),
              ],
            ),
          ),
          if (loading || videoPending)
            const Center(
              child: CircularProgressIndicator(
                color: Colors.white,
                strokeWidth: 2.5,
              ),
            ),
          if (detailError != null || playError != null)
            Center(
              child: _PlaybackError(
                message: detailError ?? playError!,
                onRetry:
                    detailError == null
                        ? _retryPlay
                        : () => _selectIndex(activeIndex),
                onOfficial: _official,
                foreground: Colors.white,
              ),
            ),
          AnimatedPositioned(
            key: const ValueKey('douyin-short-metadata'),
            left: 12,
            right: 12,
            bottom: metadataBottom,
            duration: const Duration(milliseconds: 180),
            curve: Curves.easeOutCubic,
            child: _shortMetadata(),
          ),
        ],
      );
    },
  );

  Widget _shortMetadata() {
    final info = detail;
    final title =
        info == null
            ? loading
                ? '正在读取视频详情'
                : '视频详情暂不可用'
            : info.title;
    final author = info?.author.name ?? '';
    return Material(
      key: const ValueKey('douyin-short-metadata-card'),
      color: Colors.black.withValues(alpha: .50),
      borderRadius: BorderRadius.circular(18),
      child: Padding(
        padding: const EdgeInsets.fromLTRB(14, 12, 10, 10),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(
              title.isEmpty ? '视频标题暂不可用' : title,
              maxLines: 3,
              overflow: TextOverflow.ellipsis,
              style: Theme.of(context).textTheme.titleMedium?.copyWith(
                color: Colors.white,
                fontWeight: FontWeight.w600,
              ),
            ),
            if (author.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(
                author,
                style: Theme.of(
                  context,
                ).textTheme.bodyMedium?.copyWith(color: Colors.white70),
              ),
            ],
            const SizedBox(height: 4),
            _shortStats(info),
            Wrap(
              spacing: 2,
              runSpacing: 0,
              children: [
                if (info != null)
                  TextButton.icon(
                    onPressed:
                        libraryBusy
                            ? null
                            : () => unawaited(_library('favorite')),
                    style: TextButton.styleFrom(foregroundColor: Colors.white),
                    icon: Icon(
                      info.library['favorite'] == true
                          ? Icons.favorite_rounded
                          : Icons.favorite_border_rounded,
                    ),
                    label: Text(
                      info.library['favorite'] == true ? '已收藏' : '收藏',
                    ),
                  ),
                TextButton.icon(
                  onPressed: () => unawaited(_setViewingMode(false)),
                  style: TextButton.styleFrom(foregroundColor: Colors.white),
                  icon: const Icon(Icons.subject_rounded),
                  label: const Text('详情'),
                ),
                TextButton.icon(
                  onPressed: () => unawaited(_share()),
                  style: TextButton.styleFrom(foregroundColor: Colors.white),
                  icon: const Icon(Icons.ios_share_rounded),
                  label: const Text('分享'),
                ),
                TextButton.icon(
                  onPressed: () => unawaited(_official()),
                  style: TextButton.styleFrom(foregroundColor: Colors.white),
                  icon: const Icon(Icons.chat_bubble_outline_rounded),
                  label: const Text('官方评论'),
                ),
              ],
            ),
            if (activeIndex == items.length - 1)
              Text(
                '已到本次搜索结果末尾',
                style: Theme.of(
                  context,
                ).textTheme.bodySmall?.copyWith(color: Colors.white70),
              ),
          ],
        ),
      ),
    );
  }

  Widget _shortStats(DouyinDetail? info) {
    if (info == null) return const SizedBox.shrink();
    const labels = {'likes': '赞', 'comments': '评论', 'views': '播放'};
    final available = [
      for (final entry in labels.entries)
        if (info.stat(entry.key) case final value?)
          '${entry.value} ${compactCount(value)}',
    ];
    return Text(
      available.isEmpty ? '暂无公开统计数据' : available.join('  ·  '),
      style: Theme.of(
        context,
      ).textTheme.bodySmall?.copyWith(color: Colors.white70),
    );
  }

  Widget _shortPlaceholder(DouyinQueueItem item, int index) => ColoredBox(
    color: Colors.black,
    child: Stack(
      fit: StackFit.expand,
      children: [
        if (item.cover case final cover?)
          Center(
            child: Image.network(
              cover,
              fit: BoxFit.contain,
              errorBuilder: (_, _, _) => const SizedBox.shrink(),
            ),
          ),
        Align(
          alignment: Alignment.bottomLeft,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(16, 16, 16, 28),
            child: Text(
              '即将播放 · ${index + 1} / ${items.length}\n${item.title}',
              maxLines: 3,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(color: Colors.white),
            ),
          ),
        ),
      ],
    ),
  );

  Widget _fullscreenView() => Stack(
    fit: StackFit.expand,
    children: [
      const ColoredBox(color: Colors.black),
      if (detail != null && !shortMode)
        Center(
          child: AspectRatio(
            aspectRatio: _playerAspectRatio,
            child: _playerFrame(showFullscreenButton: false),
          ),
        )
      else if (detail != null && shortMode)
        _shortFullscreenPlayer(),
      if (detailError != null)
        Center(
          child: _PlaybackError(
            message: detailError!,
            onRetry: () => unawaited(_selectIndex(activeIndex)),
            onOfficial: _official,
            foreground: Colors.white,
          ),
        )
      else if (detail == null || loading || videoPending)
        const Center(
          child: CircularProgressIndicator(
            color: Colors.white,
            strokeWidth: 2.5,
          ),
        ),
    ],
  );

  Widget _shortFullscreenPlayer() => Center(
    child: LayoutBuilder(
      builder: (context, constraints) {
        final ratio = detail?.aspectRatio ?? 9 / 16;
        final width = math.min(
          math.min(constraints.maxWidth, 560.0),
          constraints.maxHeight * ratio,
        );
        return SizedBox(
          width: width,
          height: width / ratio,
          child:
              detail == null
                  ? const SizedBox.shrink()
                  : _playerFrame(showFullscreenButton: false),
        );
      },
    ),
  );
}

class _MetaLabel extends StatelessWidget {
  const _MetaLabel({required this.icon, required this.text});
  final IconData icon;
  final String text;

  @override
  Widget build(BuildContext context) => Row(
    mainAxisSize: MainAxisSize.min,
    children: [
      Icon(
        icon,
        size: 16,
        color: Theme.of(context).colorScheme.onSurfaceVariant,
      ),
      const SizedBox(width: 5),
      Text(text, style: Theme.of(context).textTheme.bodySmall),
    ],
  );
}

class _PlaybackError extends StatelessWidget {
  const _PlaybackError({
    required this.message,
    required this.onRetry,
    this.onOfficial,
    this.foreground,
  });

  final String message;
  final VoidCallback onRetry;
  final VoidCallback? onOfficial;
  final Color? foreground;

  @override
  Widget build(BuildContext context) => ConstrainedBox(
    constraints: const BoxConstraints(maxWidth: 360),
    child: Padding(
      padding: const EdgeInsets.all(16),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(
            message,
            textAlign: TextAlign.center,
            style: Theme.of(
              context,
            ).textTheme.bodyLarge?.copyWith(color: foreground),
          ),
          const SizedBox(height: 12),
          Wrap(
            alignment: WrapAlignment.center,
            spacing: 8,
            children: [
              FilledButton.tonalIcon(
                onPressed: onRetry,
                style:
                    foreground == null
                        ? null
                        : FilledButton.styleFrom(foregroundColor: foreground),
                icon: const Icon(Icons.refresh_rounded),
                label: const Text('重试'),
              ),
              if (onOfficial != null)
                TextButton.icon(
                  onPressed: onOfficial,
                  style:
                      foreground == null
                          ? null
                          : TextButton.styleFrom(foregroundColor: foreground),
                  icon: const Icon(Icons.open_in_new_rounded),
                  label: const Text('官方页面'),
                ),
            ],
          ),
        ],
      ),
    ),
  );
}
