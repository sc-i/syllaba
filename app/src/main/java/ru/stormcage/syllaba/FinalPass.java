package ru.stormcage.syllaba;

/** Immutable capture-local decoder settings, shared with retries on the same samples. */
final class FinalPass {
    final int width;
    final boolean quiet;

    FinalPass(int width,boolean quiet) {
        this.width=width==2 || width==8?width:4;
        this.quiet=quiet;
    }

    private String item(int n) { return (width==n?"✓  ":"")+"До "+n+" вариантов"; }
    String[] labels() {
        return new String[]{"Проверить отрезок",item(2),item(4),item(8),
            (quiet?"Выключить":"Включить")+" режим «Тихая речь»"};
    }

    FinalPass select(int row) {
        switch(row) {
            case 1: return new FinalPass(2,quiet);
            case 2: return new FinalPass(4,quiet);
            case 3: return new FinalPass(8,quiet);
            case 4: return new FinalPass(width,!quiet);
            default: return null;
        }
    }

    String summary() {
        return "До "+width+" вариантов"+(quiet?" · Тихая речь":"");
    }
}
