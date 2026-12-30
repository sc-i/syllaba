package ru.stormcage.syllaba;

import android.app.AlertDialog;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;

import static ru.stormcage.syllaba.Page.WRAP;

/** Controls inside a FLAG_SECURE history dialog. Only an explicit tap can copy text. */
final class HistoryPanel implements HistoryReview.Observer {
    private final PrivacyActivity page;
    private final LinearLayout content;
    private final PrivateHistory.Item item;
    private final HistoryReview review;
    private final TextView message;
    private TextView recognize,heading,result,copy;
    private HistoryPlayer player;
    private Switch quiet;
    private AlertDialog choices;

    HistoryPanel(PrivacyActivity page,LinearLayout content,PrivateHistory.Item item) {
        this.page=page;
        this.content=content;
        this.item=item;
        review=new HistoryReview(page,item,this);
        message=page.txt("Читаю запись…",14,page.sub,false);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.add(content,message,WRAP,10);
        review.open();
    }
    @Override public void ready(float[] peaks,int durationMs) {
        content.removeAllViews();
        player=new HistoryPlayer(page,content,item.file,peaks,durationMs,review::allowed);
        page.divider(content);
        quiet=new Switch(page);
        quiet.setText("Тихая речь");
        quiet.setTextColor(page.ink);
        quiet.setTextSize(16);
        quiet.setMinHeight(page.d(48));
        quiet.setSaveEnabled(false);
        quiet.setOnCheckedChangeListener((button,enabled)->{
            changed();
            if(!review.busy()) message.setText(help(enabled));
        });
        page.add(content,quiet,WRAP,4);
        recognize=page.button("Распознать запись",Design.surfaceAlt(page),page.accentColor,()->{
            if(review.busy()) review.cancel();
            else if(review.modeChanged(quiet.isChecked())) {
                player.stop();
                review.repeat(quiet.isChecked());
            } else selectLanguage();
        });
        page.add(content,recognize,WRAP,4);
        page.add(content,message,WRAP,6);
        heading=page.txt("",14,page.accentColor,true);
        page.add(content,heading,WRAP,14);
        result=page.txt("",17,page.ink,false);
        result.setSaveEnabled(false);
        page.add(content,result,WRAP,6);
        copy=page.button("Скопировать текст",0,page.accentColor,()->{
            if(review.canCopy() && FinalText.copy(page,review.result())) message.setText("Скопировано");
        });
        page.add(content,copy,WRAP,8);
        page.add(content,page.txt("Варианты доступны до закрытия окна. Исходная запись и история не изменятся.",14,page.sub,false),WRAP,6);
        changed();
    }
    private void selectLanguage() {
        if(!review.allowed()) { unavailable("Запись недоступна."); return; }
        player.stop();
        boolean mode=quiet.isChecked();
        ArrayList<Languages.Pack> packs=new ArrayList<>(Arrays.asList(ModelCatalog.PACKS));
        Languages.Pack active=ModelRoute.resolve(page,ModelRoute.EDITOR,Prefs.language(page));
        if(active!=null) { packs.remove(active); packs.add(0,active); }
        ArrayList<Languages.Pack> perCode=new ArrayList<>();
        ArrayList<String> codes=new ArrayList<>(),labels=new ArrayList<>();
        for(Languages.Pack pack:packs) {
            if(!pack.installed(page)) continue;
            for(String code:pack.codes) {
                perCode.add(pack);
                codes.add(code);
                labels.add(Languages.label(code)+"\n"+pack.id+(review.cached(pack,code,mode)?" · готово":""));
            }
        }
        choices=new AlertDialog.Builder(page).setTitle("Язык записи")
            .setItems(labels.toArray(new String[0]),(d,i)->review.recognize(perCode.get(i),codes.get(i),mode))
            .setNegativeButton("Отмена",null).create();
        choices.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        choices.show();
    }
    private String help(boolean mode) {
        if(review.modeChanged(mode)) return mode ? "Проверьте ту же запись ещё раз. Усиление может сделать шум громче."
            : "Проверьте ту же запись с исходным уровнем звука.";
        return mode?"Усиление действует только при проверке. Фоновый шум тоже может стать громче."
            :"Выберите один из установленных языков для проверки всей записи.";
    }
    @Override public void changed() {
        if(recognize==null) return;
        boolean hasText=!review.result().isEmpty();
        quiet.setEnabled(!review.busy());
        boolean mode=quiet.isChecked();
        boolean alternate=review.modeChanged(mode);
        recognize.setText(review.busy()?"Отменить проверку":alternate?
            (mode?"Проверить с усилением":"Проверить без усиления"):
            hasText?"Выбрать другой язык":"Распознать запись");
        message.setText(review.status().isEmpty()?help(mode):review.status());
        if(!review.result().contentEquals(result.getText())) result.setText(review.result());
        heading.setText(review.label());
        result.setVisibility(hasText?View.VISIBLE:View.GONE);
        heading.setVisibility(hasText?View.VISIBLE:View.GONE);
        copy.setVisibility(review.canCopy()?View.VISIBLE:View.GONE);
    }
    @Override public void unavailable(String text) {
        close();
        content.removeAllViews();
        message.setText(text);
        page.add(content,message,WRAP,12);
    }
    void close() {
        if(choices!=null) { choices.dismiss(); choices=null; }
        if(player!=null) { player.close(); player=null; }
        review.close();
        if(result!=null) result.setText("");
    }
}
