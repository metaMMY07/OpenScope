import 'package:flutter/material.dart';
import 'detail_models.dart';

Future<Object?> chooseBiliPlayerOption(
  BuildContext context, {
  required String option,
  required double speed,
  required int? quality,
  required List<Map<String, dynamic>> qualities,
  required bool danmaku,
}) => showModalBottomSheet<Object>(
  context: context,
  showDragHandle: true,
  useSafeArea: true,
  constraints: const BoxConstraints(maxWidth: 560),
  builder:
      (context) => BiliPlayerOptions(
        option: option,
        speed: speed,
        quality: quality,
        qualities: qualities,
        danmaku: danmaku,
      ),
);

class BiliPlayerOptions extends StatelessWidget {
  const BiliPlayerOptions({
    super.key,
    required this.option,
    required this.speed,
    required this.quality,
    required this.qualities,
    required this.danmaku,
  });
  final String option;
  final double speed;
  final int? quality;
  final List<Map<String, dynamic>> qualities;
  final bool danmaku;
  @override
  Widget build(BuildContext context) => SingleChildScrollView(
    padding: const EdgeInsets.fromLTRB(20, 0, 20, 24),
    child: Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(switch (option) {
          'speed' => '播放速度',
          'quality' => '画质',
          _ => '弹幕',
        }, style: Theme.of(context).textTheme.titleLarge),
        const SizedBox(height: 12),
        if (option == 'speed')
          for (final value in [.5, .75, 1.0, 1.25, 1.5, 2.0])
            ListTile(
              title: Text('${value}x'),
              leading: Icon(
                value == speed
                    ? Icons.radio_button_checked_rounded
                    : Icons.radio_button_unchecked_rounded,
              ),
              onTap: () => Navigator.pop(context, value),
            ),
        if (option == 'quality') ...[
          if (qualities.isEmpty)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 20),
              child: Text('当前播放源暂未提供可切换的画质'),
            ),
          for (final item in qualities)
            ListTile(
              title: Text(
                text(item['label']).isNotEmpty
                    ? text(item['label'])
                    : '画质 ${item['id']}',
              ),
              leading: Icon(
                count(item['id']) == quality
                    ? Icons.radio_button_checked_rounded
                    : Icons.radio_button_unchecked_rounded,
              ),
              onTap: () => Navigator.pop(context, count(item['id'])),
            ),
          const Padding(
            padding: EdgeInsets.only(top: 12),
            child: Text('播放将保留当前位置。平台可能按账号权限调整实际画质。'),
          ),
        ],
        if (option == 'danmaku') ...[
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('显示弹幕'),
            value: danmaku,
            onChanged: (value) => Navigator.pop(context, value),
          ),
          TextButton.icon(
            onPressed: () => Navigator.pop(context, 'send'),
            icon: const Icon(Icons.edit_outlined),
            label: const Text('发送弹幕'),
          ),
        ],
      ],
    ),
  );
}
