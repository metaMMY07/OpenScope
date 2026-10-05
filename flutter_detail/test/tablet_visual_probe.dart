// Opt-in visual probe. This file is intentionally not named *_test.dart, so
// ordinary `flutter test` runs the interaction suite without exporting images.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openscope_detail/reading_detail.dart';

class _FixtureReadingBridge extends ReadingBridge {
  @override
  Future<Object?> call(String method, [Map<String, Object?>? arguments]) async {
    if (method == 'detail') {
      return {
        'platform': 'XHS',
        'title': '左右分栏小红书笔记标题',
        'author': '小红书平板作者',
        'authorDescription': '明确使用本地 mock fixture 的测试作者简介。',
        'publishedAt': 1720000000,
        'stats': {'likes': 120, 'favorites': 35},
        'library': {'favorite': false, 'later': false},
        'images': [
          {'url': 'https://sns-webpic-qc.xhscdn.com/mock-photo-1'},
          {'url': 'https://sns-webpic-qc.xhscdn.com/mock-photo-2'},
          {'url': 'https://sns-webpic-qc.xhscdn.com/mock-photo-3'},
        ],
        'blocks': [
          {'type': 'paragraph', 'text': '图集右侧正文内容。'},
        ],
      };
    }
    if (method == 'library') return {'favorite': false, 'later': false};
    return true;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('EXPORT fixture visual screenshot - XHS tablet two-pane', (
    tester,
  ) async {
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    tester.view.physicalSize = const Size(1200, 800);
    tester.view.devicePixelRatio = 1;

    final textFont = FontLoader('TabletFixtureChinese')..addFont(
      Future.value(
        ByteData.sublistView(
          File(r'C:\Windows\Fonts\msyh.ttc').readAsBytesSync(),
        ),
      ),
    );
    final iconFont = FontLoader('MaterialIcons')..addFont(
      Future.value(
        ByteData.sublistView(
          File(
            r'D:\CodexToolchains\flutter-3.29.3\flutter\bin\cache\artifacts\material_fonts\MaterialIcons-Regular.otf',
          ).readAsBytesSync(),
        ),
      ),
    );
    await textFont.load();
    await iconFont.load();

    final boundaryKey = GlobalKey();
    await tester.pumpWidget(
      MaterialApp(
        debugShowCheckedModeBanner: false,
        theme: ThemeData(
          useMaterial3: true,
          fontFamily: 'TabletFixtureChinese',
        ),
        home: RepaintBoundary(
          key: boundaryKey,
          child: ReadingDetailScreen(
            bridge: _FixtureReadingBridge(),
            entry: const {'platform': 'XHS', 'title': '搜索摘要'},
            tablet: true,
          ),
        ),
      ),
    );
    for (var i = 0; i < 5; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
    expect(find.byKey(const ValueKey('xhs-tablet-two-pane')), findsOneWidget);

    final boundary =
        boundaryKey.currentContext!.findRenderObject()!
            as RenderRepaintBoundary;
    final pngBytes = await tester.runAsync(() async {
      final image = await boundary.toImage(pixelRatio: 1);
      try {
        final png = await image.toByteData(format: ui.ImageByteFormat.png);
        return png?.buffer.asUint8List();
      } finally {
        image.dispose();
      }
    });
    expect(pngBytes, isNotNull);
    final output = File(
      r'D:\OpenScope\artifacts\openscope-053-xhs-tablet-fixture.png',
    );
    output.writeAsBytesSync(pngBytes!);
    expect(output.lengthSync(), greaterThan(0));
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  });
}
