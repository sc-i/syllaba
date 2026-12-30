package ru.stormcage.syllaba;

import android.app.AlertDialog;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Separate local defaults. Clients can still supply an explicit BCP 47 language. */
public final class ModelTasksActivity extends Page {
    static String summary(android.content.Context c) {
        boolean keyboard=ModelRoute.separate(c,ModelRoute.KEYBOARD);
        boolean service=ModelRoute.separate(c,ModelRoute.SERVICE);
        return keyboard && service ? "Редактор, клавиатура и служба настроены отдельно"
            : keyboard ? "Отдельный режим клавиатуры" : service ? "Отдельный режим службы Android"
            : "Общий режим для редактора, клавиатуры и службы";
    }
    @Override protected void onResume() { super.onResume(); draw(); }
    private void draw() {
        body.removeAllViews();
        toolbar("Модели для задач",true);
        LinearLayout tasks=card("Где вы диктуете");
        task(tasks,ModelRoute.EDITOR);
        task(tasks,ModelRoute.KEYBOARD);
        task(tasks,ModelRoute.SERVICE);
        LinearLayout info=card("Как выбирается язык");
        entry(info,"Явный выбор важнее","Язык из запроса Android или профиля приложения имеет приоритет. Если назначенная модель его поддерживает, Syllaba использует её.",null,null);
        divider(info);
        entry(info,"Языки и модели","Установить другой пакет или восстановить повреждённый архив",new Glyph(this,"chevron",sub),
            ()->chooseLanguage(this::draw));
    }
    private void task(LinearLayout list,String task) {
        if (list.getChildCount()>0) divider(list);
        String mode=ModelRoute.language(this,task);
        Languages.Pack pack=ModelRoute.resolve(this,task,mode);
        String source=ModelRoute.EDITOR.equals(task)?"Общий режим":ModelRoute.separate(this,task)?"Отдельно":"Как в редакторе";
        String status=pack==null?"Пакет недоступен · выберите замену":Prefs.title(mode)+" · "+pack.id;
        entry(list,ModelRoute.title(task),source+"\n"+status,new Glyph(this,"chevron",sub),()->pick(task));
    }
    private void pick(String task) {
        boolean editor=ModelRoute.EDITOR.equals(task);
        ArrayList<Languages.Pack> packs=new ArrayList<>();
        ArrayList<String> labels=new ArrayList<>();
        if(!editor){packs.add(null);labels.add("Как в редакторе · "+Prefs.title(Prefs.language(this)));}
        int current=-1;
        boolean inherited=!editor && !ModelRoute.separate(this,task);
        Languages.Pack active=inherited?null:ModelRoute.resolve(this,task,ModelRoute.language(this,task));
        if(inherited)current=0;
        for (Languages.Pack pack:ModelCatalog.PACKS) {
            if(!pack.installed(this))continue;
            if(active==pack)current=packs.size();
            packs.add(pack);
            labels.add(pack.names()+"\n"+pack.id+(pack.builtin()?" · встроен":""));
        }
        new AlertDialog.Builder(this).setTitle(ModelRoute.title(task))
            .setSingleChoiceItems(labels.toArray(new String[0]),current,(d,index)->{
                Languages.Pack pack=packs.get(index);
                d.dismiss();
                if (pack==null) { ModelRoute.reset(this,task); draw(); }
                else choose(task,pack);
            }).setNegativeButton("Отмена",null).show();
    }
    private void choose(String task,Languages.Pack pack) {
        if (pack.codes.size()==1) { save(task,pack,pack.codes.get(0)); return; }
        String group=ModelRoute.group(this,task,pack);
        String active=ModelRoute.language(this,task);
        String initial=pack.accepts(active)?active:group;
        boolean[] checked=new boolean[pack.codes.size()];
        String[] names=new String[checked.length];
        for(int i=0;i<checked.length;i++){
            String code=pack.codes.get(i);
            names[i]=Languages.label(code);
            checked[i]=initial!=null && Languages.choices(initial).contains(code);
        }
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Один язык или несколько")
            .setMultiChoiceItems(names,checked,(d,i,on)->{
                if(on) for(int j=0;j<checked.length;j++) if(i!=j
                    && Languages.base(pack.codes.get(i)).equals(Languages.base(pack.codes.get(j)))) {
                    checked[j]=false;
                    ((AlertDialog)d).getListView().setItemChecked(j,false);
                }
                ((AlertDialog)d).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(any(checked));
            }).setNegativeButton("Отмена",null).setPositiveButton("Применить",(d,index)->{
                List<String> selected=new ArrayList<>();
                for(int i=0;i<checked.length;i++) if(checked[i])selected.add(pack.codes.get(i));
                save(task,pack,mode(pack,selected));
            });
        if(group!=null && !group.equals(initial))
            dialog.setNeutralButton("Вернуть группу",(d,index)->save(task,pack,group));
        AlertDialog shown=dialog.show();
        shown.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(any(checked));
    }
    private static boolean any(boolean[] choices) {
        for (boolean selected:choices) if(selected)return true;
        return false;
    }
    static String mode(Languages.Pack pack,List<String> selected) {
        if (pack.builtin()) {
            LinkedHashSet<String> codes=new LinkedHashSet<>(selected);
            if(codes.equals(new LinkedHashSet<>(Languages.choices("auto"))))return "auto";
            if(codes.equals(new LinkedHashSet<>(Languages.choices("auto-all"))))return "auto-all";
        }
        return Languages.mode(selected);
    }
    private void save(String task,Languages.Pack pack,String mode) {
        if (!ModelRoute.bind(this,task,pack,mode))
            Toast.makeText(this,"Модель недоступна. Выберите установленный пакет.",Toast.LENGTH_LONG).show();
        draw();
    }
}
