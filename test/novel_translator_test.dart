import 'dart:convert';

import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:test/test.dart';
import 'package:yomitsu_novel_translator/yomitsu_novel_translator.dart';

void main() {
  test('GlossaryShield shields longest terms first and reinjects cleanly', () {
    const entries = [
      GlossaryEntry(source: '元婴', target: 'Nascent Soul'),
      GlossaryEntry(source: '元婴期', target: 'Nascent Soul Stage'),
    ];
    const src = '林铭突破到了元婴期，凝结元婴！';
    final app = GlossaryShield.filterApplicable(entries, [src]);
    final prot = GlossaryShield.protect(src, app);
    expect(prot.text.contains('元婴期'), isFalse);
    expect(prot.text.contains('元婴'), isFalse);
    final restored = GlossaryShield.reinject(prot.text, prot.placeholders);
    expect(restored, '林铭突破到了Nascent Soul Stage，凝结Nascent Soul！');
  });

  test('NovelTranslatorEngine preserves HTML tags and applies glossary', () async {
    final mock = MockClient((req) async {
      final q = req.url.queryParameters['q'] ?? '';
      return http.Response(
        jsonEncode([
          [
            ['Translated: $q', q, null, null, 1],
          ],
        ]),
        200,
        headers: {'content-type': 'application/json; charset=utf-8'},
      );
    });
    final engine = NovelTranslatorEngine(client: mock);
    final out = await engine.translateText(
      '<em>林铭</em> stepped forward.',
      glossary: const [GlossaryEntry(source: '林铭', target: 'Lin Ming')],
    );
    expect(out, contains('<em>'));
    expect(out, contains('</em>'));
    expect(out, contains('Lin Ming'));
  });
}
