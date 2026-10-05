import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openscope_detail/detail_models.dart';
import 'package:openscope_detail/douyin_detail.dart';
import 'package:openscope_detail/douyin_models.dart';

class FakeDouyinBridge extends DouyinDetailBridge {
  final calls = <({String method, Map<String, Object?>? arguments})>[];
  final library = <String, bool>{'favorite': false, 'later': false};
  bool failOfficial = false;
  bool failDetailRefresh = false;
  bool wrongRefreshId = false;
  bool invalidRefreshSchema = false;
  bool failFirstPlay = false;
  int failInitialDetails = 0;
  String? refreshPresentation;
  String? failNextDetailId;
  String playState = 'ready';
  bool repeatDescription = false;

  int callsFor(String method) =>
      calls.where((call) => call.method == method).length;

  @override
  Future<Object?> call(String method, [Map<String, Object?>? arguments]) async {
    calls.add((method: method, arguments: arguments));
    switch (method) {
      case 'detail':
        final id = arguments?['id'] as String? ?? 'first';
        final refresh = arguments?['refresh'] == true;
        final mismatchId = refresh && wrongRefreshId;
        if (id == failNextDetailId) {
          failNextDetailId = null;
          throw PlatformException(code: 'DETAIL_FAILED', message: '登录后才能读取此视频');
        }
        if (refresh && failDetailRefresh) {
          throw PlatformException(
            code: 'REFRESH_FAILED',
            message: 'CDN 地址刷新失败',
          );
        }
        if (mismatchId) {
          wrongRefreshId = false;
        } else if (!refresh && failInitialDetails > 0) {
          failInitialDetails--;
          throw PlatformException(
            code: 'LOGIN_REQUIRED',
            message: '登录后才能读取此视频',
          );
        }
        final short = id.startsWith('short');
        final portraitLong = id == 'portrait-long';
        final title =
            id == 'first'
                ? '适合小屏幕的完整视频标题'
                : (portraitLong ? '竖向长视频的完整标题' : '第二条短视频标题');
        return {
          'schemaVersion': refresh && invalidRefreshSchema ? 2 : 1,
          'id': mismatchId ? 'wrong-id' : id,
          'title': title,
          'description':
              repeatDescription
                  ? '  $title  '
                  : '完整视频简介会根据服务端详情展示。长文本用于检查 320dp 宽度和放大字号时的换行，不使用搜索结果摘要代替正文。',
          'publishedAt': 1700000000,
          'durationMs': 93000,
          'width': portraitLong ? 1080 : (short ? 720 : 1920),
          'height': portraitLong ? 1920 : (short ? 1280 : 1080),
          'presentation':
              refresh && refreshPresentation != null
                  ? refreshPresentation
                  : short
                  ? 'short'
                  : 'long',
          'author': {'name': '测试作者', 'description': '作者介绍可以较长，也应该自然换行。'},
          if (id != 'missing-stats') 'stats': {'likes': 21, 'comments': 3},
          'library': library,
        };
      case 'play':
        if (failFirstPlay) {
          failFirstPlay = false;
          throw PlatformException(code: 'PLAY_FAILED', message: '视频播放失败');
        }
        return {'durationMs': 93000, 'state': playState};
      case 'library':
        final action = arguments?['action'];
        library[action == 'favorite' ? 'favorite' : 'later'] =
            !(library[action == 'favorite' ? 'favorite' : 'later'] ?? false);
        return Map<String, bool>.of(library);
      case 'official':
        if (failOfficial) {
          throw PlatformException(
            code: 'OFFICIAL_UNAVAILABLE',
            message: '官方页面暂时无法打开',
          );
        }
        return true;
      default:
        return true;
    }
  }
}

Future<void> pumpScreen(
  WidgetTester tester, {
  required Size size,
  required FakeDouyinBridge bridge,
  required Map<String, dynamic> entry,
  List<Map<String, dynamic>> queue = const [],
  double textScale = 1,
  bool darkTheme = true,
  bool nativePlayer = false,
  GlobalKey<DouyinDetailScreenState>? stateKey,
}) async {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  await tester.pumpWidget(
    MaterialApp(
      theme: ThemeData(
        useMaterial3: true,
        colorScheme: hostColors({}, darkTheme),
      ),
      builder:
          (context, child) => MediaQuery(
            data: MediaQuery.of(
              context,
            ).copyWith(textScaler: TextScaler.linear(textScale)),
            child: child!,
          ),
      home: DouyinDetailScreen(
        key: stateKey,
        bridge: bridge,
        entry: entry,
        queue: queue,
        nativePlayer: nativePlayer,
      ),
    ),
  );
  await tester.pumpAndSettle();
}

