import 'dart:ui';
import 'package:flutter/material.dart';
import 'bili_detail.dart' as detail;
import 'reading_detail.dart';
import 'douyin_detail.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  if (PlatformDispatcher.instance.defaultRouteName == '/douyin') {
    PaintingBinding.instance.imageCache.maximumSizeBytes = 32 * 1024 * 1024;
    runApp(const DouyinDetailApp());
  } else if (PlatformDispatcher.instance.defaultRouteName == '/reading') {
    PaintingBinding.instance.imageCache.maximumSizeBytes = 32 * 1024 * 1024;
    runApp(const OpenScopeReadingApp());
  } else {
    detail.main();
  }
}
