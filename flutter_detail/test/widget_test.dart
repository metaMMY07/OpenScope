import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openscope_detail/bili_detail.dart';
import 'package:openscope_detail/detail_models.dart';

class FakeBridge extends DetailBridge {
  final calls = <String>[];
  bool favorite = false;
  @override
  Future<Object?> call(String method, [Map<String, Object?>? arguments]) async {
    calls.add(method);
    switch (method) {
      case 'detail':
        return {
          'bvid': 'BV1abcde1234',
          'aid': 123,
          'cid': 456,
          'title': '耳机猎奇：公牛插线板也做耳机？完整的真实标题展示',
          'description': '这是视频的完整简介。',
          'publishedAt': 1700000000,
          'author': {'name': '测试 UP 主'},
          'stats': {
            'views': 227000,
            'likes': 7782,
            'coins': 1397,
            'favorites': 2295,
            'comments': 1192,
          },
          'pages': [
            {'cid': 456, 'title': '第一集', 'duration': 123},
            {'cid': 457, 'title': '第二集', 'duration': 240},
          ],
        };
      case 'related':
        return [
          {
            'id': 'BV1abcde5678',
            'title': '相关推荐的视频标题',
            'author': '作者',
            'duration': 277,
            'views': 38000,
            'comments': 36,
          },
        ];
      case 'comments':
        return {
          'items': [
            {
              'id': 1,
              'author': '评论者',
              'message': '这是一条来自接口的评论',
              'likes': 18,
              'replies': 0,
            },
          ],
          'page': 1,
          'hasMore': false,
        };
      case 'library':
        favorite = !favorite;
        return {'favorite': favorite, 'later': false};
      default:
        return true;
    }
  }
}

class HistoryBridge extends FakeBridge {
  @override
  Future<Object?> call(String method, [Map<String, Object?>? arguments]) async {
    if (method == 'detail') {
      final data = objectMap(await super.call(method, arguments));
      data['bvid'] = arguments!['id'];
      return data;
    }
    if (method == 'related') {
      calls.add(method);
      await Future<void>.delayed(const Duration(milliseconds: 100));
      return List.generate(
        30,
        (index) => {
          'id': 'BV1abcde5678',
          'title': '推荐片 $index',
          'author': '作者',
        },
      );
    }
    return super.call(method, arguments);
  }
}

void main() {
  test('missing counts stay absent and theme keeps neutral dark text', () {
    final info = VideoDetail({
      'bvid': 'BV1abcde1234',
      'stats': {'likes': 0},
    });
    expect(info.stat('views'), isNull);
    expect(info.stat('likes'), 0);
    expect(hostColors({'primary': 0xffb7cc9f}, true).onSurface, Colors.white);
    expect(imageUrl('https://hdslb.com.evil.test/a.jpg'), isNull);
    expect(imageUrl('//i0.hdslb.com/a.jpg'), 'https://i0.hdslb.com/a.jpg');
    expect(imageUrl('http://i0.hdslb.com/a.jpg'), 'https://i0.hdslb.com/a.jpg');
    expect(imageUrl('http://i0.hdslb.com:8080/a.jpg'), isNull);
  });

  testWidgets('related-video back keeps the recommendation list and offset', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(412, 900);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final bridge = HistoryBridge();
    await tester.pumpWidget(
      MaterialApp(
        theme: ThemeData(useMaterial3: true),
        home: BiliDetailScreen(
          bridge: bridge,
          entry: const {'id': 'BV1abcde1234', 'title': '视频'},
          nativePlayer: false,
        ),
      ),
    );
    await tester.pumpAndSettle();
    final scroll =
        tester
            .widget<CustomScrollView>(find.byType(CustomScrollView).first)
            .controller!;
    scroll.jumpTo(1200);
    await tester.pumpAndSettle();
    final savedOffset = scroll.offset;
    await tester.tap(find.textContaining('推荐片').hitTestable().first);
    await tester.pumpAndSettle();
    expect(scroll.offset, 0);
    await tester.tap(find.byTooltip('返回'));
    await tester.pumpAndSettle();
    expect(scroll.offset, closeTo(savedOffset, 1));
    expect(bridge.calls.where((call) => call == 'related').length, 2);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  for (final width in [320.0, 412.0]) {
    testWidgets('phone layout fits $width dp with enlarged text', (
      tester,
    ) async {
      tester.view.physicalSize = Size(width, 900);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      final bridge = FakeBridge();
      await tester.pumpWidget(
        MaterialApp(
          theme: ThemeData(useMaterial3: true),
          builder:
              (context, child) => MediaQuery(
                data: MediaQuery.of(
                  context,
                ).copyWith(textScaler: TextScaler.linear(1.3)),
                child: child!,
              ),
          home: BiliDetailScreen(
            bridge: bridge,
            entry: const {'id': 'BV1abcde1234', 'title': '视频'},
            nativePlayer: false,
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      expect(find.text('测试 UP 主'), findsOneWidget);
      expect(find.text('B站收藏'), findsOneWidget);
      await tester.tap(find.text('评论 1192'));
      await tester.pumpAndSettle();
      expect(find.text('这是一条来自接口的评论'), findsOneWidget);
      expect(bridge.calls.where((call) => call == 'comments').length, 1);
      expect(tester.takeException(), isNull);
      await tester.tap(find.text('简介'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('本地'));
      await tester.pumpAndSettle();
      expect(bridge.favorite, isTrue);
      expect(bridge.calls, isNot(contains('official')));
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox.shrink());
    });
  }
}