void main() {
  test(
    'model preserves missing counters and supplies validated media dimensions',
    () {
      final detail = DouyinDetail({
        'schemaVersion': 1,
        'id': 'short-1',
        'width': 720,
        'height': 1280,
        'presentation': 'short',
        'stats': {'likes': 0},
      });
      expect(detail.isShort, isTrue);
      expect(detail.aspectRatio, closeTo(.5625, .0001));
      expect(detail.stat('views'), isNull);
      expect(detail.stat('likes'), 0);
      expect(hostColors({'primary': 0xffb7cc9f}, true).onSurface, Colors.white);
      expect(
        douyinImageUrl('http://cdn.example.com/image.jpg'),
        'https://cdn.example.com/image.jpg',
      );
      expect(douyinImageUrl('https://user@cdn.example.com/image.jpg'), isNull);
    },
  );

  testWidgets('320dp and 1.3 text scale keep long details readable', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge();
    await pumpScreen(
      tester,
      size: const Size(320, 900),
      bridge: bridge,
      entry: const {'id': 'first', 'title': '搜索标题'},
      textScale: 1.3,
    );
    expect(find.text('适合小屏幕的完整视频标题'), findsOneWidget);
    expect(
      find.text('完整视频简介会根据服务端详情展示。长文本用于检查 320dp 宽度和放大字号时的换行，不使用搜索结果摘要代替正文。'),
      findsOneWidget,
    );
    expect(find.text('暂无公开统计数据'), findsNothing);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('same title and description are displayed only once', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge()..repeatDescription = true;
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'first', 'title': '搜索标题'},
    );

    expect(find.text('适合小屏幕的完整视频标题'), findsOneWidget);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('320dp and 1.3 text scale fit short video actions', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge();
    await pumpScreen(
      tester,
      size: const Size(320, 900),
      bridge: bridge,
      entry: const {'id': 'short-1', 'title': '短视频搜索标题'},
      queue: const [
        {'id': 'short-2', 'title': '下一条短视频'},
      ],
      textScale: 1.3,
    );
    expect(find.text('第二条短视频标题'), findsOneWidget);
    expect(find.text('官方评论'), findsOneWidget);
    expect(find.byKey(const ValueKey('douyin-active-player')), findsOneWidget);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets(
    'short metadata moves above visible controls, ignores stale events, and resets',
    (tester) async {
      final bridge = FakeDouyinBridge();
      final key = GlobalKey<DouyinDetailScreenState>();
      await pumpScreen(
        tester,
        size: const Size(320, 640),
        bridge: bridge,
        entry: const {'id': 'short-1', 'title': '第一条'},
        queue: const [
          {'id': 'short-1', 'title': '第一条'},
          {'id': 'short-2', 'title': '第二条'},
        ],
        textScale: 1.3,
        stateKey: key,
      );

      final initialSelection = key.currentState!.selection;
      final pageFinder = find.byKey(const ValueKey('douyin-short-active-page'));
      final cardFinder = find.byKey(
        const ValueKey('douyin-short-metadata-card'),
      );
      double bottomGap() =>
          tester.getRect(pageFinder).bottom - tester.getRect(cardFinder).bottom;

      expect(bottomGap(), closeTo(8, .5));
      await key.currentState!.handleNativeCall(
        MethodCall('controlsVisibility', {
          'selection': initialSelection,
          'visible': true,
        }),
      );
      await tester.pumpAndSettle();

      final pageRect = tester.getRect(pageFinder);
      final ratio = key.currentState!.detail!.aspectRatio!;
      final fittedWidth = math.min(
        math.min(pageRect.width, 560.0),
        pageRect.height * ratio,
      );
      final fittedHeight = fittedWidth / ratio;
      final expectedGap = math.max(
        8.0,
        (pageRect.height - fittedHeight) / 2 + 84,
      );
      final visibleGap = bottomGap();
      expect(visibleGap, closeTo(expectedGap, 1));
      expect(visibleGap, greaterThan(80));
      expect(tester.takeException(), isNull);

      await key.currentState!.handleNativeCall(
        MethodCall('controlsVisibility', {
          'selection': initialSelection - 1,
          'visible': false,
        }),
      );
      await tester.pumpAndSettle();
      expect(key.currentState!.controlsVisible, isTrue);
      expect(bottomGap(), closeTo(visibleGap, .5));

      await key.currentState!.handleNativeCall(
        MethodCall('controlsVisibility', {
          'selection': initialSelection,
          'visible': false,
        }),
      );
      await tester.pumpAndSettle();
      expect(bottomGap(), closeTo(8, .5));
      expect(tester.takeException(), isNull);

      await key.currentState!.handleNativeCall(
        MethodCall('controlsVisibility', {
          'selection': initialSelection,
          'visible': true,
        }),
      );
      await tester.pumpAndSettle();
      await key.currentState!.handleNativeCall(
        MethodCall('verticalSwipe', {
          'selection': initialSelection,
          'direction': 1,
        }),
      );
      await tester.pumpAndSettle();
      expect(key.currentState!.selection, initialSelection + 1);
      expect(key.currentState!.controlsVisible, isFalse);
      expect(bottomGap(), closeTo(8, .5));

      await key.currentState!.handleNativeCall(
        MethodCall('controlsVisibility', {
          'selection': initialSelection,
          'visible': true,
        }),
      );
      await tester.pumpAndSettle();
      expect(key.currentState!.controlsVisible, isFalse);
      expect(bottomGap(), closeTo(8, .5));
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );

  testWidgets('tablet uses player and detail columns', (tester) async {
    final bridge = FakeDouyinBridge();
    await pumpScreen(
      tester,
      size: const Size(1200, 900),
      bridge: bridge,
      entry: const {'id': 'first', 'title': '搜索标题'},
    );
    expect(find.byType(VerticalDivider), findsOneWidget);
    expect(find.text('在抖音官方页查看评论'), findsOneWidget);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('portrait long player leaves room for the details', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge();
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'portrait-long', 'title': '竖向长视频'},
    );
    final playerSize = tester.getSize(
      find.byKey(const ValueKey('douyin-player-frame')),
    );
    expect(playerSize.height, lessThan(450));
    expect(find.text('竖向长视频的完整标题'), findsOneWidget);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('short queue preserves host order around a non-first entry', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge();
    final key = GlobalKey<DouyinDetailScreenState>();
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'short-2', 'title': '中间项'},
      queue: const [
        {'id': 'short-1', 'title': '前一项'},
        {'id': 'short-2', 'title': '中间项'},
        {'id': 'short-3', 'title': '后一项'},
      ],
      stateKey: key,
    );
    expect(find.byKey(const ValueKey('douyin-active-player')), findsOneWidget);
    expect(find.byType(PageView), findsOneWidget);
    expect(key.currentState!.activeIndex, 1);
    expect(
      bridge.calls
          .lastWhere((call) => call.method == 'select')
          .arguments?['id'],
      'short-2',
    );

    Future<void> swipe(int direction) async {
      await key.currentState!.handleNativeCall(
        MethodCall('verticalSwipe', {
          'selection': key.currentState!.selection,
          'direction': direction,
        }),
      );
      await tester.pumpAndSettle();
    }

    await swipe(-1);
    expect(key.currentState!.activeIndex, 0);
    expect(
      bridge.calls
          .lastWhere((call) => call.method == 'select')
          .arguments?['id'],
      'short-1',
    );
    await swipe(1);
    expect(key.currentState!.activeIndex, 1);
    expect(
      bridge.calls
          .lastWhere((call) => call.method == 'select')
          .arguments?['id'],
      'short-2',
    );
    await swipe(1);
    expect(key.currentState!.activeIndex, 2);
    expect(
      bridge.calls
          .lastWhere((call) => call.method == 'select')
          .arguments?['id'],
      'short-3',
    );

    expect(find.text('第二条短视频标题'), findsOneWidget);
    expect(find.byKey(const ValueKey('douyin-active-player')), findsOneWidget);
    expect(bridge.callsFor('select'), 4);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('light host keeps short-mode error and controls white on video', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge()..failFirstPlay = true;
    await pumpScreen(
      tester,
      size: const Size(360, 800),
      bridge: bridge,
      entry: const {'id': 'short-1', 'title': '短视频搜索标题'},
      darkTheme: false,
    );
    final errorText = tester.widget<Text>(find.text('视频播放失败'));
    expect(errorText.style?.color, Colors.white);
    final metadataTitle = tester.widget<Text>(find.text('第二条短视频标题'));
    expect(metadataTitle.style?.color, Colors.white);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('retry refreshes detail before retrying playback', (
    tester,
  ) async {
    final bridge =
        FakeDouyinBridge()
          ..failFirstPlay = true
          ..failDetailRefresh = true;
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'first', 'title': '搜索标题'},
    );
    expect(bridge.callsFor('play'), 1);

    await tester.tap(find.text('重试').first);
    await tester.pumpAndSettle();
    expect(bridge.callsFor('detail'), 2);
    expect(bridge.callsFor('play'), 1);
    expect(find.text('CDN 地址刷新失败'), findsWidgets);
    expect(find.text('官方页面'), findsWidgets);

    bridge.failDetailRefresh = false;
    await tester.tap(find.text('重试').first);
    await tester.pumpAndSettle();
    expect(bridge.callsFor('detail'), 3);
    expect(bridge.callsFor('play'), 2);
    final refreshIndex = bridge.calls.lastIndexWhere(
      (call) => call.method == 'detail' && call.arguments?['refresh'] == true,
    );
    final playIndex = bridge.calls.lastIndexWhere(
      (call) => call.method == 'play',
    );
    expect(refreshIndex, lessThan(playIndex));
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('retry rejects mismatched identity and schema before play', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge()..failFirstPlay = true;
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'first', 'title': '搜索标题'},
    );
    bridge.wrongRefreshId = true;
    await tester.tap(find.text('重试').first);
    await tester.pumpAndSettle();
    expect(bridge.callsFor('play'), 1);
    expect(find.text('返回的视频与当前选择不一致'), findsWidgets);

    bridge.invalidRefreshSchema = true;
    await tester.tap(find.text('重试').first);
    await tester.pumpAndSettle();
    expect(bridge.callsFor('play'), 1);
    expect(find.text('视频详情数据格式不受支持'), findsWidgets);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('officialReturned reloads details after initial login failure', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge()..failInitialDetails = 1;
    final key = GlobalKey<DouyinDetailScreenState>();
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'first', 'title': '搜索标题'},
      stateKey: key,
    );
    expect(find.text('登录后才能读取此视频'), findsOneWidget);
    await key.currentState!.handleNativeCall(
      const MethodCall('officialReturned'),
    );
    await tester.pumpAndSettle();
    expect(find.text('适合小屏幕的完整视频标题'), findsOneWidget);
    expect(bridge.callsFor('select'), 2);
    expect(bridge.callsFor('detail'), 2);
    expect(bridge.callsFor('play'), 1);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('manual mode switch only plays and survives detail refresh', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge();
    final key = GlobalKey<DouyinDetailScreenState>();
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'first', 'title': '搜索标题'},
      stateKey: key,
    );
    final token = key.currentState!.selection;
    final selects = bridge.callsFor('select');
    await tester.ensureVisible(find.text('短视频模式'));
    await tester.tap(find.text('短视频模式'));
    await tester.pumpAndSettle();
    expect(key.currentState!.selection, token);
    expect(bridge.callsFor('select'), selects);
    expect(
      bridge.calls
          .lastWhere((call) => call.method == 'play')
          .arguments?['shortMode'],
      isTrue,
    );
    expect(find.byType(PageView), findsOneWidget);

    await key.currentState!.handleNativeCall(
      const MethodCall('officialVerified'),
    );
    await tester.pumpAndSettle();
    expect(key.currentState!.shortMode, isTrue);
    expect(bridge.callsFor('select'), selects);
    expect(bridge.callsFor('play'), 2);

    await tester.tap(find.text('详情'));
    await tester.pumpAndSettle();
    expect(key.currentState!.selection, token);
    expect(bridge.callsFor('select'), selects);
    expect(
      bridge.calls
          .lastWhere((call) => call.method == 'play')
          .arguments?['shortMode'],
      isFalse,
    );
    expect(find.byType(PageView), findsNothing);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('refresh keeps the current playback mode when metadata changes', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge()..refreshPresentation = 'short';
    final key = GlobalKey<DouyinDetailScreenState>();
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'first', 'title': '搜索标题'},
      stateKey: key,
    );
    expect(key.currentState!.shortMode, isFalse);
    final selection = key.currentState!.selection;
    final selects = bridge.callsFor('select');
    final plays = bridge.callsFor('play');

    await key.currentState!.handleNativeCall(
      const MethodCall('officialReturned'),
    );
    await tester.pumpAndSettle();

    expect(key.currentState!.shortMode, isFalse);
    expect(key.currentState!.selection, selection);
    expect(bridge.callsFor('select'), selects);
    expect(bridge.callsFor('play'), plays);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('ready response settles native mode-switch loading state', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge()..playState = 'ready';
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
          if (call.method == 'create') return 0;
          if (call.method == 'resize') {
            final args = call.arguments as Map<Object?, Object?>;
            return {'width': args['width'], 'height': args['height']};
          }
          return null;
        });
    addTearDown(
      () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(SystemChannels.platform_views, null),
    );
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'first', 'title': '搜索标题'},
      nativePlayer: true,
    );

    await tester.ensureVisible(find.text('短视频模式'));
    await tester.tap(find.text('短视频模式'));
    await tester.pumpAndSettle();

    expect(bridge.callsFor('play'), 2);
    expect(find.byType(CircularProgressIndicator), findsNothing);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('fullscreen detail failure offers recovery without a spinner', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge()..failNextDetailId = 'short-fail';
    final key = GlobalKey<DouyinDetailScreenState>();
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'short-first', 'title': '短视频'},
      queue: const [
        {'id': 'short-first', 'title': '第一条'},
        {'id': 'short-fail', 'title': '第二条'},
      ],
      stateKey: key,
    );

    await tester.tap(find.byTooltip('全屏'));
    await tester.pumpAndSettle();
    expect(key.currentState!.fullscreen, isTrue);
    expect(find.byTooltip('退出全屏'), findsNothing);
    await key.currentState!.handleNativeCall(
      MethodCall('verticalSwipe', {
        'selection': key.currentState!.selection,
        'direction': 1,
      }),
    );
    await tester.pumpAndSettle();

    expect(find.text('登录后才能读取此视频'), findsOneWidget);
    expect(find.text('重试'), findsOneWidget);
    expect(find.text('官方页面'), findsOneWidget);
    expect(find.byType(CircularProgressIndicator), findsNothing);

    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    expect(key.currentState!.fullscreen, isTrue);
    expect(key.currentState!.activeItem.id, 'short-fail');
    expect(find.text('登录后才能读取此视频'), findsNothing);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('official failure is shown and return refresh keeps selection', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge()..failOfficial = true;
    final key = GlobalKey<DouyinDetailScreenState>();
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'first', 'title': '搜索标题'},
      stateKey: key,
    );
    await tester.ensureVisible(find.text('在抖音官方页查看评论'));
    await tester.tap(find.text('在抖音官方页查看评论'));
    await tester.pumpAndSettle();
    expect(find.text('官方页面暂时无法打开'), findsOneWidget);

    final beforeSelects = bridge.callsFor('select');
    final beforePlays = bridge.callsFor('play');
    await key.currentState!.handleNativeCall(
      const MethodCall('officialVerified'),
    );
    await tester.pumpAndSettle();
    expect(bridge.callsFor('detail'), 2);
    expect(bridge.callsFor('select'), beforeSelects);
    expect(bridge.callsFor('play'), beforePlays);
    expect(bridge.calls.last.arguments?['refresh'], isTrue);

    await tester.tap(find.byTooltip('全屏'));
    await tester.pumpAndSettle();
    expect(key.currentState!.fullscreen, isTrue);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(key.currentState!.fullscreen, isFalse);
    expect(bridge.callsFor('close'), 0);
    expect(bridge.callsFor('fullscreen'), 2);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('empty stats are omitted and explained in the details', (
    tester,
  ) async {
    final bridge = FakeDouyinBridge();
    await pumpScreen(
      tester,
      size: const Size(412, 900),
      bridge: bridge,
      entry: const {'id': 'missing-stats', 'title': '搜索标题'},
    );
    expect(find.text('暂无公开统计数据'), findsOneWidget);
    expect(find.textContaining('点赞 0'), findsNothing);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
