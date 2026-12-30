package ru.stormcage.syllaba;

public final class SpokenCommandChecks {
    private static void check(int mode, String input, String expected) {
        String actual = SpokenCommands.apply(input, mode);
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError("Mode " + mode + " [" + input + "] expected [" + expected + "] got [" + actual + "]");
    }

    private static void unchanged(int mode, String text) {
        check(mode, text, text);
    }

    public static void run() {
        String phrase = "Привет команда запятая мир команда восклицательный знак";
        unchanged(0, phrase);
        unchanged(-1, phrase);
        unchanged(3, phrase);
        unchanged(1, null);
        unchanged(2, "");
        unchanged(2, " \t\r\n\u00a0  ");
        unchanged(1, "Точка отсчёта, новая строка и собака. New line, period and dot.");
        unchanged(1, "Команда победила. command send command delete команда удалить команда отправить");
        unchanged(2, "Удали всё отправь сообщение undo delete send enter press back");
        unchanged(2, "I will be at home at ten. Это точка-точка, запятая2 и «точка».");
        unchanged(2, "_comma comma_ 1comma comma2 comma\u0301 𐐀comma comma𐐀 don't team-command");
        unchanged(1, "команда\nточка command\r\ncomma команда\u2028запятая");
        unchanged(2, "new\nline новый\rабзац открыть\u2029кавычки question\u0085mark");
        unchanged(1, "команда, точка. команда неизвестно. Команда");
        unchanged(2, "дословно неизвестно literal magic дословно");

        check(1, phrase, "Привет, мир!");
        check(1, "Hello COMMAND COMMA world command exclamation mark.", "Hello, world!");
        check(1, "Отлично команда ТОЧКА С ЗАПЯТОЙ yes command question mark?", "Отлично; yes?");
        check(2, "Один двоеточие два тире три многоточие", "Один: два — три…");
        check(2, "Yes comma no semicolon maybe dash why question mark", "Yes, no; maybe — why?");
        check(2, "Салют, запятая, мир точка.", "Салют, мир.");
        check(2, "Что вопросительный знак восклицательный знак", "Что?!");
        check(2, "Привет! новая строка Мир. новый абзац Ещё.", "Привет!\nМир.\n\nЕщё.");
        check(1, "a command new\tline b команда\u00a0новый  абзац c", "a\nb\n\nc");
        check(2, "new line A new paragraph. B line break", "\nA\n\nB\n");
        check(1, "  Hi!\r\n\t😀\u00a0command comma  YOU…\n\n", "  Hi!\r\n\t😀,  YOU…\n\n");
        check(1, "команда новая строка", "\n");
        check(2, "new paragraph", "\n\n");
        check(2, "открыть кавычки Hello закрыть кавычки точка", "«Hello».");
        check(1, "Он сказал команда двоеточие команда открыть кавычки да команда закрыть кавычки.",
            "Он сказал: «да».");
        check(2, "X open quote open parenthesis hi close parenthesis close quote.", "X “(hi)”.");
        check(2, "См. открыть скобку открыть квадратную скобку 3 закрыть квадратную скобку закрыть скобку.", "См. ([3]).");
        check(2, "open bracket A close bracket slash B hyphen C", "[A]/B-C");

        check(1, "demo команда собака example команда точка без пробела invalid", "demo@example.invalid");
        check(1, "demo command at sign example command dot com", "demo@example.com");
        check(2, "A нижнее подчеркивание B знак плюс work собака test точка без пробела invalid точка", "A_B+work@test.invalid.");
        check(2, "https colon no space slash slash docs dot example slash API underscore V2", "https://docs.example/API_V2");
        String addresses = "https://comma.test/точка?q=command#dot user+comma@dot.invalid comma.invalid slash/path "
            + "(https://test/новая), comma@dot.invalid";
        unchanged(2, addresses);
        check(2, addresses + " new line Hello full stop", addresses + "\nHello.");
        unchanged(2, "new line.example.org open quote@example.com");

        check(2, "Это дословно запятая точка", "Это запятая.");
        check(2, "literal new line comma literal question mark period", "new line, question mark.");
        check(2, "дословно Точка\tс запятой, дословно точка без пробела", "Точка\tс запятой, точка без пробела");
        check(1, "дословно команда запятая", "команда запятая");
        check(1, "literal COMMAND New Line. command new line Next", "COMMAND New Line.\nNext");
        unchanged(1, "дословно запятая");
        unchanged(2, "literal\nunknown команда\n");
    }

    public static void main(String[] args) {
        run();
        System.out.println("Spoken command checks passed");
    }
}
