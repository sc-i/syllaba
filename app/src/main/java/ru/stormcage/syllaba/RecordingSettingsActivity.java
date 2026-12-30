package ru.stormcage.syllaba;

import android.app.AlertDialog;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public final class RecordingSettingsActivity extends Page {
    AlertDialog choiceDialog;
    @Override protected void onResume(){super.onResume();draw();}
    @Override protected void onDestroy(){
        if(choiceDialog!=null) choiceDialog.dismiss();
        super.onDestroy();
    }
    private void link(LinearLayout list,String title,String desc,Runnable action){
        entry(list,title,desc,new Glyph(this,"chevron",sub),action);
    }
    private void choice(LinearLayout card,String title,String key,int current,int[] values,String... labels){
        int index=0;
        for(int i=0;i<values.length;i++) if(values[i]==current)index=i;
        int selected=index;
        link(card,title,labels[selected],()->choiceDialog=new AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(labels,selected,(d,i)->{
                Prefs.get(this).edit().putInt(key,values[i]).apply();
                if(key.equals("modelLifetime"))Engine.unload();
                d.dismiss();draw();
            }).setNegativeButton("Отмена",null)
            .setOnDismissListener(d->{if(choiceDialog==d)choiceDialog=null;}).show());
    }
    private void refinement(LinearLayout card,Languages.Pack pack){
        choice(card,pack.names(),RecordingLimits.beamKey(pack),RecordingLimits.beam(this,pack),
            new int[]{2,RecordingLimits.STANDARD_BEAM,8},
            "До 2 вариантов","До 4 вариантов · стандарт","До 8 вариантов");
        divider(card);
    }
    private void quietSpeech(LinearLayout card){
        String title="Тихая речь";
        Switch toggle=new Switch(this);
        toggle.setContentDescription(title);
        toggle.setMinHeight(d(48));
        toggle.setChecked(RecordingLimits.quiet(this));
        toggle.setOnCheckedChangeListener((v,on)->Prefs.get(this).edit().putBoolean(RecordingLimits.QUIET,on).apply());
        entry(card,title,"Все пакеты · только редактор и клавиатура",toggle,toggle::toggle);
        TextView note=txt("Если вся запись тихая, Syllaba усилит звук до 16 раз только для итоговой проверки. Шум тоже может усилиться. Черновик и исходная запись не изменятся.",13,sub,false);
        note.setPadding(d(2),0,d(2),d(13));
        add(card,note,WRAP,0);
        divider(card);
    }
    private void draw(){
        body.removeAllViews();
        toolbar("Запись",true);
        LinearLayout speech=card("До 5 минут на фразу");
        choice(speech,"Ожидание первой фразы","firstSpeech",RecordingLimits.first(this),
            new int[]{5000,12000,20000,30000},"5 секунд","12 секунд","20 секунд","30 секунд");
        divider(speech);
        choice(speech,"Конец слова после остановки","endTail",RecordingLimits.tail(this),
            new int[]{0,80,160,320},"Без задержки","80 мс","160 мс","320 мс");
        divider(speech);
        entry(speech,"Остановка вручную","Ожидание первой фразы действует при автоматическом старте или завершении. Удержание не прерывается по тишине. Отмена сразу выключает микрофон.",null,null);
        LinearLayout screen=card("Экран");
        choice(screen,"Когда не гасить экран",ScreenPolicy.KEY,ScreenPolicy.mode(this),
            new int[]{ScreenPolicy.SYSTEM,ScreenPolicy.LISTENING,ScreenPolicy.PANEL},
            "Как в системе","Только когда слушаю","Пока видна панель диктовки");
        divider(screen);
        entry(screen,"Только в Syllaba","Когда вы закроете панель или свернёте редактор, снова действует системное время ожидания.",null,null);
        LinearLayout sound=card("Звук во время записи");
        choice(sound,"Музыка и видео",RecordingLimits.FOCUS,RecordingLimits.focus(this),
            new int[]{RecordingFocus.KEEP,RecordingFocus.PAUSE,RecordingFocus.DUCK},
            "Не менять","Запросить паузу","Попросить приглушить звук");
        divider(sound);
        entry(sound,"Только при диктовке","Запрос действует в редакторе и на клавиатуре. Ответ зависит от Android и плеера. Если звук понадобится другому приложению, запись встанет на паузу.",null,null);
        LinearLayout drafts=card("Черновик во время записи");
        choice(drafts,"В редакторе и на клавиатуре",DraftCadence.KEY,RecordingLimits.draftMode(this),
            new int[]{DraftCadence.STANDARD,DraftCadence.ECONOMY,DraftCadence.HIDDEN},
            "Обычный интервал","Экономный · раз в секунду","Не показывать");
        divider(drafts);
        choice(drafts,"Обычный интервал обновления","cadence",RecordingLimits.cadence(this),
            new int[]{100,200,300,500},"100 мс","200 мс","300 мс","500 мс");
        divider(drafts);
        entry(drafts,"Меняется только показ текста","После остановки Syllaba проверяет всю запись. Для запросов других приложений действует обычный интервал.",null,null);
        LinearLayout check=card("Итоговая проверка");
        quietSpeech(check);
        Languages.Pack active=ModelRoute.resolve(this,ModelRoute.EDITOR,Prefs.language(this));
        if(active!=null) refinement(check,active);
        for(Languages.Pack pack:ModelCatalog.PACKS)
            if(pack!=active && pack.installed(this)) refinement(check,pack);
        entry(check,"Сколько вариантов сравнивать","Для каждого пакета можно выбрать ширину поиска. Она действует только при проверке записи в редакторе, на клавиатуре и в службе Android. Поиск по 8 вариантам может занять больше времени и памяти. Точность зависит от фразы.",null,null);
        LinearLayout ram=card("Скорость и память");
        choice(ram,"Оставлять модель в памяти","modelLifetime",RecordingLimits.lifetime(this),
            new int[]{0,30000,120000,300000},"Выгружать сразу","30 секунд","2 минуты","5 минут");
        divider(ram);
        link(ram,"Подготовить без микрофона",Engine.prepared().isEmpty()?"Ускорить следующую запись":"В памяти · "+Engine.prepared(),()->{
            Engine.prepare(this,msg->{if(isFinishing()||isDestroyed())return;draw();Toast.makeText(this,msg,Toast.LENGTH_LONG).show();});
        });
        divider(ram);
        link(ram,"Освободить память",Engine.busy()?"После окончания диктовки":"Файлы модели останутся на устройстве",()->{
            Engine.unload();body.postDelayed(()->{if(!isFinishing()&&!isDestroyed())draw();},400);
        });
    }
}
