package ru.stormcage.syllaba;

import android.os.SystemClock;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.ToDoubleFunction;

/** Main thread only. No audio, words, wall clock, application names or persistent identifier. */
final class SessionTiming {
    static final int CAPACITY = 64;
    private static final ArrayDeque<SessionTiming> history = new ArrayDeque<>();
    private static SessionTiming pendingReturn;
    private final LongSupplier clock;
    private final boolean keyboard;
    private long start=-1, model=-1, ready=-1, first=-1, pass=-1, finished=-1, write=-1, commit=-1;
    private long length=-1, request=-1, hidden=-1;
    private String pack = "", resident = "";
    private int beam;
    private float gain;

    SessionTiming(boolean keyboard) { this(keyboard, SystemClock::elapsedRealtime); }
    SessionTiming(boolean keyboard, LongSupplier clock) { this.keyboard=keyboard; this.clock=clock; }
    void start() {
        start=clock.getAsLong();
        resident=Engine.prepared();
        if (keyboard) pendingReturn=null;
    }
    void modelReady(String packId) {
        if (model>=0 || start<0) return;
        model=clock.getAsLong();
        Languages.Pack p=ModelCatalog.byId(packId);
        if (p!=null) pack=p.id;
    }
    void phase(String phase) {
        if (ready<0 && "listening".equals(phase)) ready=clock.getAsLong();
        if (pass<0 && "refining".equals(phase)) pass=clock.getAsLong();
    }
    void refinementStarted(int width) {
        if (finished<0 && beam==0) beam=RecordingLimits.choose(width,0,2,4,8);
    }
    void quietGain(float factor) {
        if(finished<0 && factor>=1f && factor<=16f) gain=factor;
    }
    static String gainLabel(float factor) {
        if(factor==1f) return "Уровень не менялся";
        return "Усиление ×"+(factor==(int)factor ? Integer.toString((int)factor)
            : String.format(Locale.forLanguageTag("ru"),"%.2f",factor));
    }
    void audio(long elapsedMs) {
        if (finished<0 && elapsedMs>0) length=Math.max(length,elapsedMs);
    }
    void text(String words) {
        if (first<0 && pass<0 && words!=null && !words.trim().isEmpty()) first=clock.getAsLong();
    }
    void done() {
        if (start<0 || finished>=0) return;
        finished=clock.getAsLong();
        if (history.size()>=CAPACITY) history.removeFirst();
        history.addLast(this);
    }
    void inserting() { write=clock.getAsLong(); }
    void inserted() { if (write>=0 && finished>=0) commit=clock.getAsLong(); }
    void returning() {
        pendingReturn=null;
        if (!keyboard || finished<0 || hidden>=0 || history.peekLast()!=this) return;
        request=clock.getAsLong();
        pendingReturn=this;
    }
    static void returned() {
        if (pendingReturn!=null) pendingReturn.hidden=pendingReturn.clock.getAsLong();
        pendingReturn=null;
    }
    static void clear() { history.clear(); pendingReturn=null; }
    static boolean available() { return !history.isEmpty(); }
    private static long interval(long a,long b) { return a<0 || b<a ? -1 : b-a; }
    private static String time(long a, long b) {
        long elapsed=interval(a,b);
        return elapsed<0 ? "нет данных" : elapsed+" мс";
    }
    private double rtf(long a,long b) {
        long elapsed=interval(a,b);
        return length>0 && elapsed>=0 ? (double)elapsed/length : -1;
    }
    private static String format(double value,boolean ratio) {
        if (value<0) return "нет данных";
        if (!ratio && value==(long)value) return Long.toString((long)value);
        return String.format(Locale.forLanguageTag("ru"),ratio?"%.3f":"%.1f",value);
    }
    static String report() {
        SessionTiming m=history.peekLast();
        if (m==null) return "После успешной диктовки здесь появится время каждого этапа.";
        return (m.keyboard ? "Клавиатура" : "Редактор")+
            (m.pack.isEmpty()?"":" · "+m.pack+(m.pack.equals(m.resident)?" · в памяти":" · с загрузкой"))+
            "\nПодготовка модели  ·  "+time(m.start,m.model)+
            "\nОжидание ввода от запуска  ·  "+time(m.start,m.ready)+
            "\nДо первого текста  ·  "+time(m.ready,m.first)+
            "\nДлительность записи  ·  "+time(0,m.length)+
            "\nПроверка записи  ·  "+time(m.pass,m.finished)+
            (m.beam==0?"":"\nШирина поиска  ·  "+m.beam)+
            (m.gain==0?"":"\nТихая речь  ·  "+gainLabel(m.gain))+
            "\nОт запуска до итога  ·  "+time(m.start,m.finished)+
            (m.keyboard?"\nВставка в поле  ·  "+time(m.write,m.commit)+
                "\nДо скрытия панели  ·  "+time(m.request,m.hidden):"")+
            "\nRTF с записью  ·  "+format(m.rtf(m.ready,m.pass),true)+
            "\nRTF проверки  ·  "+format(m.rtf(m.pass,m.finished),true);
    }
    private static void metric(StringBuilder out,List<SessionTiming> group,String name,
            boolean ratio,ToDoubleFunction<SessionTiming> sample) {
        double[] values=new double[group.size()];
        int n=0;
        double total=0;
        for (SessionTiming timing:group) {
            double value=sample.applyAsDouble(timing);
            if (value>=0) { values[n++]=value; total+=value; }
        }
        if (n==0) return;
        Arrays.sort(values,0,n);
        double median=(values[(n-1)/2]+values[n/2])/2;
        out.append('\n').append(name).append(" · ").append(format(median,ratio));
        if (n>1) out.append(" (").append(format(values[0],ratio)).append("–")
            .append(format(values[n-1],ratio)).append(')');
        if (!ratio) out.append(" мс");
        out.append(" · n=").append(n);
        if (n>1) out.append(" · среднее ").append(format(total/n,ratio)).append(ratio?"":" мс");
    }
    static Map<String,String> distributions() {
        Map<String,List<SessionTiming>> groups=new LinkedHashMap<>();
        for (Iterator<SessionTiming> it=history.descendingIterator(); it.hasNext();) {
            SessionTiming timing=it.next();
            if (!timing.pack.isEmpty()) groups.computeIfAbsent(timing.pack,k->new ArrayList<>()).add(timing);
        }
        Map<String,String> reports=new LinkedHashMap<>();
        for (Map.Entry<String,List<SessionTiming>> entry:groups.entrySet()) {
            List<SessionTiming> group=entry.getValue();
            StringBuilder out=new StringBuilder("Диктовок · ").append(group.size()).append(" из ")
                .append(history.size()).append(" · ").append(Math.round(100.0*group.size()/history.size())).append('%');
            metric(out,group,"С загрузкой",false,m->m.pack.equals(m.resident)?-1:interval(m.start,m.model));
            metric(out,group,"Из памяти",false,m->m.pack.equals(m.resident)?interval(m.start,m.model):-1);
            metric(out,group,"Первый текст",false,m->interval(m.ready,m.first));
            metric(out,group,"Ожидание итога",false,m->interval(m.start,m.finished));
            metric(out,group,"Проверка",false,m->interval(m.pass,m.finished));
            if (group.stream().map(m->m.beam).distinct().count()>1) {
                for(int width:new int[]{2,4,8})
                    metric(out,group,"Проверка при ширине "+width,false,
                        m->m.beam==width?interval(m.pass,m.finished):-1);
            }
            metric(out,group,"Вставка",false,m->interval(m.write,m.commit));
            metric(out,group,"Скрытие",false,m->interval(m.request,m.hidden));
            metric(out,group,"RTF с записью",true,m->m.rtf(m.ready,m.pass));
            metric(out,group,"RTF проверки",true,m->m.rtf(m.pass,m.finished));
            reports.put(entry.getKey(),out.toString());
        }
        return reports;
    }
    static String countdown(int timeout,float fraction,String fallback) {
        if (timeout<=0 || fraction<.32f) return fallback;
        int tenths=Math.max(1,(int)Math.ceil(timeout*(1f-fraction)/100f));
        return "До остановки "+(tenths/10)+","+(tenths%10)+" с · говорите дальше";
    }
}
