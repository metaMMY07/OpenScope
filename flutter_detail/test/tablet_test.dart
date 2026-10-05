import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openscope_detail/bili_detail.dart';
import 'package:openscope_detail/reading_detail.dart';

class TabletBiliBridge extends DetailBridge {
  final calls = <String>[];

  @override
  Future<Object?> call(String method, [Map<String, Object?>? arguments]) async {
    calls.add(method);
    switch (method) {
      case 'detail':
        final id = arguments?['id'] as String? ?? 'BV1abcde1234';
        return {
          'bvid': id,
          'aid': 123,
          'cid': 456,
          'title': '平板原生详情视频标题',
          'description': '适配平板的完整简介。',
          'publishedAt': 1700000000,
          'author': {'name': '平板测试 UP 主'},
          'stats': {
            'views': 227000,
            'likes': 7782,
            'coins': 1397,
            'favorites': 2295,
            'comments': 1192,
          },
          'pages': [
            {'cid': 456, 'title': '第一集', 'duration': 123},
          ],
        };
      case 'related':
        return List.generate(
          48,
          (index) => {
            'id': 'BV1tablet${index.toString().padLeft(4, '0')}',
            'title': '平板推荐片 $index',
            'author': '推荐作者',
            'duration': 277,
            'views': 38000,
            'comments': 36,
          },
        );
      case 'comments':
        return {
          'items': [
            {
              'id': 1,
              'author': '平板评论者',
              'message': '平板侧栏按需加载的评论',
              'likes': 18,
              'replies': 0,
            },
          ],
          'page': 1,
          'hasMore': false,
        };
      case 'library':
        return {'favorite': false, 'later': false};
      default:
        return true;
    }
  }
}

class TabletReadingBridge extends ReadingBridge {
  TabletReadingBridge(this.fixture);

  final Map<String, Object?> fixture;
  final calls = <String>[];

  @override
  Future<Object?> call(String method, [Map<String, Object?>? arguments]) async {
    calls.add(method);
    if (method == 'detail') return fixture;
    if (method == 'library') return {'favorite': false, 'later': false};
    return true;
  }
}

Map<String, Object?> zhihuFixture() => {
  'platform': 'ZHIHU',
  'title': '知乎平板长文的完整标题',
  'author': '知乎平板作者',
  'authorDescription': '用于验证侧栏布局的作者说明文字。',
  'publishedAt': 1720000000,
  'stats': {'likes': 1200, 'comments': 36},
  'library': {'favorite': false, 'later': false},
  'images': [],
  'blocks': List.generate(
    90,
    (index) => {
      'type': 'paragraph',
      'text': '知乎长文第 $index 段。正文用于检查宽屏和竖屏切换时的滚动位置。',
    },
  ),
};

Map<String, Object?> xhsFixture() => {
  'platform': 'XHS',
  'title': '左右分栏小红书笔记标题',
  'author': '小红书平板作者',
  'authorDescription': '图片笔记作者简介。',
  'publishedAt': 1720000000,
  'stats': {'likes': 120, 'favorites': 35},
  'library': {'favorite': false, 'later': false},
  'images': List.generate(
    3,
    (index) => {'url': 'https://sns-webpic-qc.xhscdn.com/tablet-photo-$index'},
  ),
  'blocks': [
    {'type': 'paragraph', 'text': '图集右侧正文内容。'},
  ],
};

void setViewSize(WidgetTester tester, double width, double height) {
  tester.view.physicalSize = Size(width, height);
  tester.view.devicePixelRatio = 1;
}

