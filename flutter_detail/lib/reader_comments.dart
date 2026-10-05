import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'detail_models.dart';
import 'reading_models.dart';

typedef CommentCall = Future<Object?> Function(String, [Map<String, Object?>?]);

/// Mounted lazily at the article end. Network failures never replace the body.
class ReaderCommentsSection extends StatefulWidget {
  const ReaderCommentsSection({
    super.key,
    required this.call,
    required this.onOfficial,
    this.total,
  });
  final CommentCall call;
  final VoidCallback onOfficial;
  final int? total;
  @override
  State<ReaderCommentsSection> createState() => _ReaderCommentsSectionState();
}

class _ReaderCommentsSectionState extends State<ReaderCommentsSection> {
  final items = <Map<String, dynamic>>[];
  bool loading = false, more = false;
  String cursor = '', error = '';
  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  Future<void> _load() async {
    if (loading) return;
    setState(() {
      loading = true;
      error = '';
    });
    try {
      final page = objectMap(await widget.call('comments', {'cursor': cursor}));
      if (!mounted) return;
      setState(() {
        final known = items.map((i) => text(i['id'])).toSet();
        items.addAll(
          objectList(
            page['items'],
          ).where((i) => text(i['id']).isNotEmpty && known.add(text(i['id']))),
        );
        cursor = text(page['cursor']);
        more = page['hasMore'] == true && cursor.isNotEmpty;
      });
    } on PlatformException catch (e) {
      if (mounted) setState(() => error = e.message ?? '评论暂时无法加载');
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      const Divider(height: 32),
      Text(
        widget.total == null ? '评论' : '评论 ${compactCount(widget.total)}',
        style: Theme.of(context).textTheme.titleLarge,
      ),
      const SizedBox(height: 16),
      for (final item in items)
        ReaderCommentCard(
          key: ValueKey(item['id']),
          item: item,
          call: widget.call,
          onOfficial: widget.onOfficial,
        ),
      if (loading)
        const Padding(
          padding: EdgeInsets.all(20),
          child: Center(child: CircularProgressIndicator(strokeWidth: 2)),
        ),
      if (error.isNotEmpty) ...[
        Text(error, style: Theme.of(context).textTheme.bodyMedium),
        Wrap(
          spacing: 12,
          children: [
            TextButton(onPressed: _load, child: const Text('重试评论')),
            TextButton(
              onPressed: widget.onOfficial,
              child: const Text('到官方页查看评论'),
            ),
          ],
        ),
      ] else if (!loading && items.isEmpty)
        const Padding(
          padding: EdgeInsets.symmetric(vertical: 16),
          child: Text('暂无可显示的评论'),
        ),
      if (!loading && more)
        TextButton(
          onPressed: items.length < 200 ? _load : widget.onOfficial,
          child: Text(items.length < 200 ? '更多评论' : '到官方页继续查看'),
        ),
      TextButton.icon(
        onPressed: widget.onOfficial,
        icon: const Icon(Icons.open_in_new_rounded, size: 18),
        label: const Text('在知乎评论'),
      ),
    ],
  );
}

class ReaderCommentCard extends StatefulWidget {
  const ReaderCommentCard({
    super.key,
    required this.item,
    required this.call,
    required this.onOfficial,
  });
  final Map<String, dynamic> item;
  final CommentCall call;
  final VoidCallback onOfficial;
  @override
  State<ReaderCommentCard> createState() => _ReaderCommentCardState();
}

