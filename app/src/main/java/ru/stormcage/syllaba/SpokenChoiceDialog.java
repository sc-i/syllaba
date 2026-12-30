package ru.stormcage.syllaba;

import android.app.Activity;
import android.app.AlertDialog;
import java.util.function.Consumer;

/** Reuse the host's input surface. A dismissed picker never chooses a default symbol. */
final class SpokenChoiceDialog {
    private static final String TITLE="Выберите эмодзи";

    private SpokenChoiceDialog() {}

    static void show(Activity host,FinalText.Versions current,
                     Consumer<FinalText.Versions> onPick,Runnable onCancel) {
        if (current==null || current.choice==null || host.isFinishing() || host.isDestroyed()) return;
        new AlertDialog.Builder(host).setTitle(TITLE)
            .setItems(current.choice.labels,(dialog,i)->onPick.accept(current.choose(i)))
            .setNegativeButton("Оставить текст",(dialog,i)->onCancel.run())
            .setOnCancelListener(dialog->onCancel.run())
            .show();
    }

    static void show(DictationPanel panel,FinalText.Versions current,Consumer<FinalText.Versions> onPick) {
        if (panel==null || current==null || current.choice==null) return;
        panel.dialog(TITLE,current.choice.labels,i->onPick.accept(current.choose(i)));
    }
}
