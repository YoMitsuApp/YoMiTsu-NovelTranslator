/// Glossary entry shielding character names, realms, and skills across chapters.
/// Mirrors the PUA single-codepoint substitution strategy from `lncrawl/translator`.
class GlossaryEntry {
  const GlossaryEntry({
    required this.source,
    required this.target,
    this.seriesId = 'global',
    this.note = '',
  });

  final String source;
  final String target;
  final String seriesId;
  final String note;

  Map<String, dynamic> toJson() => {
        'source': source,
        'target': target,
        'series_id': seriesId,
        'note': note,
      };

  factory GlossaryEntry.fromJson(Map<String, dynamic> json) => GlossaryEntry(
        source: (json['source'] ?? '').toString(),
        target: (json['target'] ?? '').toString(),
        seriesId: (json['series_id'] ?? 'global').toString(),
        note: (json['note'] ?? '').toString(),
      );
}

class ProtectedText {
  const ProtectedText(this.text, this.placeholders);
  final String text;
  final Map<String, String> placeholders;
}

/// Filters, protects (via BMP Private Use Area single codepoints), and reinjects
/// glossary terminology so machine translation engines preserve cultivation terms.
abstract final class GlossaryShield {
  static const int _puaStart = 0xE000;
  static const int _puaEnd = 0xF8FF;

  static Map<String, String> filterApplicable(
    Iterable<GlossaryEntry> entries,
    Iterable<String> sources,
  ) {
    final haystack = sources.join('\n');
    final map = <String, String>{};
    for (final e in entries) {
      if (e.source.isNotEmpty && haystack.contains(e.source)) {
        map[e.source] = e.target;
      }
    }
    return map;
  }

  static ProtectedText protect(String text, Map<String, String> glossary) {
    if (glossary.isEmpty || text.isEmpty) {
      return ProtectedText(text, const {});
    }
    var out = text;
    final mapping = <String, String>{};
    final sorted = glossary.entries.toList()
      ..sort((a, b) => b.key.length.compareTo(a.key.length));
    for (final kv in sorted) {
      if (kv.key.isEmpty || !out.contains(kv.key)) continue;
      final cp = _puaStart + mapping.length;
      if (cp > _puaEnd) break;
      final ph = String.fromCharCode(cp);
      out = out.replaceAll(kv.key, ph);
      mapping[ph] = kv.value;
    }
    return ProtectedText(out, mapping);
  }

  static String reinject(String text, Map<String, String> placeholders) {
    var out = text;
    placeholders.forEach((ph, target) {
      out = out.replaceAll(ph, target);
    });
    return out;
  }
}
