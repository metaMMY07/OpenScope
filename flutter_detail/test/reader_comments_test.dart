import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:openscope_detail/reader_comments.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Future<void> pumpComments(
    WidgetTester tester,
    CommentCall call, {
    int? total,
    double width = 400,
    double textScale = 1,
  }) async {
    tester.view.physicalSize = Size(width, 900);
    tester.view.devicePixelRatio = 1;
    await tester.pumpWidget(
      MaterialApp(
        home: MediaQuery(
          data: MediaQueryData(
            size: Size(width, 900),
            textScaler: TextScaler.linear(textScale),
          ),
          child: Scaffold(
            body: SingleChildScrollView(
              padding: const EdgeInsets.all(16),
              child: ReaderCommentsSection(
                call: call,
                onOfficial: () {},
                total: total,
              ),
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets('root pages pass cursors and deduplicate repeated comments', (
    tester,
  ) async {
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final calls = <({String method, Map<String, Object?>? args})>[];
    Future<Object?> call(String method, [Map<String, Object?>? args]) async {
      calls.add((method: method, args: args));
      if (args?['cursor'] == 'page-2') {
        return {
          'items': [_comment('9', 'comment 9'), _comment('10', 'comment 10')],
          'cursor': '',
          'hasMore': false,
        };
      }
      return {
        'items': List.generate(10, (i) => _comment('$i', 'comment $i')),
        'cursor': 'page-2',
        'hasMore': true,
      };
    }

    await pumpComments(tester, call);
    expect(calls.single.args?['cursor'], '');
    expect(find.text('comment 9'), findsOneWidget);
    final more = find.text('更多评论');
    await tester.ensureVisible(more);
    await tester.tap(more);
    await tester.pumpAndSettle();

    expect(calls.last.args?['cursor'], 'page-2');
    expect(find.text('comment 9'), findsOneWidget);
    expect(find.text('comment 10'), findsOneWidget);
    expect(find.text('更多评论'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('child reply pages carry parent ID and their own cursor', (
    tester,
  ) async {
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final calls = <({String method, Map<String, Object?>? args})>[];
    Future<Object?> call(String method, [Map<String, Object?>? args]) async {
      calls.add((method: method, args: args));
      if (args?['parentId'] == 'root-1') {
        if (args?['cursor'] == 'reply-next') {
          return {
            'items': [
              _comment('reply-1', 'first reply'),
              _comment('reply-2', 'second reply'),
            ],
            'cursor': '',
            'hasMore': false,
          };
        }
        return {
          'items': [_comment('reply-1', 'first reply')],
          'cursor': 'reply-next',
          'hasMore': true,
        };
      }
      if (args?['cursor'] == 'root-next') {
        return {
          'items': [_comment('root-1', 'root comment', replyCount: 2)],
          'cursor': '',
          'hasMore': false,
        };
      }
      return {
        'items': [_comment('root-1', 'root comment', replyCount: 2)],
        'cursor': 'root-next',
        'hasMore': true,
      };
    }

    await pumpComments(tester, call);
    final moreComments = find.text('更多评论');
    await tester.ensureVisible(moreComments);
    await tester.tap(moreComments);
    await tester.pumpAndSettle();
    expect(calls[1].args?['cursor'], 'root-next');

    final showReplies = find.text('查看 2 条回复');
    await tester.ensureVisible(showReplies);
    await tester.tap(showReplies);
    await tester.pumpAndSettle();
    expect(calls[2].args, {'parentId': 'root-1', 'cursor': ''});

    final moreReplies = find.text('更多回复');
    await tester.ensureVisible(moreReplies);
    await tester.tap(moreReplies);
    await tester.pumpAndSettle();
    expect(calls[3].args, {'parentId': 'root-1', 'cursor': 'reply-next'});
    expect(find.text('first reply'), findsOneWidget);
    expect(find.text('second reply'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('a failed next page keeps loaded comments and can be retried', (
    tester,
  ) async {
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    var calls = 0;
    Future<Object?> call(String method, [Map<String, Object?>? args]) async {
      calls++;
      if (calls == 2) {
        throw PlatformException(code: 'NETWORK', message: '网络暂时不可用');
      }
      if (calls >= 3) {
        return {
          'items': [_comment('new', 'retried comment')],
          'cursor': '',
          'hasMore': false,
        };
      }
      return {
        'items': [_comment('kept', 'already loaded comment')],
        'cursor': 'retry-cursor',
        'hasMore': true,
      };
    }

    await pumpComments(tester, call);
    final more = find.text('更多评论');
    await tester.ensureVisible(more);
    await tester.tap(more);
    await tester.pumpAndSettle();
    expect(find.text('already loaded comment'), findsOneWidget);
    expect(find.text('网络暂时不可用'), findsOneWidget);

    final retry = find.text('重试评论');
    await tester.ensureVisible(retry);
    await tester.tap(retry);
    await tester.pumpAndSettle();
    expect(calls, 3);
    expect(find.text('already loaded comment'), findsOneWidget);
    expect(find.text('retried comment'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'unknown counts stay absent and long comments fit 320dp at large text',
    (tester) async {
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      Future<Object?> call(String method, [Map<String, Object?>? args]) async =>
          {
            'items': [
              {
                'id': 'unknown-counts',
                'author': '这是一段很长的评论作者名称，用于检查放大字号时是否会挤出屏幕',
                'content':
                    List.filled(
                      5,
                      '这条评论没有点赞数、回复数或发布时间。 这是一段需要在窄屏幕上自然换行的内容。',
                    ).join(),
              },
            ],
            'cursor': '',
            'hasMore': false,
          };

      await pumpComments(tester, call, width: 320, textScale: 2);
      expect(find.text('评论'), findsOneWidget);
      expect(find.text('评论 0'), findsNothing);
      expect(find.textContaining('0'), findsNothing);
      expect(find.text('这是一段很长的评论作者名称，用于检查放大字号时是否会挤出屏幕'), findsOneWidget);
      expect(find.text('查看 0 条回复'), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );
}

Map<String, Object?> _comment(String id, String content, {int? replyCount}) => {
  'id': id,
  'author': '测试作者',
  'content': content,
  if (replyCount != null) 'replyCount': replyCount,
};