class _ReaderCommentCardState extends State<ReaderCommentCard> {
  final replies = <Map<String, dynamic>>[];
  String cursor = '', error = '';
  bool expanded = false, loading = false, more = false, loaded = false;
  Future<void> _load() async {
    if (loading) return;
    setState(() {
      expanded = true;
      loading = true;
      error = '';
    });
    try {
      final page = objectMap(
        await widget.call('comments', {
          'parentId': text(widget.item['id']),
          'cursor': cursor,
        }),
      );
      if (!mounted) return;
      setState(() {
        final known = replies.map((i) => text(i['id'])).toSet();
        replies.addAll(
          objectList(
            page['items'],
          ).where((i) => text(i['id']).isNotEmpty && known.add(text(i['id']))),
        );
        cursor = text(page['cursor']);
        more = page['hasMore'] == true && cursor.isNotEmpty;
        loaded = true;
      });
    } on PlatformException catch (e) {
      if (mounted) setState(() => error = e.message ?? '回复暂时无法加载');
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 20),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        CommentBody(item: widget.item),
        if ((count(widget.item['replyCount']) ?? 0) > 0)
          TextButton(
            onPressed:
                loading
                    ? null
                    : () {
                      if (!loaded) {
                        unawaited(_load());
                      } else {
                        setState(() => expanded = !expanded);
                      }
                    },
            child: Text(
              expanded
                  ? '收起回复'
                  : '查看 ${compactCount(count(widget.item['replyCount']))} 条回复',
            ),
          ),
        if (expanded)
          Container(
            margin: const EdgeInsets.only(left: 20, top: 4),
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(
              color: Theme.of(context).colorScheme.surfaceContainerLow,
              borderRadius: BorderRadius.circular(20),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                for (final item in replies)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 16),
                    child: CommentBody(item: item),
                  ),
                if (loading) const LinearProgressIndicator(minHeight: 2),
                if (!loading && loaded && replies.isEmpty)
                  const Text('暂无可显示的回复'),
                if (error.isNotEmpty) ...[
                  Text(error),
                  TextButton(onPressed: _load, child: const Text('重试回复')),
                ],
                if (!loading && more)
                  TextButton(
                    onPressed: replies.length < 100 ? _load : widget.onOfficial,
                    child: const Text('更多回复'),
                  ),
              ],
            ),
          ),
      ],
    ),
  );
}

class CommentBody extends StatelessWidget {
  const CommentBody({super.key, required this.item});
  final Map<String, dynamic> item;
  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final avatar = readingImageUrl(item['avatar'], 'ZHIHU');
    final date = count(item['publishedAt']);
    final likes = count(item['likes']);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            CircleAvatar(
              radius: 16,
              backgroundColor: colors.surfaceContainerHigh,
              child:
                  avatar == null
                      ? Icon(
                        Icons.person_outline_rounded,
                        color: colors.onSurfaceVariant,
                        size: 20,
                      )
                      : ClipOval(
                        child: Image.network(
                          avatar,
                          width: 32,
                          height: 32,
                          fit: BoxFit.cover,
                          cacheWidth: 96,
                          errorBuilder:
                              (_, error, stack) => const Icon(
                                Icons.person_outline_rounded,
                                size: 20,
                              ),
                        ),
                      ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: Text(
                text(item['author']).isEmpty ? '知乎用户' : text(item['author']),
                style: Theme.of(context).textTheme.labelLarge,
              ),
            ),
            if (date != null)
              Text(
                dateLabel(date),
                style: Theme.of(context).textTheme.labelSmall?.copyWith(
                  color: colors.onSurfaceVariant,
                ),
              ),
          ],
        ),
        const SizedBox(height: 10),
        if (text(item['replyTo']).isNotEmpty)
          Text(
            '回复 ${text(item['replyTo'])}',
            style: Theme.of(
              context,
            ).textTheme.labelMedium?.copyWith(color: colors.onSurfaceVariant),
          ),
        SelectableText(
          text(item['content']),
          style: Theme.of(context).textTheme.bodyLarge?.copyWith(height: 1.5),
        ),
        if (likes != null)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Icon(
                  Icons.thumb_up_outlined,
                  size: 16,
                  color: colors.onSurfaceVariant,
                ),
                const SizedBox(width: 6),
                Text(
                  compactCount(likes),
                  style: Theme.of(context).textTheme.labelMedium?.copyWith(
                    color: colors.onSurfaceVariant,
                  ),
                ),
              ],
            ),
          ),
      ],
    );
  }
}
