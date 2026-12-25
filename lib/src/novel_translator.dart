import 'dart:convert';

import 'package:http/http.dart' as http;

import 'glossary.dart';

class TranslatedParagraph {
  const TranslatedParagraph({
    required this.original,
    required this.translated,
  });

  final String original;
  final String translated;
}

enum NovelTranslationLane {
  googleFree,
  gemini,
  openaiCompatible,
}

/// HTML-preserving novel translator with free keyless Google Translate default,
/// optional BYO-key Gemini/OpenAI-compatible LLM lane, and per-novel glossary shielding.
class NovelTranslatorEngine {
  NovelTranslatorEngine({
    http.Client? client,
    this.lane = NovelTranslationLane.googleFree,
    this.apiKey,
    this.llmEndpoint,
    this.llmModel,
  }) : _client = client ?? http.Client();

  final http.Client _client;
  final NovelTranslationLane lane;
  final String? apiKey;
  final String? llmEndpoint;
  final String? llmModel;

  static final RegExp _htmlTagRe = RegExp(r'<[^>]+>');

  /// Translates a single text string while protecting HTML tags and glossary terms.
  Future<String> translateText(
    String text, {
    String sourceLang = 'auto',
    String targetLang = 'en',
    Iterable<GlossaryEntry> glossary = const [],
  }) async {
    if (text.trim().isEmpty) return text;

    // Protect inline HTML tags as token markers so formatting survives MT.
    final tagMap = <String, String>{};
    var tagIdx = 0;
    final htmlProtected = text.replaceAllMapped(_htmlTagRe, (m) {
      final token = '[[TAG_${tagIdx++}]]';
      tagMap[token] = m.group(0)!;
      return token;
    });

    final applicable = GlossaryShield.filterApplicable(glossary, [htmlProtected]);
    final shielded = GlossaryShield.protect(htmlProtected, applicable);

    String rawTranslated;
    if (lane == NovelTranslationLane.googleFree ||
        (apiKey == null || apiKey!.trim().isEmpty)) {
      rawTranslated = await _translateGoogleFree(
        shielded.text,
        sourceLang: sourceLang,
        targetLang: targetLang,
      );
    } else if (lane == NovelTranslationLane.gemini) {
      rawTranslated = await _translateGemini(
        shielded.text,
        targetLang: targetLang,
        glossary: applicable,
      );
    } else {
      rawTranslated = await _translateOpenAiCompat(
        shielded.text,
        targetLang: targetLang,
        glossary: applicable,
      );
    }

    var restored = GlossaryShield.reinject(rawTranslated, shielded.placeholders);
    tagMap.forEach((token, tag) {
      restored = restored.replaceAll(token, tag);
    });
    return restored;
  }

  /// Translates a batch of paragraphs cleanly into bilingual pairs.
  Future<List<TranslatedParagraph>> translateParagraphs(
    List<String> paragraphs, {
    String sourceLang = 'auto',
    String targetLang = 'en',
    Iterable<GlossaryEntry> glossary = const [],
    void Function(int done, int total)? onProgress,
  }) async {
    final results = <TranslatedParagraph>[];
    for (var i = 0; i < paragraphs.length; i++) {
      final p = paragraphs[i];
      final tr = await translateText(
        p,
        sourceLang: sourceLang,
        targetLang: targetLang,
        glossary: glossary,
      );
      results.add(TranslatedParagraph(original: p, translated: tr));
      onProgress?.call(i + 1, paragraphs.length);
    }
    return results;
  }