Future<void> pumpFrames(WidgetTester tester, {int count = 5}) async {
  // Fixed-duration pumps let async fixture calls and page animations complete
  // without waiting on the detail screens' intentionally indeterminate spinners.
  for (var i = 0; i < count; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Widget largeTextApp(Widget child) => MaterialApp(
  theme: ThemeData(useMaterial3: true),
  builder:
      (context, content) => MediaQuery(
        data: MediaQuery.of(
          context,
        ).copyWith(textScaler: const TextScaler.linear(1.3)),
        child: content!,
      ),
  home: child,
);

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('Bili tablet wide and narrow layouts fit enlarged text', (
    tester,
  ) async {
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPadding);
    final bridge = TabletBiliBridge();

    setViewSize(tester, 1200, 900);
    await tester.pumpWidget(
      largeTextApp(
        BiliDetailScreen(
          bridge: bridge,
          entry: const {'id': 'BV1abcde1234', 'title': '搜索标题'},
          tablet: true,
          nativePlayer: false,
        ),
      ),
    );
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('bili-tablet-two-pane')), findsOneWidget);
    expect(find.text('平板测试 UP 主'), findsOneWidget);
    expect(tester.takeException(), isNull);

    setViewSize(tester, 820, 1180);
    await pumpFrames(tester, count: 2);
    expect(find.byKey(const ValueKey('bili-tablet-stacked')), findsOneWidget);
    expect(tester.takeException(), isNull);

    setViewSize(tester, 1067, 1600);
    await pumpFrames(tester, count: 2);
    expect(find.byKey(const ValueKey('bili-tablet-stacked')), findsOneWidget);
    expect(find.byKey(const ValueKey('bili-tablet-two-pane')), findsNothing);
    expect(tester.takeException(), isNull);

    setViewSize(tester, 1067, 1100);
    tester.view.padding = const FakeViewPadding(top: 64);
    await pumpFrames(tester, count: 2);
    expect(find.byKey(const ValueKey('bili-tablet-stacked')), findsOneWidget);
    expect(find.byKey(const ValueKey('bili-tablet-two-pane')), findsNothing);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets(
    'Bili tablet comments load only after selecting the sidebar tab',
    (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      setViewSize(tester, 1200, 900);
      final bridge = TabletBiliBridge();

      await tester.pumpWidget(
        MaterialApp(
          theme: ThemeData(useMaterial3: true),
          home: BiliDetailScreen(
            bridge: bridge,
            entry: const {'id': 'BV1abcde1234', 'title': '搜索标题'},
            tablet: true,
            nativePlayer: false,
          ),
        ),
      );
      await pumpFrames(tester);
      expect(
        find.byKey(const ValueKey('bili-tablet-two-pane')),
        findsOneWidget,
      );
      expect(bridge.calls.where((call) => call == 'comments'), isEmpty);

      await tester.tap(find.text('评论 1192').hitTestable());
      await pumpFrames(tester);
      expect(find.text('平板侧栏按需加载的评论'), findsOneWidget);
      expect(bridge.calls.where((call) => call == 'comments').length, 1);
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );

  testWidgets(
    'Bili related sidebar restores its offset after opening and returning',
    (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      setViewSize(tester, 1200, 900);
      final bridge = TabletBiliBridge();

      await tester.pumpWidget(
        MaterialApp(
          theme: ThemeData(useMaterial3: true),
          home: BiliDetailScreen(
            bridge: bridge,
            entry: const {'id': 'BV1abcde1234', 'title': '搜索标题'},
            tablet: true,
            nativePlayer: false,
          ),
        ),
      );
      await pumpFrames(tester);

      final recommendations = find.byKey(
        const PageStorageKey('recommendations:BV1abcde1234'),
      );
      final controller =
          tester.widget<CustomScrollView>(recommendations).controller!;
      expect(controller.position.maxScrollExtent, greaterThan(300));
      controller.jumpTo(500);
      await tester.pump();
      final savedOffset = controller.offset;

      await tester.tap(find.textContaining('平板推荐片').hitTestable().first);
      await pumpFrames(tester);
      expect(bridge.calls.where((call) => call == 'detail').length, 2);
      await tester.tap(find.byTooltip('返回').first);
      await pumpFrames(tester);

      expect(bridge.calls.where((call) => call == 'detail').length, 3);
      expect(controller.offset, closeTo(savedOffset, 1));
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );

  testWidgets(
    'Zhihu tablet reader keeps body scroll across landscape and portrait',
    (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      setViewSize(tester, 1200, 800);
      final bridge = TabletReadingBridge(zhihuFixture());

      await tester.pumpWidget(
        MaterialApp(
          theme: ThemeData(useMaterial3: true),
          home: ReadingDetailScreen(
            bridge: bridge,
            entry: const {'platform': 'ZHIHU', 'title': '搜索摘要'},
            tablet: true,
          ),
        ),
      );
      await pumpFrames(tester);
      expect(
        find.byKey(const ValueKey('zhihu-tablet-reading')),
        findsOneWidget,
      );
      expect(find.text('用于验证侧栏布局的作者说明文字。'), findsOneWidget);
      expect(find.text('知乎平板长文的完整标题'), findsOneWidget);
      expect(find.text('知乎长文第 0 段。正文用于检查宽屏和竖屏切换时的滚动位置。'), findsOneWidget);
      final authorRect = tester.getRect(find.text('知乎平板作者'));
      final titleRect = tester.getRect(find.text('知乎平板长文的完整标题'));
      expect(
        (authorRect.center.dx - titleRect.center.dx).abs(),
        greaterThan(100),
      );
      expect(bridge.calls.where((call) => call == 'detail').length, 1);

      final scroll =
          tester
              .widget<CustomScrollView>(find.byType(CustomScrollView).first)
              .controller!;
      scroll.jumpTo(560);
      await tester.pump();
      final savedOffset = scroll.offset;

      setViewSize(tester, 1067, 1600);
      await pumpFrames(tester, count: 2);
      expect(find.byKey(const ValueKey('zhihu-tablet-reading')), findsNothing);
      expect(find.byType(CustomScrollView), findsOneWidget);
      expect(scroll.offset, closeTo(savedOffset, 1));

      setViewSize(tester, 1067, 1100);
      await pumpFrames(tester, count: 2);
      expect(find.byKey(const ValueKey('zhihu-tablet-reading')), findsNothing);
      expect(find.byType(CustomScrollView), findsOneWidget);
      expect(scroll.offset, closeTo(savedOffset, 1));

      setViewSize(tester, 800, 1200);
      await pumpFrames(tester, count: 2);
      expect(find.byType(CustomScrollView), findsOneWidget);
      expect(find.byKey(const ValueKey('zhihu-tablet-reading')), findsNothing);
      expect(scroll.offset, closeTo(savedOffset, 1));

      setViewSize(tester, 1200, 800);
      await pumpFrames(tester, count: 2);
      expect(
        find.byKey(const ValueKey('zhihu-tablet-reading')),
        findsOneWidget,
      );
      expect(scroll.offset, closeTo(savedOffset, 1));
      expect(bridge.calls.where((call) => call == 'detail').length, 1);
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );

  testWidgets(
    'XHS tablet places gallery beside text and preserves page through resize',
    (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      setViewSize(tester, 1200, 900);
      final bridge = TabletReadingBridge(xhsFixture());

      await tester.pumpWidget(
        MaterialApp(
          theme: ThemeData(useMaterial3: true),
          home: ReadingDetailScreen(
            bridge: bridge,
            entry: const {'platform': 'XHS', 'title': '搜索摘要'},
            tablet: true,
          ),
        ),
      );
      await pumpFrames(tester);

      final gallery = find.byType(ReaderGallery);
      expect(gallery, findsOneWidget);
      expect(find.byKey(const ValueKey('xhs-tablet-two-pane')), findsOneWidget);
      expect(find.text('图集右侧正文内容。'), findsOneWidget);
      expect(find.byTooltip('下一张'), findsOneWidget);
      expect(
        tester.getRect(gallery).center.dx,
        lessThan(tester.getRect(find.text('左右分栏小红书笔记标题')).center.dx),
      );

      await tester.tap(find.byTooltip('下一张'));
      await pumpFrames(tester);
      expect(find.text('2 / 3'), findsOneWidget);

      setViewSize(tester, 1067, 1600);
      await pumpFrames(tester, count: 2);
      expect(find.byKey(const ValueKey('xhs-tablet-two-pane')), findsNothing);
      expect(find.byType(CustomScrollView), findsOneWidget);
      expect(find.text('2 / 3'), findsOneWidget);
      expect(
        tester.getRect(find.byType(ReaderGallery)).bottom,
        lessThan(tester.getRect(find.text('左右分栏小红书笔记标题')).top),
      );

      setViewSize(tester, 1067, 1100);
      await pumpFrames(tester, count: 2);
      expect(find.byKey(const ValueKey('xhs-tablet-two-pane')), findsNothing);
      expect(find.byType(CustomScrollView), findsOneWidget);
      expect(find.text('2 / 3'), findsOneWidget);
      expect(
        tester.getRect(find.byType(ReaderGallery)).bottom,
        lessThan(tester.getRect(find.text('左右分栏小红书笔记标题')).top),
      );

      setViewSize(tester, 800, 1200);
      await pumpFrames(tester, count: 2);
      expect(find.text('2 / 3'), findsOneWidget);
      setViewSize(tester, 1200, 900);
      await pumpFrames(tester, count: 2);

      expect(find.byType(ReaderGallery), findsOneWidget);
      expect(find.text('2 / 3'), findsOneWidget);
      expect(
        tester.getRect(find.byType(ReaderGallery)).center.dx,
        lessThan(tester.getRect(find.text('左右分栏小红书笔记标题')).center.dx),
      );
      expect(bridge.calls.where((call) => call == 'detail').length, 1);
      // Image requests are expected to fail in the widget test; ReaderImage's
      // errorBuilder supplies the placeholder while these assertions check layout.
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );
}
