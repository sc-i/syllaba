package ru.stormcage.syllaba;

import android.content.Context;
import java.io.File;
import java.util.*;

final class Languages {
    static final String BUILTIN = "en-ru-uk";
    static final class Pack {
        final String id, sha;
        final int bytes, raw;
        final List<String> codes;
        Pack(String id, int bytes, int raw, String sha, String codes) {
            this.id = id;
            this.bytes = bytes;
            this.raw = raw;
            this.sha = sha;
            this.codes = Collections.unmodifiableList(Arrays.asList(codes.split(",")));
        }
        boolean builtin() { return BUILTIN.equals(id); }
        File file(Context context) {
            return new File(context.getNoBackupFilesDir(), "models-1/" + id +
                (builtin() ? "" : "-" + sha.substring(0, 12)) + ".tzf");
        }
        boolean installed(Context c) {
            return ModelCatalog.compatible(this, ModelCatalog.API) && (builtin() || ModelFiles.ready(c, this));
        }
        String size() { return formatSize(bytes); }

        // The compressed file and the verified output briefly coexist during installation.
        long installSpace() { return (long) bytes + raw + 4L * 1024 * 1024; }

        boolean accepts(String mode) {
            if (mode == null || !Arrays.asList(ModelCatalog.PACKS).contains(this)) return false;
            List<String> selected = choices(mode);
            if (selected.isEmpty() || !mode.equals(Languages.mode(selected))) return false;
            Set<String> bases = new HashSet<>();
            for (String code : selected)
                if (!codes.contains(code) || !bases.add(base(code))) return false;
            return true;
        }
        String names() {
            LinkedHashSet<String> names = new LinkedHashSet<>();
            for (String code : codes) names.add(label(base(code)));
            return String.join(", ", names);
        }
    }

    static String formatSize(long bytes) {
        return String.format(Locale.forLanguageTag("ru"), "%.1f МБ", bytes / 1000000.0);
    }
    static String base(String code) {
        return code.split("[-_]", 2)[0];
    }
    static String resolveTag(String tag) {
        if (tag == null || tag.trim().isEmpty()) return "";
        String normalized = tag.trim().replace('_','-');
        // A few TinyASR variant IDs are not strict BCP 47 tags (e.g. no-Bokmål).
        for (Pack pack : ModelCatalog.PACKS)
            for (String code : pack.codes)
                if (code.replace('_','-').equalsIgnoreCase(normalized)) return code;
        Locale locale;
        try {
            locale = new Locale.Builder().setLanguageTag(normalized).build();
        } catch (IllformedLocaleException invalid) {
            return "";
        }
        String lang = locale.getLanguage();
        if ("iw".equals(lang)) lang = "he";
        if ("in".equals(lang)) lang = "id";
        if ("nb".equals(lang)) lang = "no";
        if ("nn".equals(lang)) return "no-Nynorsk";
        if ("ckb".equals(lang) || ("ku".equals(lang) && "Arab".equals(locale.getScript())))
            return "ku-Sorani";
        if ("ku".equals(lang) && "Latn".equals(locale.getScript())) return "ku-Kurmanji";
        if ("zh".equals(lang) && "Hans".equals(locale.getScript())) return "zh-Hans";
        if ("zh".equals(lang) && ("Hant".equals(locale.getScript())
            || Arrays.asList("TW","HK","MO").contains(locale.getCountry()))) return "zh-Hant";
        String fallback = "";
        for (Pack pack : ModelCatalog.PACKS)
            for (String code : pack.codes) {
                if (!base(code).equals(lang)) continue;
                if (!locale.getScript().isEmpty()
                    && code.replace('_','-').equalsIgnoreCase(lang + "-" + locale.getScript()))
                    return code;
                if (fallback.isEmpty() || code.equals(lang)) fallback = code;
            }
        if (!locale.getScript().isEmpty() && !"Cyrl".equals(locale.getScript())
                && !"Latn".equals(locale.getScript()) && !"Arab".equals(locale.getScript())
                && !"Jpan".equals(locale.getScript()) && !"Kore".equals(locale.getScript())) return "";
        return fallback;
    }
    static String tag(String code) {
        switch (code) {
        case "ru": return "ru-RU";
        case "en": return "en-US";
        case "uk": return "uk-UA";
        case "no-Bokmål": return "nb-NO";
        case "no-Nynorsk": return "nn-NO";
        case "sr_latn": return "sr-Latn";
        case "ku-Kurmanji": return "ku-Latn";
        case "ku-Sorani": return "ckb";
        case "uz-Latin-Russian": return "uz-Latn";
        case "ar-Levantine": case "ar-Gulf": return "ar";
        default: return code;
        }
    }
    static String label(String code) {
        switch (code) {
        case "ar-Levantine": return "Арабский · Левант";
        case "ar-Gulf": return "Арабский · Персидский залив";
        case "ku-Kurmanji": return "Курдский · курманджи";
        case "ku-Sorani": return "Курдский · сорани";
        case "uz-Latin-Russian": return "Узбекский · латиница и русский";
        case "sr_latn": return "Сербский · латиница";
        case "no-Bokmål": return "Норвежский · букмол";
        case "no-Nynorsk": return "Норвежский · нюнорск";
        case "zh-Hans": return "Китайский · упрощённый";
        case "zh-Hant": return "Китайский · традиционный";
        case "yue": return "Кантонский";
        case "ja-Hira": return "Японский · хирагана";
        case "ja-Kana": return "Японский · катакана";
        default:
            String label = Locale.forLanguageTag(code).getDisplayName(Locale.forLanguageTag("ru"));
            if (label.isEmpty()) return code;
            return Character.toUpperCase(label.charAt(0)) + label.substring(1);
        }
    }

    static boolean supported(String code) {
        for (Pack p : ModelCatalog.PACKS) if (p.codes.contains(code)) return true;
        return false;
    }
    static List<String> choices(String mode) {
        if ("auto".equals(mode)) return Arrays.asList("ru","en");
        if ("auto-all".equals(mode)) return Arrays.asList("ru","en","uk");
        if (mode.startsWith("auto:")) return Arrays.asList(mode.substring(5).split(","));
        return Collections.singletonList(mode);
    }
    static String mode(List<String> codes) {
        if (codes.size() == 1) return codes.get(0);
        if (codes.equals(choices("auto"))) return "auto";
        if (codes.equals(choices("auto-all"))) return "auto-all";
        return "auto:" + String.join(",", codes);
    }

    static Pack installed(Context context, String mode) {
        if (mode == null || mode.isEmpty()) return null;
        List<String> required = choices(mode);
        String last = Prefs.get(context).getString("pack", BUILTIN);
        Pack best = null;
        for (Pack pack : ModelCatalog.PACKS) {
            if (!pack.codes.containsAll(required) || !pack.accepts(mode) || !pack.installed(context)) continue;
            if (pack.id.equals(last)) return pack;
            if (best == null || pack.builtin()) best = pack;
        }
        return best;
    }
    static List<String> tags(Context context, boolean installed) {
        Set<String> ready = new LinkedHashSet<>(), all = new LinkedHashSet<>();
        for (Pack p : ModelCatalog.PACKS) {
            boolean available = p.installed(context);
            for (String code : p.codes) {
                all.add(tag(code));
                if (available) ready.add(tag(code));
            }
        }
        all.removeAll(ready);
        return new ArrayList<>(installed ? ready : all);
    }
    private Languages() {}
}