  Future<String> _translateGoogleFree(
    String text, {
    required String sourceLang,
    required String targetLang,
  }) async {
    try {
      final uri = Uri.https('translate.googleapis.com', '/translate_a/single', {
        'client': 'gtx',
        'sl': sourceLang,
        'tl': targetLang,
        'dt': 't',
        'q': text,
      });
      final resp = await _client
          .get(uri, headers: const {'User-Agent': 'YoMiTsu-NovelTranslator/1.0'})
          .timeout(const Duration(seconds: 10));
      if (resp.statusCode != 200) return text;
      final parsed = jsonDecode(utf8.decode(resp.bodyBytes));
      if (parsed is! List || parsed.isEmpty || parsed.first is! List) return text;
      final buf = StringBuffer();
      for (final seg in parsed.first as List) {
        if (seg is List && seg.isNotEmpty && seg.first != null) {
          buf.write(seg.first.toString());
        }
      }
      final out = buf.toString();
      return out.trim().isEmpty ? text : out;
    } catch (_) {
      return text;
    }
  }

  Future<String> _translateGemini(
    String text, {
    required String targetLang,
    required Map<String, String> glossary,
  }) async {
    final model = llmModel ?? 'gemini-2.5-flash';
    final uri = Uri.parse(
      'https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${apiKey!.trim()}',
    );
    final prompt =
        'Translate the following web novel paragraph into $targetLang. '
        'Preserve any [[TAG_N]] markers and placeholders exactly. '
        '${glossary.isNotEmpty ? 'Glossary: ${jsonEncode(glossary)}. ' : ''}'
        'Return only the translation:\n\n$text';
    try {
      final resp = await _client
          .post(
            uri,
            headers: const {'Content-Type': 'application/json'},
            body: jsonEncode({
              'contents': [
                {
                  'parts': [
                    {'text': prompt}
                  ],
                },
              ],
            }),
          )
          .timeout(const Duration(seconds: 20));
      if (resp.statusCode != 200) {
        return _translateGoogleFree(text, sourceLang: 'auto', targetLang: targetLang);
      }
      final j = jsonDecode(utf8.decode(resp.bodyBytes)) as Map<String, dynamic>;
      final cand = (j['candidates'] as List?)?.firstOrNull as Map<String, dynamic>?;
      final parts = (cand?['content'] as Map<String, dynamic>?)?['parts'] as List?;
      final out = (parts?.firstOrNull as Map<String, dynamic>?)?['text']?.toString();
      return (out == null || out.trim().isEmpty) ? text : out.trim();
    } catch (_) {
      return _translateGoogleFree(text, sourceLang: 'auto', targetLang: targetLang);
    }
  }

  Future<String> _translateOpenAiCompat(
    String text, {
    required String targetLang,
    required Map<String, String> glossary,
  }) async {
    final endpoint = (llmEndpoint ?? 'https://api.openai.com/v1/chat/completions').trim();
    final model = llmModel ?? 'gpt-4o-mini';
    try {
      final resp = await _client
          .post(
            Uri.parse(endpoint),
            headers: {
              'Content-Type': 'application/json',
              'Authorization': 'Bearer ${apiKey!.trim()}',
            },
            body: jsonEncode({
              'model': model,
              'messages': [
                {
                  'role': 'system',
                  'content':
                      'Translate web novel prose into $targetLang. Preserve [[TAG_N]] and PUA placeholders verbatim. '
                      '${glossary.isNotEmpty ? 'Glossary: ${jsonEncode(glossary)}' : ''}',
                },
                {'role': 'user', 'content': text},
              ],
            }),
          )
          .timeout(const Duration(seconds: 20));
      if (resp.statusCode != 200) {
        return _translateGoogleFree(text, sourceLang: 'auto', targetLang: targetLang);
      }
      final j = jsonDecode(utf8.decode(resp.bodyBytes)) as Map<String, dynamic>;
      final choice = (j['choices'] as List?)?.firstOrNull as Map<String, dynamic>?;
      final content = (choice?['message'] as Map<String, dynamic>?)?['content']?.toString();
      return (content == null || content.trim().isEmpty) ? text : content.trim();
    } catch (_) {
      return _translateGoogleFree(text, sourceLang: 'auto', targetLang: targetLang);
    }
  }
}
