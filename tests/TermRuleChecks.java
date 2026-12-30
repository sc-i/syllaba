package ru.stormcage.syllaba;

public final class TermRuleChecks {
    private static void equal(String expected, String actual) {
        if (!expected.equals(actual))
            throw new AssertionError("Expected [" + expected + "] but got [" + actual + "]");
    }

    private static void check(String original, String expected) {
        String[] from = {"гит", "андроид", "гитхаб", "андроид студио", "гит хаб", "опен сорс"};
        String[] to = {"Git", "Android", "GitHub", "Android Studio", "GitHub", "open source"};
        equal(expected, TermRules.apply(original, from, to));
    }

    public static void main(String[] args) {
        String plain = "Я открыл гитхаб и андроид студио.";
        equal(plain, TermRules.apply(plain, new String[0], new String[0]));
        equal(plain, TermRules.apply(plain, null, null));
        check(plain, "Я открыл GitHub и Android Studio.");
        check("ГИТ ХАБ, «Гитхаб»! (гит); опен сорс…", "GitHub, «GitHub»! (Git); open source…");
        check("\n  Гит\t  хаб\r\nандроид\u00a0студио.\n", "\n  GitHub\r\nAndroid Studio.\n");
        check("гит\nхаб, опен\r\nсорс и опен\u2028сорс.", "Git\nхаб, опен\r\nсорс и опен\u2028сорс.");
        check("гит хабы, андроид, студио", "Git хабы, Android, студио");
        check("опен, сорс", "опен, сорс");
        check("супергитхаб гитхаба гит2 1гит _гит гит_ гит\u0301 𐐀гит гит𐐀 😀гит!",
              "супергитхаб гитхаба гит2 1гит _гит гит_ гит\u0301 𐐀гит гит𐐀 😀Git!");

        String addresses = "(https://example.org/гитхаб?q=гит#андроид), HTTP://гит/гитхаб "
            + "www.test.invalid/гит гитхаб.рф/гит гит+гитхаб@example.invalid user@гит.invalid";
        check(addresses + "\nгитхаб!", addresses + "\nGitHub!");
        check("опен сорс@example.org гит хаб.рф", "опен сорс@example.org Git хаб.рф");

        equal("гит хаб", TermRules.key("  ГиТ \u00a0\tХаБ "));
        equal("", TermRules.key("а\nб"));
        equal("", TermRules.key("\u00a0\t "));
        equal("B C B", TermRules.apply("A B a", new String[]{"a", "b"}, new String[]{"B", "C"}));
        equal("first", TermRules.apply("ГИТ ХАБ", new String[]{"гит хаб", "гит", "ГИТ  хаб"},
            new String[]{"first", "short", "duplicate"}));
        equal("$1\\path C# aXb", TermRules.apply("a+b C++ aXb",
            new String[]{"a+b", "c++", "a.b"}, new String[]{"$1\\path", "C#", "wildcard"}));
        equal("гит", TermRules.apply("гит", new String[]{null, "", "гит", "гит", "гит", "гит"},
            new String[]{"a", "b", null, " ", "line\nbreak"}));
        System.out.println("Term rule checks passed");
    }
}
