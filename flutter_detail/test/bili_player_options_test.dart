import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openscope_detail/bili_player_options.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Future<void> pumpOptions(
    WidgetTester tester, {
    required String option,
    required ValueChanged<Object?> onResult,
    double speed = 1,
    int? quality,
    List<Map<String, dynamic>> qualities = const [],
    bool danmaku = false,
    double width = 320,
    double height = 620,
    double textScale = 1.3,
  }) async {
    tester.view.physicalSize = Size(width, height);
    tester.view.devicePixelRatio = 1;
    await tester.pumpWidget(
      MaterialApp(
        home: MediaQuery(
          data: MediaQueryData(
            size: Size(width, height),
            textScaler: TextScaler.linear(textScale),
          ),
          child: Builder(
            builder:
                (context) => Scaffold(
                  body: Center(
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        const Text('页面仍在'),
                        TextButton(
                          onPressed: () async {
                            onResult(
                              await chooseBiliPlayerOption(
                                context,
                                option: option,
                                speed: speed,
                                quality: quality,
                                qualities: qualities,
                                danmaku: danmaku,
                              ),
                            );
                          },
                          child: const Text('打开选项'),
                        ),
                      ],
                    ),
                  ),
                ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets('speed sheet scrolls at 320dp and returns 1.5 without overflow', (
    tester,
  ) async {
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    Object? result;
    await pumpOptions(
      tester,
      option: 'speed',
      onResult: (value) => result = value,
    );

    await tester.tap(find.text('打开选项'));
    await tester.pumpAndSettle();
    final sheetScroll = find.descendant(
      of: find.byType(BiliPlayerOptions),
      matching: find.byType(Scrollable),
    );
    expect(sheetScroll, findsOneWidget);
    expect(
      tester.state<ScrollableState>(sheetScroll).position.maxScrollExtent,
      greaterThan(0),
    );
    expect(tester.takeException(), isNull);

    final speed = find.text('1.5x');
    await tester.ensureVisible(speed);
    await tester.tap(speed);
    await tester.pumpAndSettle();

    expect(result, 1.5);
    expect(find.text('页面仍在'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('quality sheet shows only supplied choices and returns 32', (
    tester,
  ) async {
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    Object? result;
    await pumpOptions(
      tester,
      option: 'quality',
      quality: 64,
      qualities: const [
        {'id': 64, 'label': '高清 64'},
        {'id': 32, 'label': '标清 32'},
      ],
      onResult: (value) => result = value,
    );

    await tester.tap(find.text('打开选项'));
    await tester.pumpAndSettle();
    expect(find.text('高清 64'), findsOneWidget);
    expect(find.text('标清 32'), findsOneWidget);
    expect(find.text('1080P'), findsNothing);
    await tester.tap(find.text('标清 32'));
    await tester.pumpAndSettle();

    expect(result, 32);
    expect(find.text('页面仍在'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('danmaku switch returns true and send action returns send', (
    tester,
  ) async {
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final results = <Object?>[];
    await pumpOptions(tester, option: 'danmaku', onResult: results.add);

    await tester.tap(find.text('打开选项'));
    await tester.pumpAndSettle();
    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();
    expect(results, [true]);

    await tester.tap(find.text('打开选项'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('发送弹幕'));
    await tester.pumpAndSettle();
    expect(results, [true, 'send']);
    expect(find.text('页面仍在'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
