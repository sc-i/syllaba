package ru.stormcage.syllaba;

import java.text.Collator;
import java.util.*;
import java.util.regex.Pattern;

/** Search index and compatible groups. Never creates a package from user input. */
final class LanguageMatch {
    private static final Pattern REGION = Pattern.compile("[a-z]{2,3}-(?:[a-z]{4}-)?(?:[a-z]{2}|[0-9]{3})");
    private static final Pattern SEPARATOR = Pattern.compile("[+,;/&、，]+");
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+");
    private final Map<String, String> aliases = new HashMap<>();
    private final Map<String, Variant> byCode = new LinkedHashMap<>();
    final List<Variant> variants;

    static String normalize(String s) {
        return SPACE.matcher(s).replaceAll(" ").trim().toLowerCase(Locale.ROOT)
            .replace('_', '-').replace('ё', 'е');
    }

    static final class Variant {
        final String code, label, base, terms;
        Variant(String code, Map<String, String> aliases) {
            this.code = code;
            label = Languages.label(code);
            base = Languages.base(code);
            String tag = Languages.tag(code);
            Locale l = Locale.forLanguageTag(tag);
            StringBuilder index = new StringBuilder();
            // The first variant in a catalogue family is the default for a bare language.
            for (String word : new String[]{base, Languages.label(base), l.getDisplayLanguage(l),
                    l.getDisplayLanguage(Locale.ENGLISH), tag, l.getDisplayName(l),
                    l.getDisplayName(Locale.ENGLISH), label, label.replace(" · ", " "), code}) {
                String key = normalize(word);
                if (key.isEmpty()) continue;
                aliases.putIfAbsent(key, code);
                index.append(' ').append(key);
            }
            terms = index.toString();
        }
    }

    LanguageMatch() {
        for (Languages.Pack pack : ModelCatalog.PACKS)
            for (String code : pack.codes)
                byCode.computeIfAbsent(code, c -> new Variant(c, aliases));
        // A literal catalogue code always wins over a localized alias.
        for (String code : byCode.keySet()) aliases.put(normalize(code), code);
        aliases.put("nb", "no-Bokmål");
        aliases.put("nn", "no-Nynorsk");
        aliases.put("ku-arab", "ku-Sorani");
        aliases.put("sr-cyrl", "sr");
        variants = new ArrayList<>(byCode.values());
        Collator order = Collator.getInstance(Locale.forLanguageTag("ru"));
        variants.sort(Comparator.comparing(v -> v.label, order));
    }

    Variant variant(String code) { return byCode.get(code); }

    /** The first code seeds the stream until TinyLID has enough audio.
     * Keep the saved order on reopen. A changed set uses the package order
     * unless the user has explicitly selected a starting language. */
    static final class StartOrder {
        private final List<String> initial;
        private String first;

        StartOrder(List<String> codes) {
            initial = new ArrayList<>(codes);
        }

        void startWith(String code) { first = code; }

        String mode(List<String> checked) {
            if (first != null && !checked.contains(first)) first = null;
            if (checked.isEmpty()) return null;
            if (checked.size() == initial.size() && checked.containsAll(initial)
                    && (first == null || first.equals(initial.get(0)))) {
                if (!checked.get(0).equals(initial.get(0))) first = initial.get(0);
                return Languages.mode(initial);
            }
            List<String> ordered = new ArrayList<>(checked);
            if (first != null && ordered.remove(first)) ordered.add(0, first);
            return Languages.mode(ordered);
        }
    }

    private String resolve(String word) {
        String code = aliases.get(word);
        if (code != null) return code;
        // Never feed arbitrary names to resolveTag: it can fall back to the base language.
        if (REGION.matcher(word).matches()) {
            code = Languages.resolveTag(word);
            if (byCode.containsKey(code)) return code;
        }
        return null;
    }

    static final class Query {
        final List<String> codes = new ArrayList<>();
        String unknown;

        boolean conflicts() {
            Set<String> seen = new HashSet<>();
            for (String code : codes) if (!seen.add(Languages.base(code))) return true;
            return false;
        }
    }

    /** Explicit separators preserve multiword names. Space-separated language codes also work. */
    Query parse(String text) {
        String q = normalize(text);
        Query result = new Query();
        if (q.isEmpty()) return result;
        String whole = resolve(q);
        if (whole != null) {
            result.codes.add(whole);
            return result;
        }
        boolean separated = SEPARATOR.matcher(q).find();
        if (!separated) {
            // Keep the original fragment search for e.g. "персидский залив".
            for (Variant v : variants) if (v.terms.contains(q)) return result;
        }
        String[] parts = separated ? SEPARATOR.split(q, -1) : q.split(" ");
        if (parts.length < 2) return result;
        for (String part : parts) {
            String word = part.trim();
            if (word.isEmpty()) continue;
            String code = resolve(word);
            if (code == null) {
                if (result.unknown == null) result.unknown = word;
            } else if (!result.codes.contains(code)) result.codes.add(code);
        }
        return result;
    }

    static final class Group {
        final Languages.Pack pack;
        final List<String> codes;
        Group(Languages.Pack pack, List<String> codes) {
            this.pack = pack;
            this.codes = codes;
        }
    }

    /** One choice per base, ordered as in the actual pack (RU first for the built-in pair). */
    static List<Group> groups(List<String> requested, Set<Languages.Pack> ready, Languages.Pack active) {
        List<Group> matches = new ArrayList<>();
        List<Group> partial = new ArrayList<>();
        for (Languages.Pack pack : ModelCatalog.PACKS) {
            Map<String, List<String>> byBase = new LinkedHashMap<>();
            for (String code : pack.codes)
                if (requested.contains(code))
                    byBase.computeIfAbsent(Languages.base(code), k -> new ArrayList<>()).add(code);
            if (byBase.isEmpty()) continue;
            List<List<String>> options = new ArrayList<>(byBase.values());
            if (pack.builtin() && byBase.containsKey("en") && byBase.containsKey("ru"))
                Collections.swap(options, 0, 1);
            // The catalogue bounds this expansion (at most twelve Arabic variants).
            expand(pack, options, new ArrayList<>(), byBase.size() == requested.size() ? matches : partial);
        }
        List<Group> result = matches.isEmpty() ? partial : matches;
        result.sort(Comparator.comparingInt((Group g) -> g.pack.builtin() ? 0
                : g.pack == active ? 1 : ready.contains(g.pack) ? 2 : 3)
            .thenComparingInt(g -> -g.codes.size()).thenComparingInt(g -> g.pack.bytes));
        if (matches.isEmpty()) {
            // Show each useful subgroup once. A lone EN needn't be repeated for every EN model.
            List<Group> unique = new ArrayList<>();
            for (Group g : partial) {
                boolean covered = false;
                for (Group other : partial)
                    if (other.codes.size() > g.codes.size() && other.codes.containsAll(g.codes)) covered = true;
                for (Group other : unique) if (other.codes.containsAll(g.codes)) covered = true;
                if (!covered) unique.add(g);
            }
            return unique;
        }
        return result;
    }

    private static void expand(Languages.Pack pack, List<List<String>> options,
                               List<String> selected, List<Group> out) {
        if (selected.size() == options.size()) {
            out.add(new Group(pack, new ArrayList<>(selected)));
            return;
        }
        for (String code : options.get(selected.size())) {
            selected.add(code);
            expand(pack, options, selected, out);
            selected.remove(selected.size() - 1);
        }
    }
}
