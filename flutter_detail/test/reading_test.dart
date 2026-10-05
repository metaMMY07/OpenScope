import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openscope_detail/reading_detail.dart';
import 'package:openscope_detail/reading_models.dart';
import 'package:openscope_detail/detail_models.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  var calls = <String>[];
  var fixture = <String, Object?>{};
  var fail = false;
  setUp(() {
    calls = [];
    fail = false;
    fixture = {
      'platform': 'ZHIHU',
      'title': '一篇完整回答',
      'author': '作者',
      'publishedAt': 1720000000,
      'stats': {'likes': 12, 'comments': null},
      'library': {'favorite': false},
      'images': [],
      'blocks': List.generate(
        70,
        (i) => {'type': 'paragraph', 'text': '第$i段正文。这里包含完整内容，段落按需展示。'},
      ),
    };
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(ReadingBridge.channel, (call) async {
          calls.add(call.method);
          if (call.method == 'detail') {
            if (fail) {
              throw PlatformException(code: 'LOGIN_REQUIRED', message: '需要登录');
            }
            return fixture;
          }
          if (call.method == 'library') {
            return {'favorite': true, 'later': false};
          }
          return true;
        });
  });
  tearDown(
    () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(ReadingBridge.channel, null),
  );

  test(
    'Reader DTO keeps missing metrics and rejects foreign image sources',
    () {
      final detail = ReaderDetail({
        'platform': 'XHS',
        'stats': {'likes': 0, 'favorites': null},
        'images': [
          {'url': 'https://sns-webpic-qc.xhscdn.com/note'},
          {'url': 'https://evil.com/pixel'},
        ],
      });
      expect(detail.images, ['https://sns-webpic-qc.xhscdn.com/note']);
      expect(count(detail.stats['likes']), 0);
      expect(count(detail.stats['favorites']), null);
      expect(readingImageUrl('https://pic1.zhimg.com/1', 'XHS'), null);
      expect(readingImageUrl('https://evil@pic1.zhimg.com/1', 'ZHIHU'), null);
    },
  );

  Future<void> open(
    WidgetTester tester, {
    double width = 320,
    bool dark = true,
  }) async {
    tester.view.physicalSize = Size(width, 800);
    tester.view.devicePixelRatio = 1;
    await tester.pumpWidget(
      MaterialApp(
        theme: ThemeData(useMaterial3: true, colorScheme: hostColors({}, dark)),
        home: MediaQuery(
          data: MediaQueryData(
            size: Size(width, 800),
            textScaler: const TextScaler.linear(1.3),
          ),
          child: ReadingDetailScreen(
            bridge: ReadingBridge(),
            entry: const {'platform': 'ZHIHU', 'title': '搜索摘要'},
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets(
    '320dp large-font reader lays out lazily and preserves scroll after popup',
    (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      await open(tester);
      expect(find.text('一篇完整回答'), findsOneWidget);
      expect(find.text('第69段正文。这里包含完整内容，段落按需展示。'), findsNothing);
      expect(find.text('评论 0'), findsNothing);
      expect(tester.takeException(), null);
      await tester.drag(find.byType(CustomScrollView), const Offset(0, -520));
      await tester.pumpAndSettle();
      final scrollable = tester.state<ScrollableState>(
        find.byType(Scrollable).first,
      );
      final before = scrollable.position.pixels;
      await tester.tap(find.byTooltip('更多'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('打开官方页'));
      await tester.pumpAndSettle();
      expect(calls, contains('official'));
      expect(scrollable.position.pixels, before);
      expect(tester.takeException(), null);
    },
  );

  testWidgets(
    'login failure offers recovery without displaying search summary as content',
    (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      fail = true;
      await open(tester, width: 412, dark: false);
      expect(find.text('需要登录'), findsOneWidget);
      expect(find.text('官方页登录'), findsOneWidget);
      expect(find.byType(ReaderBlock), findsNothing);
      await tester.tap(find.text('官方页登录'));
      await tester.pumpAndSettle();
      expect(calls, contains('official'));
      expect(tester.takeException(), null);
    },
  );

  testWidgets('local favorite changes only after host success', (tester) async {
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    fixture['blocks'] = [
      {'type': 'paragraph', 'text': '正文完整'},
    ];
    await open(tester, width: 412);
    await tester.drag(find.byType(CustomScrollView), const Offset(0, -500));
    await tester.pumpAndSettle();
    await tester.tap(find.text('收藏 · 本地'));
    await tester.pumpAndSettle();
    expect(calls, contains('library'));
    expect(find.text('已收藏 · 本地'), findsOneWidget);
    expect(tester.takeException(), null);
  });

  testWidgets(
    'XHS gallery fits a narrow phone and keeps its page after closing the viewer',
    (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      fixture['platform'] = 'XHS';
      fixture['images'] = List.generate(
        3,
        (i) => {'url': 'https://sns-webpic-qc.xhscdn.com/photo$i'},
      );
      fixture['title'] = '一篇带多张照片的完整笔记，标题在手机上自然换行';
      fixture['blocks'] = [
        {'type': 'paragraph', 'text': '真实正文的展示位置。'},
      ];
      await open(tester);
      expect(find.byType(ReaderGallery), findsOneWidget);
      expect(find.text('1 / 3'), findsOneWidget);
      await tester.drag(find.byType(ReaderGallery), const Offset(-270, 0));
      await tester.pumpAndSettle();
      expect(find.text('2 / 3'), findsOneWidget);
      await tester.tapAt(tester.getCenter(find.byType(ReaderGallery)));
      await tester.pumpAndSettle();
      expect(find.byType(ReadingImageViewer), findsOneWidget);
      await tester.pageBack();
      await tester.pumpAndSettle();
      expect(find.text('2 / 3'), findsOneWidget);
      expect(tester.takeException(), null);
    },
  );

  testWidgets(
    'photo viewer animates double-tap zoom and saves the current photo',
    (tester) async {
      tester.view.physicalSize = const Size(320, 800);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      await tester.pumpWidget(
        MaterialApp(
          theme: ThemeData(
            useMaterial3: true,
            colorScheme: hostColors({}, true),
          ),
          home: ReadingImageViewer(
            images: const [
              'https://sns-webpic-qc.xhscdn.com/a',
              'https://sns-webpic-qc.xhscdn.com/b',
            ],
            index: 0,
            bridge: ReadingBridge(),
          ),
        ),
      );
      await tester.pumpAndSettle();
      final viewer = find.byType(InteractiveViewer).first;
      final transform =
          tester.widget<InteractiveViewer>(viewer).transformationController!;
      final center = tester.getCenter(viewer);
      await tester.tapAt(center);
      await tester.pump(const Duration(milliseconds: 60));
      await tester.tapAt(center);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 60));
      expect(transform.value.getMaxScaleOnAxis(), greaterThan(1));
      expect(transform.value.getMaxScaleOnAxis(), lessThan(2));
      await tester.pumpAndSettle();
      expect(transform.value.getMaxScaleOnAxis(), closeTo(2, .01));
      await tester.tapAt(center);
      await tester.pump(const Duration(milliseconds: 60));
      await tester.tapAt(center);
      await tester.pumpAndSettle();
      expect(transform.value.getMaxScaleOnAxis(), closeTo(1, .01));
      await tester.drag(find.byType(PageView), const Offset(-270, 0));
      await tester.pumpAndSettle();
      expect(find.text('2 / 2'), findsOneWidget);
      await tester.tap(find.byTooltip('保存图片'));
      await tester.pumpAndSettle();
      expect(calls.where((method) => method == 'saveImage').length, 1);
      expect(find.text('已保存到相册'), findsOneWidget);
      expect(tester.takeException(), null);
    },
  );
}
