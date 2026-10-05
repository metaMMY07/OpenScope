import 'dart:async';
import 'dart:math' as math;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'detail_models.dart';
import 'bili_player_options.dart';

void main() => runApp(const OpenScopeDetailApp());

class DetailBridge {
  static const channel = MethodChannel('openscope/bili_detail/v1');
  Future<Object?> call(String method, [Map<String, Object?>? arguments]) =>
      channel.invokeMethod(method, arguments);
}

class OpenScopeDetailApp extends StatefulWidget {
  const OpenScopeDetailApp({super.key});
  @override
  State<OpenScopeDetailApp> createState() => _OpenScopeDetailAppState();
}

class _OpenScopeDetailAppState extends State<OpenScopeDetailApp> {
  final bridge = DetailBridge();
  Map<String, dynamic>? config;
  String? error;
  @override
  void initState() {
    super.initState();
    unawaited(_bootstrap());
  }

  Future<void> _bootstrap() async {
    try {
      final value = objectMap(await bridge.call('bootstrap'));
      if (mounted) {
        setState(() {
          config = value;
          error = null;
        });
      }
    } on PlatformException catch (failure) {
      if (mounted) setState(() => error = failure.message ?? '详情页暂时未能打开');
    }
  }

  @override
  Widget build(BuildContext context) {
    final dark = config?['dark'] == true;
    final colors = hostColors(objectMap(config?['colors']), dark);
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
              : BiliDetailScreen(
                bridge: bridge,
                entry: objectMap(config!['entry']),
                tablet: config!['tablet'] == true,
              ),
    );
  }
}

class _Visit {
  _Visit(
    this.id,
    this.title,
    this.cover,
    this.offset,
    this.related,
    this.expanded,
    this.part,
    this.relatedOffset,
  );
  final String id, title;
  final String? cover;
  final double offset;
  final List<Map<String, dynamic>> related;
  final bool expanded;
  final int part;
  final double relatedOffset;
}

/// Shared data and player, with a dedicated two-pane layout on large tablets.
class BiliDetailScreen extends StatefulWidget {
  const BiliDetailScreen({
    super.key,
    required this.bridge,
    required this.entry,
    this.nativePlayer = true,
    this.tablet = false,
  });
  final DetailBridge bridge;
  final Map<String, dynamic> entry;
  final bool nativePlayer;
  final bool tablet;
  @override
  State<BiliDetailScreen> createState() => _BiliDetailScreenState();
}

