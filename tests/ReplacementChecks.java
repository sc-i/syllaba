import ru.stormcage.syllaba.SmartReplacement;

public final class ReplacementChecks {
    private static void check(String before, String selected, String after, String spoken, String expected) {
        String actual = SmartReplacement.format(before, selected, after, spoken);
        if (!expected.equals(actual))
            throw new AssertionError("Expected [" + expected + "] but got [" + actual + "]");
    }
    public static void main(String[] args) {
        check("Я вижу ", "старый", " дом", ".", ".");
        check("Я вижу ", "старый", " дом", "Новый.", "новый");
        check("", "Старое предложение.", "", "Новое предложение", "Новое предложение.");
        check("", "Привет", ", мир", "Здравствуйте.", "Здравствуйте");
        check("До", " слова ", "после", "Новое", " новое ");
        check("", "текст", "", "GitHub", "GitHub");
        check("В ", "редакторе", " работаю", "Android Studio", "Android Studio");
        check("Это ", "термин", " здесь", "API", "API");
        check("Это ", "термин", " здесь", "API.", "API.");
        check("", "Старое!", "", "Новое?", "Новое?");
        check("Это ", "слово", " дальше", "😀 Unicode.", "😀 Unicode");
        check("", "текст", "", "  ", "");
        check("Уже ", "текст", " здесь", "Éclair.", "Éclair");
        check("До", "\r\nСлово\n\n", "после", "Новое.", "\r\nНовое\n\n");
        check("", "\tСлово\n", "", "Новое.", "\tНовое.\n");
        check("До ", "слово\n  ", "дальше", "Новое.", "новое\n  ");
        check("У ", "мене", " дім.", "Новий.", "новий");
        check("Я вижу ", "дом.", " Дальше лес.", "Сад", "сад.");
        check("Я вижу ", "дом. ", "Дальше лес.", "Сад!", "сад! ");
        check("Перед ", "дом?", "\nЕщё строка", "Сад", "сад?");
        check("Я вижу ", "дом.", ". Далее", "Сад.", "сад");
        check("В ", "\u00a0старом\u202f", "доме", "Новом.", "\u00a0новом\u202f");
        check("В", "\u2007слове\u2007", "дальше", "Тексте", "\u2007тексте\u2007");
        check("До", "\u2028слово", " дальше", "Новое.", "\u2028Новое");
        check("До\u2029", "слово", " дальше", "Новое.", "Новое");
        check("Один\u00a0", " два ", "\u202fтри", "Раз.", "раз");
        check("Уже ", "готово?!", " Теперь да.", "Сделано", "сделано?!");
        check("Я ", "слышал...\r\n", "Да", "Видел", "видел...\r\n");
        check("Это ", "он！", "", "Человек", "человек！");
        check("", "Слово?", " Второе", "Правда!", "Правда!");
        check("До ", "слово", " после", "\u00a0\u202f", "");
        System.out.println("Replacement checks passed");
    }
}