class _BiliDetailScreenState extends State<BiliDetailScreen>
    with SingleTickerProviderStateMixin {
  late final TabController tabs = TabController(length: 2, vsync: this);
  final aboutScroll = ScrollController();
  final relatedScroll = ScrollController();
  final commentsScroll = ScrollController();
  final playerKey = GlobalKey(debugLabel: 'bili-player');
  final history = <_Visit>[];
  VideoDetail? info;
  String id = '', entryTitle = '', errorCode = '';
  String? cover, detailError, playError, relatedError, commentsError;
  List<Map<String, dynamic>> related = [], comments = [];
  bool loading = true, relatedLoading = false, commentsLoading = false;
  bool commentsMore = false,
      expanded = false,
      fullscreen = false,
      videoPending = true;
  bool favorite = false, later = false, libraryBusy = false;
  int selection = 0, commentsPage = 0, part = 0;
  int playRequest = 0;
  double playbackSpeed = 1;
  int? playbackQuality;
  List<Map<String, dynamic>> playbackQualities = [];
  bool danmakuEnabled = false, playerMenuOpen = false, playerOptionBusy = false;

  @override
  void initState() {
    super.initState();
    tabs.addListener(() {
      if (mounted) setState(() {});
      if (tabs.index == 1 &&
          commentsPage == 0 &&
          !commentsLoading &&
          info != null) {
        unawaited(_comments());
      }
    });
    DetailBridge.channel.setMethodCallHandler((call) async {
      if (!mounted) return;
      if (call.method == 'playerOption') {
        unawaited(_playerOption(text(call.arguments)));
      }
      if (call.method == 'danmakuFailure') _notice(text(call.arguments));
      if (call.method == 'fullscreenChanged') {
        setState(() => fullscreen = call.arguments == true);
      }
      if (call.method == 'officialVerified') {
        unawaited(_load(id, info?.title ?? entryTitle, cover));
      }
      if (call.method == 'playbackState') {
        final state = objectMap(call.arguments);
        if (count(state['selection']) != selection) return;
        setState(() {
          if (state['state'] == 'ready' || state['state'] == 'ended') {
            videoPending = false;
          }
          if (state['state'] == 'error') {
            videoPending = false;
            playError = text(state['message']);
          }
        });
      }
    });
    unawaited(
      _load(
        text(widget.entry['id']),
        text(widget.entry['title']),
        imageUrl(widget.entry['cover']),
      ),
    );
  }

  @override
  void dispose() {
    DetailBridge.channel.setMethodCallHandler(null);
    tabs.dispose();
    aboutScroll.dispose();
    relatedScroll.dispose();
    commentsScroll.dispose();
    super.dispose();
  }

  Future<void> _load(
    String nextId,
    String title,
    String? image, {
    double offset = 0,
    List<Map<String, dynamic>>? previousRelated,
    bool previousExpanded = false,
    int previousPart = 0,
    double relatedOffset = 0,
  }) async {
    final token = ++selection;
    setState(() {
      id = nextId;
      entryTitle = title;
      cover = image;
      info = null;
      loading = true;
      expanded = previousExpanded;
      detailError = null;
      playError = null;
      related = previousRelated ?? [];
      comments = [];
      relatedError = null;
      commentsError = null;
      relatedLoading = previousRelated == null;
      commentsPage = 0;
      commentsLoading = false;
      part = 0;
      playbackQuality = null;
      playbackQualities = [];
      videoPending = true;
      favorite = false;
      later = false;
    });
    tabs.index = 0;
    try {
      await widget.bridge.call('select', {'selection': token});
      final data = objectMap(
        await widget.bridge.call('detail', {'id': nextId, 'selection': token}),
      );
      if (!mounted || token != selection) return;
      final video = VideoDetail(data);
      setState(() {
        info = video;
        loading = false;
        cover = video.cover;
        favorite = video.library['favorite'] == true;
        later = video.library['later'] == true;
        part =
            video.pages.isEmpty
                ? 0
                : math.min(math.max(0, previousPart), video.pages.length - 1);
      });
      unawaited(_play());
      if (previousRelated == null) {
        unawaited(_related(token, video.bvid, restoreOffset: offset));
      }
      _restoreAboutOffset(token, offset);
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && token == selection && relatedScroll.hasClients) {
          relatedScroll.jumpTo(
            math.min(relatedOffset, relatedScroll.position.maxScrollExtent),
          );
        }
      });
    } on PlatformException catch (failure) {
      if (!mounted || token != selection) return;
      setState(() {
        loading = false;
        videoPending = false;
        detailError = failure.message ?? '视频信息暂时无法加载';
        errorCode = failure.code;
      });
    }
  }

  Future<void> _play() async {
    final video = info;
    if (video == null) return;
    final token = selection;
    final request = ++playRequest;
    final cid =
        video.pages.isEmpty
            ? video.cid
            : count(video.pages[part]['cid']) ?? video.cid;
    setState(() {
      videoPending = true;
      playError = null;
    });
    try {
      final playback = objectMap(
        await widget.bridge.call('play', {
          'bvid': video.bvid,
          'cid': cid,
          'part': part + 1,
          'selection': token,
        }),
      );
      if (mounted && token == selection && request == playRequest) {
        setState(() {
          playbackQuality = count(playback['quality']);
          playbackQualities = objectList(playback['qualities']);
          playbackSpeed =
              (playback['speed'] as num?)?.toDouble() ?? playbackSpeed;
          danmakuEnabled = playback['danmakuEnabled'] == true;
        });
      }
      if (!widget.nativePlayer &&
          mounted &&
          token == selection &&
          request == playRequest) {
        setState(() => videoPending = false);
      }
    } on PlatformException catch (failure) {
      if (mounted &&
          token == selection &&
          request == playRequest &&
          failure.code != 'CANCELLED') {
        setState(() {
          videoPending = false;
          playError = failure.message ?? '视频暂时无法播放';
        });
      }
    }
  }

  Future<void> _playerOption(String option) async {
    if (!['speed', 'quality', 'danmaku'].contains(option) ||
        playerMenuOpen ||
        playerOptionBusy ||
        info == null) {
      return;
    }
    final token = selection;
    final partRequest = playRequest;
    playerMenuOpen = true;
    Object? value;
    try {
      value = await chooseBiliPlayerOption(
        context,
        option: option,
        speed: playbackSpeed,
        quality: playbackQuality,
        qualities: playbackQualities,
        danmaku: danmakuEnabled,
      );
    } finally {
      playerMenuOpen = false;
    }
    if (!mounted ||
        value == null ||
        selection != token ||
        playRequest != partRequest) {
      return;
    }
    if (option == 'danmaku' && value == 'send') {
      await _accountAction('发送弹幕');
      return;
    }
    setState(() => playerOptionBusy = true);
    try {
      if (option == 'speed' && value is num) {
        final requestedSpeed = value.toDouble();
        final actual = await widget.bridge.call('speed', {'value': value});
        if (mounted && selection == token) {
          setState(
            () =>
                playbackSpeed = (actual as num?)?.toDouble() ?? requestedSpeed,
          );
        }
      }
      if (option == 'quality' && value is int) {
        final data = objectMap(
          await widget.bridge.call('quality', {
            'value': value,
            'selection': token,
          }),
        );
        if (!mounted || selection != token || playRequest != partRequest) {
          return;
        }
        setState(() {
          playbackQuality = count(data['quality']);
          playbackQualities = objectList(data['qualities']);
        });
        if (playbackQuality != value) _notice('平台返回了当前账号可用的画质');
      }
      if (option == 'danmaku' && value is bool) {
        final data = objectMap(
          await widget.bridge.call('danmaku', {
            'enabled': value,
            'selection': token,
          }),
        );
        if (!mounted || selection != token || playRequest != partRequest) {
          return;
        }
        setState(() => danmakuEnabled = data['enabled'] == true);
        if (danmakuEnabled && count(data['count']) == 0) _notice('当前视频暂无弹幕');
      }
    } on PlatformException catch (e) {
      if (mounted && e.code != 'CANCELLED') _notice(e.message ?? '暂时无法调整播放器');
    } finally {
      if (mounted) setState(() => playerOptionBusy = false);
    }
  }

  void _restoreAboutOffset(int token, double offset) {
    if (offset <= 0) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && token == selection && aboutScroll.hasClients) {
        aboutScroll.jumpTo(
          math.min(offset, aboutScroll.position.maxScrollExtent),
        );
      }
    });
  }

  Future<void> _related(
    int token,
    String bvid, {
    double restoreOffset = 0,
  }) async {
    try {
      final values = objectList(
        await widget.bridge.call('related', {'bvid': bvid}),
      );
      if (mounted && token == selection) {
        setState(() {
          related = values;
          relatedLoading = false;
        });
        _restoreAboutOffset(token, restoreOffset);
      }
    } on PlatformException catch (failure) {
      if (mounted && token == selection) {
        setState(() {
          relatedError = failure.message ?? '推荐暂时无法加载';
          relatedLoading = false;
        });
        _restoreAboutOffset(token, restoreOffset);
      }
    }
  }

  Future<void> _comments() async {
    final video = info;
    if (video == null || commentsLoading) return;
    final token = selection;
    setState(() {
      commentsLoading = true;
      commentsError = null;
    });
    try {
      final data = objectMap(
        await widget.bridge.call('comments', {
          'aid': video.aid,
          'page': commentsPage + 1,
        }),
      );
      if (mounted && token == selection) {
        setState(() {
          final loaded = objectList(data['items']);
          final known = comments.map((item) => item['id']).toSet();
          comments.addAll(loaded.where((item) => !known.contains(item['id'])));
          commentsPage = count(data['page']) ?? commentsPage + 1;
          commentsMore = data['hasMore'] == true;
          commentsLoading = false;
        });
      }
    } on PlatformException catch (failure) {
      if (mounted && token == selection) {
        setState(() {
          commentsLoading = false;
          commentsError = failure.message ?? '评论暂时无法加载';
        });
      }
    }
  }

  Future<void> _setFullscreen(bool enabled) async {
    await widget.bridge.call('fullscreen', {'enabled': enabled});
    if (mounted) setState(() => fullscreen = enabled);
  }

  Future<void> _back() async {
    if (fullscreen) {
      await _setFullscreen(false);
      return;
    }
    if (history.isNotEmpty) {
      final previous = history.removeLast();
      await _load(
        previous.id,
        previous.title,
        previous.cover,
        offset: previous.offset,
        previousRelated: previous.related,
        previousExpanded: previous.expanded,
        previousPart: previous.part,
        relatedOffset: previous.relatedOffset,
      );
    } else {
      await widget.bridge.call('close');
    }
  }

  void _openRelated(Map<String, dynamic> item) {
    history.add(
      _Visit(
        id,
        info?.title ?? entryTitle,
        cover,
        aboutScroll.hasClients ? aboutScroll.offset : 0,
        List<Map<String, dynamic>>.of(related),
        expanded,
        part,
        relatedScroll.hasClients ? relatedScroll.offset : 0,
      ),
    );
    if (aboutScroll.hasClients) aboutScroll.jumpTo(0);
    if (relatedScroll.hasClients) relatedScroll.jumpTo(0);
    unawaited(
      _load(text(item['id']), text(item['title']), imageUrl(item['cover'])),
    );
  }

  Future<void> _local(String action) async {
    if (libraryBusy) return;
    final token = selection;
    setState(() => libraryBusy = true);
    try {
      final data = objectMap(
        await widget.bridge.call('library', {'action': action}),
      );
      if (mounted && token == selection) {
        setState(() {
          favorite = data['favorite'] == true;
          later = data['later'] == true;
        });
      }
    } on PlatformException catch (failure) {
      _notice(failure.message ?? '本地保存失败');
    } finally {
      if (mounted) setState(() => libraryBusy = false);
    }
  }

  void _notice(String message) {
    if (mounted) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text(message)));
    }
  }

  Future<void> _accountAction(String action) async {
    await showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder:
          (sheet) => Padding(
            padding: const EdgeInsets.fromLTRB(24, 4, 24, 24),
            child: SafeArea(
              top: false,
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    action == '查看回复' ? '查看完整回复' : '在哔哩哔哩完成$action',
                    style: Theme.of(context).textTheme.titleLarge,
                  ),
                  const SizedBox(height: 12),
                  Text(
                    action == '查看回复'
                        ? '完整回复在官方页面中打开。'
                        : '$action会使用你的 B 站账号，请在官方页面中确认。',
                    style: Theme.of(context).textTheme.bodyLarge,
                  ),
                  const SizedBox(height: 20),
                  SizedBox(
                    width: double.infinity,
                    child: FilledButton(
                      onPressed: () {
                        Navigator.pop(sheet);
                        widget.bridge.call('official', {'login': false});
                      },
                      child: const Text('打开官方页'),
                    ),
                  ),
                ],
              ),
            ),
          ),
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
        body: SafeArea(
          top: !fullscreen,
          bottom: !fullscreen,
          left: !fullscreen,
          right: !fullscreen,
          child: LayoutBuilder(
            builder: (context, constraints) {
              if (fullscreen) return SizedBox.expand(child: _player());
              if (widget.tablet &&
                  constraints.maxWidth >= 900 &&
                  MediaQuery.orientationOf(context) == Orientation.landscape &&
                  constraints.maxWidth > constraints.maxHeight) {
                final sideWidth = (constraints.maxWidth * .30).clamp(
                  320.0,
                  420.0,
                );
                return Center(
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 1680),
                    child: Padding(
                      padding: const EdgeInsets.all(16),
                      child: Row(
                        key: const ValueKey('bili-tablet-two-pane'),
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Expanded(
                            child: LayoutBuilder(
                              builder:
                                  (context, pane) => Column(
                                    children: [
                                      ClipRRect(
                                        borderRadius: BorderRadius.circular(24),
                                        child: SizedBox(
                                          height: math.min(
                                            pane.maxWidth * 9 / 16,
                                            pane.maxHeight * .58,
                                          ),
                                          width: double.infinity,
                                          child: _player(),
                                        ),
                                      ),
                                      const SizedBox(height: 12),
                                      Expanded(
                                        child: _about(includeRelated: false),
                                      ),
                                    ],
                                  ),
                            ),
                          ),
                          const SizedBox(width: 20),
                          SizedBox(
                            width: sideWidth,
                            child: Material(
                              color: colors.surfaceContainerLow,
                              borderRadius: BorderRadius.circular(24),
                              clipBehavior: Clip.antiAlias,
                              child: Column(
                                children: [
                                  _navigation(recommendations: true),
                                  const Divider(height: 1),
                                  Expanded(
                                    child: IndexedStack(
                                      index: tabs.index,
                                      children: [
                                        _recommendations(),
                                        _commentList(),
                                      ],
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                );
              }
              final playerHeight = math.min(
                math.min(
                      constraints.maxWidth,
                      widget.tablet ? 1024 : double.infinity,
                    ) *
                    9 /
                    16,
                constraints.maxHeight * .43,
              );
              return Center(
                child: ConstrainedBox(
                  constraints: BoxConstraints(
                    maxWidth: widget.tablet ? 1024 : double.infinity,
                  ),
                  child: Column(
                    key: ValueKey(
                      widget.tablet ? 'bili-tablet-stacked' : 'bili-phone',
                    ),
                    children: [
                      SizedBox(
                        height: playerHeight,
                        width: double.infinity,
                        child: _player(),
                      ),
                      _navigation(),
                      Divider(
                        height: 1,
                        color: colors.outlineVariant.withValues(alpha: .45),
                      ),
                      Expanded(
                        child: IndexedStack(
                          index: tabs.index,
                          children: [_about(), _commentList()],
                        ),
                      ),
                    ],
                  ),
                ),
              );
            },
          ),
        ),
      ),
    );
  }

  Widget _navigation({bool recommendations = false}) => Material(
    color: Theme.of(context).colorScheme.surface,
    child: Row(
      children: [
        Expanded(
          child: TabBar(
            controller: tabs,
            dividerHeight: 0,
            tabs: [
              Tab(text: recommendations ? '推荐' : '简介'),
              Tab(
                text:
                    info?.stat('comments') == null
                        ? '评论'
                        : '评论 ${compactCount(info!.stat('comments'))}',
              ),
            ],
          ),
        ),
        if (!recommendations)
          IconButton(
            tooltip: '发送弹幕',
            onPressed: info == null ? null : () => _accountAction('发送弹幕'),
            icon: const Icon(Icons.chat_bubble_outline_rounded),
          ),
        PopupMenuButton<String>(
          tooltip: '更多',
          onSelected: (action) {
            if (action == 'official') {
              widget.bridge.call('official', {'login': false});
            }
            if (action == 'later') unawaited(_local('later'));
            if (action == 'danmaku') _accountAction('发送弹幕');
          },
          itemBuilder:
              (_) => [
                const PopupMenuItem(value: 'official', child: Text('打开官方页')),
                if (recommendations && info != null)
                  const PopupMenuItem(value: 'danmaku', child: Text('发送弹幕')),
                if (info != null)
                  PopupMenuItem(
                    value: 'later',
                    child: Text(later ? '移出稍后看' : '加入稍后看'),
                  ),
              ],
        ),
      ],
    ),
  );

  Widget _player() {
    return Stack(
      key: playerKey,
      fit: StackFit.expand,
      children: [
        const ColoredBox(color: Colors.black),
        if (widget.nativePlayer)
          const AndroidView(
            viewType: 'openscope/bili_player',
            layoutDirection: TextDirection.ltr,
            creationParamsCodec: StandardMessageCodec(),
          ),
        if ((loading ||
                videoPending ||
                detailError != null ||
                playError != null) &&
            cover != null)
          Positioned.fill(
            child: Image.network(
              cover!,
              fit: BoxFit.contain,
              errorBuilder: (_, _, _) => const SizedBox.shrink(),
            ),
          ),
        if (loading || videoPending)
          const Center(child: CircularProgressIndicator(color: Colors.white)),
        if (playError != null)
          Container(
            color: Colors.black.withValues(alpha: .7),
            alignment: Alignment.center,
            child: Padding(
              padding: const EdgeInsets.all(20),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    playError!,
                    textAlign: TextAlign.center,
                    style: const TextStyle(color: Colors.white, fontSize: 14),
                  ),
                  const SizedBox(height: 12),
                  Wrap(
                    spacing: 12,
                    children: [
                      FilledButton.tonal(
                        onPressed: _play,
                        child: const Text('重试'),
                      ),
                      FilledButton(
                        onPressed:
                            () => widget.bridge.call('official', {
                              'login': false,
                            }),
                        child: const Text('官方页播放'),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
        if (!fullscreen)
          Positioned(
            left: 4,
            top: 4,
            child: IconButton.filledTonal(
              style: IconButton.styleFrom(
                backgroundColor: Colors.black.withValues(alpha: .5),
                foregroundColor: Colors.white,
              ),
              tooltip: '返回',
              onPressed: _back,
              icon: const Icon(Icons.arrow_back_rounded),
            ),
          ),
        if (!fullscreen && !loading && playError == null)
          Positioned(
            right: 4,
            top: 4,
            child: IconButton.filledTonal(
              style: IconButton.styleFrom(
                backgroundColor: Colors.black.withValues(alpha: .5),
                foregroundColor: Colors.white,
              ),
              tooltip: '横屏全屏',
              onPressed: () => _setFullscreen(true),
              icon: const Icon(Icons.fullscreen_rounded),
            ),
          ),
      ],
    );
  }

  Widget _about({bool includeRelated = true}) {
    if (loading) return const Center(child: CircularProgressIndicator());
    if (detailError != null) {
      return _failure(
        detailError!,
        retry: () => _load(id, entryTitle, cover),
        login: errorCode == 'LOGIN_REQUIRED',
      );
    }
    final video = info;
    if (video == null) return const SizedBox.shrink();
    return Scrollbar(
      controller: aboutScroll,
      child: CustomScrollView(
        controller: aboutScroll,
        key: PageStorageKey('about:$id'),
        slivers: [
          SliverToBoxAdapter(child: _information(video)),
          if (includeRelated) ..._relatedSlivers(),
          const SliverToBoxAdapter(child: SizedBox(height: 24)),
        ],
      ),
    );
  }

  Widget _recommendations() {
    if (loading) return const Center(child: CircularProgressIndicator());
    if (detailError != null) {
      return const Center(
        child: Padding(
          padding: EdgeInsets.all(24),
          child: Text('视频信息加载后显示相关推荐'),
        ),
      );
    }
    return Scrollbar(
      controller: relatedScroll,
      child: CustomScrollView(
        key: PageStorageKey('recommendations:$id'),
        controller: relatedScroll,
        slivers: _relatedSlivers(),
      ),
    );
  }

  List<Widget> _relatedSlivers() => [
    SliverToBoxAdapter(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 20, 16, 12),
        child: Text(
          '相关推荐',
          style: Theme.of(
            context,
          ).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.bold),
        ),
      ),
    ),
    if (relatedLoading)
      const SliverToBoxAdapter(
        child: Padding(
          padding: EdgeInsets.all(20),
          child: Center(child: CircularProgressIndicator()),
        ),
      ),
    if (relatedError != null)
      SliverToBoxAdapter(
        child: _failure(
          relatedError!,
          retry: () {
            setState(() {
              relatedError = null;
              relatedLoading = true;
            });
            unawaited(_related(selection, id));
          },
        ),
      ),
    if (!relatedLoading && relatedError == null && related.isEmpty)
      const SliverToBoxAdapter(
        child: Padding(padding: EdgeInsets.all(24), child: Text('暂无相关推荐')),
      ),
    SliverList.builder(
      itemCount: related.length,
      itemBuilder: (_, index) => _relatedCard(related[index]),
    ),
    const SliverToBoxAdapter(child: SizedBox(height: 24)),
  ];

  Widget _information(VideoDetail video) {
    final colors = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 16, 16, 0),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              _avatar(video.author['avatar'], 42),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      text(video.author['name']),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                        fontSize: 15,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      'UP 主',
                      style: TextStyle(
                        fontSize: 12,
                        color: colors.onSurfaceVariant,
                      ),
                    ),
                  ],
                ),
              ),
              FilledButton.tonal(
                onPressed: () => _accountAction('关注'),
                child: const Text('关注'),
              ),
            ],
          ),
          const SizedBox(height: 12),
          InkWell(
            borderRadius: BorderRadius.circular(12),
            onTap: () => setState(() => expanded = !expanded),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(
                  child: Text(
                    video.title,
                    maxLines: expanded ? null : 2,
                    overflow:
                        expanded ? TextOverflow.visible : TextOverflow.ellipsis,
                    style: Theme.of(context).textTheme.titleMedium?.copyWith(
                      fontSize: 18,
                      height: 1.4,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
                Icon(
                  expanded
                      ? Icons.expand_less_rounded
                      : Icons.expand_more_rounded,
                  color: colors.onSurfaceVariant,
                ),
              ],
            ),
          ),
          const SizedBox(height: 10),
          Wrap(
            spacing: 14,
            runSpacing: 6,
            children: [
              if (video.stat('views') != null)
                _metric(
                  Icons.play_circle_outline_rounded,
                  '${compactCount(video.stat('views'))} 播放',
                ),
              if (video.stat('danmaku') != null)
                _metric(
                  Icons.comment_outlined,
                  '${compactCount(video.stat('danmaku'))} 弹幕',
                ),
              if (video.publishedAt != null)
                Text(
                  dateLabel(video.publishedAt, includeTime: true),
                  style: TextStyle(
                    fontSize: 12,
                    color: colors.onSurfaceVariant,
                  ),
                ),
            ],
          ),
          if (expanded && video.description.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(top: 14),
              child: SelectableText(
                video.description,
                style: TextStyle(
                  fontSize: 14,
                  height: 1.6,
                  color: colors.onSurfaceVariant,
                ),
              ),
            ),
          const SizedBox(height: 16),
          Container(
            decoration: BoxDecoration(
              color: colors.surfaceContainerLow,
              borderRadius: BorderRadius.circular(24),
            ),
            child: Row(
              children: [
                _action(
                  Icons.thumb_up_outlined,
                  video.stat('likes'),
                  '点赞',
                  () => _accountAction('点赞'),
                ),
                _action(
                  Icons.toll_rounded,
                  video.stat('coins'),
                  '投币',
                  () => _accountAction('投币'),
                ),
                _action(
                  Icons.star_outline_rounded,
                  video.stat('favorites'),
                  'B站收藏',
                  () => _accountAction('收藏'),
                ),
                _action(
                  favorite
                      ? Icons.bookmark_rounded
                      : Icons.bookmark_outline_rounded,
                  null,
                  '本地',
                  () => _local('favorite'),
                  selected: favorite,
                ),
                _action(
                  Icons.share_outlined,
                  video.stat('shares'),
                  '分享',
                  () async {
                    try {
                      await widget.bridge.call('share');
                    } on PlatformException catch (failure) {
                      _notice(failure.message ?? '分享暂时未能打开');
                    }
                  },
                ),
              ],
            ),
          ),
          if (video.pages.length > 1)
            Padding(
              padding: const EdgeInsets.only(top: 16),
              child: Material(
                color: colors.secondaryContainer,
                borderRadius: BorderRadius.circular(20),
                child: InkWell(
                  borderRadius: BorderRadius.circular(20),
                  onTap: () => _parts(video),
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Row(
                      children: [
                        const Icon(Icons.playlist_play_rounded),
                        const SizedBox(width: 10),
                        Expanded(
                          child: Text(
                            '选集 · ${text(video.pages[part]['title'])}',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ),
                        Text('${part + 1}/${video.pages.length}'),
                        const SizedBox(width: 4),
                        const Icon(Icons.chevron_right_rounded),
                      ],
                    ),
                  ),
                ),
              ),
            ),
          if (video.series.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: ListTile(
                tileColor: colors.surfaceContainerLow,
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(20),
                ),
                leading: const Icon(Icons.video_library_outlined),
                title: Text(text(video.series['title'])),
                trailing: const Icon(Icons.chevron_right_rounded),
                onTap: () => widget.bridge.call('official', {'login': false}),
              ),
            ),
        ],
      ),
    );
  }

  Widget _action(
    IconData icon,
    int? value,
    String label,
    Future<void> Function() callback, {
    bool selected = false,
  }) {
    final colors = Theme.of(context).colorScheme;
    return Expanded(
      child: InkWell(
        borderRadius: BorderRadius.circular(24),
        onTap: libraryBusy ? null : callback,
        child: Padding(
          padding: const EdgeInsets.symmetric(vertical: 14, horizontal: 2),
          child: Column(
            children: [
              Icon(
                icon,
                size: 24,
                color: selected ? colors.primary : colors.onSurfaceVariant,
              ),
              const SizedBox(height: 6),
              Text(
                value == null ? (selected ? '已收藏' : '') : compactCount(value),
                maxLines: 1,
                style: TextStyle(
                  fontSize: 12,
                  fontWeight: selected ? FontWeight.bold : FontWeight.normal,
                  color: selected ? colors.primary : colors.onSurfaceVariant,
                ),
              ),
              Text(
                label,
                maxLines: 1,
                style: TextStyle(fontSize: 11, color: colors.onSurfaceVariant),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Future<void> _parts(VideoDetail video) async {
    final selected = await showModalBottomSheet<int>(
      context: context,
      showDragHandle: true,
      builder:
          (_) => SafeArea(
            top: false,
            child: ListView.builder(
              shrinkWrap: true,
              itemCount: video.pages.length,
              itemBuilder:
                  (context, index) => ListTile(
                    selected: part == index,
                    leading: Text('P${index + 1}'),
                    title: Text(text(video.pages[index]['title'])),
                    subtitle: Text(
                      durationLabel(count(video.pages[index]['duration'])),
                    ),
                    trailing:
                        part == index ? const Icon(Icons.check_rounded) : null,
                    onTap: () => Navigator.pop(context, index),
                  ),
            ),
          ),
    );
    if (selected != null && mounted && selected != part) {
      setState(() => part = selected);
      unawaited(_play());
    }
  }

  Widget _relatedCard(Map<String, dynamic> item) {
    final colors = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 5),
      child: Material(
        color: colors.surfaceContainerLow,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(20),
          side: BorderSide(color: colors.outlineVariant.withValues(alpha: .55)),
        ),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          onTap: () => _openRelated(item),
          child: Padding(
            padding: const EdgeInsets.all(10),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                SizedBox(
                  width: 120,
                  child: AspectRatio(
                    aspectRatio: 16 / 9,
                    child: ClipRRect(
                      borderRadius: BorderRadius.circular(12),
                      child: Stack(
                        fit: StackFit.expand,
                        children: [
                          _image(item['cover']),
                          Positioned(
                            bottom: 4,
                            right: 4,
                            child: Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 4,
                                vertical: 2,
                              ),
                              decoration: BoxDecoration(
                                color: Colors.black.withValues(alpha: .75),
                                borderRadius: BorderRadius.circular(4),
                              ),
                              child: Text(
                                durationLabel(count(item['duration'])),
                                style: const TextStyle(
                                  fontSize: 11,
                                  color: Colors.white,
                                ),
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        text(item['title']),
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          fontSize: 14,
                          height: 1.4,
                          fontWeight: FontWeight.w500,
                        ),
                      ),
                      const SizedBox(height: 6),
                      Text(
                        text(item['author']),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontSize: 12,
                          color: colors.onSurfaceVariant,
                        ),
                      ),
                      const SizedBox(height: 4),
                      Wrap(
                        spacing: 8,
                        runSpacing: 4,
                        children: [
                          if (count(item['views']) != null)
                            _metric(
                              Icons.play_arrow_rounded,
                              compactCount(count(item['views'])),
                            ),
                          if (count(item['comments']) != null)
                            _metric(
                              Icons.chat_bubble_outline_rounded,
                              compactCount(count(item['comments'])),
                            ),
                        ],
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _commentList() {
    if (info == null) return const SizedBox.shrink();
    return ListView.builder(
      key: PageStorageKey('comments:${info!.bvid}'),
      controller: commentsScroll,
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 24),
      itemCount: comments.length + 1,
      itemBuilder: (_, index) {
        if (index == comments.length) {
          if (commentsLoading) {
            return const Padding(
              padding: EdgeInsets.all(24),
              child: Center(child: CircularProgressIndicator()),
            );
          }
          if (commentsError != null) {
            return _failure(commentsError!, retry: _comments);
          }
          if (commentsPage == 0) {
            return TextButton(onPressed: _comments, child: const Text('加载评论'));
          }
          if (commentsMore) {
            return Padding(
              padding: const EdgeInsets.only(top: 16),
              child: OutlinedButton(
                onPressed: _comments,
                child: const Text('更多评论'),
              ),
            );
          }
          return Padding(
            padding: const EdgeInsets.all(24),
            child: Center(child: Text(comments.isEmpty ? '暂无评论' : '已显示当前评论')),
          );
        }
        final item = comments[index];
        final colors = Theme.of(context).colorScheme;
        return Padding(
          padding: const EdgeInsets.only(bottom: 12),
          child: Container(
            decoration: BoxDecoration(
              color: colors.surfaceContainerLow,
              borderRadius: BorderRadius.circular(20),
            ),
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    _avatar(item['avatar'], 32),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            text(item['author']),
                            style: const TextStyle(
                              fontSize: 13,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                          if (count(item['publishedAt']) != null)
                            Text(
                              dateLabel(count(item['publishedAt'])),
                              style: TextStyle(
                                fontSize: 11,
                                color: colors.onSurfaceVariant,
                              ),
                            ),
                        ],
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                SelectableText(
                  text(item['message']),
                  style: const TextStyle(fontSize: 14, height: 1.6),
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    if (count(item['likes']) != null)
                      _metric(
                        Icons.thumb_up_outlined,
                        compactCount(count(item['likes'])),
                      ),
                    const Spacer(),
                    if ((count(item['replies']) ?? 0) > 0)
                      TextButton(
                        onPressed: () => _accountAction('查看楼中楼回复'),
                        child: Text(
                          '${compactCount(count(item['replies']))} 条回复',
                        ),
                      ),
                  ],
                ),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _metric(IconData icon, String label) => Row(
    mainAxisSize: MainAxisSize.min,
    children: [
      Icon(
        icon,
        size: 14,
        color: Theme.of(context).colorScheme.onSurfaceVariant,
      ),
      const SizedBox(width: 4),
      Text(
        label,
        style: TextStyle(
          fontSize: 12,
          color: Theme.of(context).colorScheme.onSurfaceVariant,
        ),
      ),
    ],
  );
  Widget _image(Object? url) {
    final safe = imageUrl(url);
    final placeholder = ColoredBox(
      color: Theme.of(context).colorScheme.surfaceContainerHigh,
      child: Icon(
        Icons.play_arrow_rounded,
        color: Theme.of(context).colorScheme.onSurfaceVariant,
      ),
    );
    return safe == null
        ? placeholder
        : Image.network(
          safe,
          fit: BoxFit.cover,
          cacheWidth: 480,
          errorBuilder: (_, _, _) => placeholder,
        );
  }

  Widget _avatar(Object? url, double size) => SizedBox(
    width: size,
    height: size,
    child: ClipOval(
      child:
          imageUrl(url) == null
              ? const Icon(Icons.person_rounded)
              : Image.network(
                imageUrl(url)!,
                fit: BoxFit.cover,
                cacheWidth: 128,
                errorBuilder: (_, _, _) => const Icon(Icons.person_rounded),
              ),
    ),
  );

  Widget _failure(
    String message, {
    required VoidCallback retry,
    bool login = false,
  }) => Padding(
    padding: const EdgeInsets.all(24),
    child: Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(
          message,
          textAlign: TextAlign.center,
          style: Theme.of(context).textTheme.bodyMedium,
        ),
        const SizedBox(height: 12),
        Wrap(
          spacing: 8,
          alignment: WrapAlignment.center,
          children: [
            OutlinedButton(onPressed: retry, child: const Text('重试')),
            FilledButton.tonal(
              onPressed: () => widget.bridge.call('official', {'login': login}),
              child: Text(login ? '登录 B 站' : '打开官方页'),
            ),
          ],
        ),
      ],
    ),
  );
}
