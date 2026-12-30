package ru.stormcage.syllaba;

import static ru.stormcage.syllaba.Design.*;

import android.Manifest;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** A single request. No audio, drafts or recipient names go into saved state or history. */
public final class RecognizeActivity extends MainActivity {
    private RecognitionDelivery delivery;
    private boolean search, visible, complete;
    private String source, requested;
    private AlertDialog choice;
    private final PermissionStart permissionStart = new PermissionStart();

    /** Only a tap followed by this request's permission result may resume dictation. */
    static final class PermissionStart {
        private boolean awaiting, ready;
        void begin() { awaiting=true; ready=false; }
        void result(boolean granted) { ready=awaiting && granted; awaiting=false; }
        boolean take(boolean inFront, boolean granted) {
            if (!ready || !inFront) return false;
            ready=false;
            return granted;
        }
        void clear() { awaiting=ready=false; }
        boolean waiting() { return awaiting; }
    }

    @SuppressWarnings("deprecation")
    String initialize() {
        setResult(RESULT_CANCELED);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        try {
            Intent intent=getIntent();
            search=RecognizerIntent.ACTION_WEB_SEARCH.equals(intent.getAction());
            if (search) {
                if (intent.hasExtra(RecognizerIntent.EXTRA_RESULTS_PENDINGINTENT)
                    || intent.hasExtra(RecognizerIntent.EXTRA_RESULTS_PENDINGINTENT_BUNDLE)
                    || intent.hasExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE)
                    || intent.hasExtra(RecognizerIntent.EXTRA_AUDIO_INJECT_SOURCE)
                    || intent.getBooleanExtra(RecognizerIntent.EXTRA_SECURE,false)) return null;
                source=getCallingPackage();
                if (source!=null && !Policy.valid(source)) return null;
            } else {
                delivery=RecognitionDelivery.from(this);
                if (delivery==null) return null;
                source=delivery.recipient();
            }
            // Never use EXTRA_CALLING_PACKAGE, referrer or prompt as a verified identity.
            String code=Prefs.requestLanguage(this,intent);
            if (!Prefs.automatic(code) && !Languages.supported(code)) return null;
            String tag=intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE);
            requested=tag!=null && !tag.trim().isEmpty()?code:"";
            String language=language();
            return Prefs.automatic(language)||Languages.supported(language)?language:null;
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    String origin() { return source==null?getPackageName():source; }
    String language() {
        if (!requested.isEmpty()) return requested;
        String profile=source==null?"":Policy.profile(this,source).language;
        return profile.isEmpty()?ModelRoute.language(this,ModelRoute.SERVICE):profile;
    }
    boolean fixedLanguage() {
        return !requested.isEmpty() || (source!=null && !Policy.profile(this,source).language.isEmpty());
    }
    String actionTitle() { return search?"Искать…":delivery.deferred()?"Передать…":"Вставить"; }
    String note(boolean permitted) {
        if (!canCapture()) return "Проверьте доступ и правила приватности";
        if (!permitted) return "Коснитесь микрофона и разрешите запись";
        return search?"Запрос можно изменить перед поиском":"Проверьте текст перед передачей";
    }
    boolean canCapture() {
        if (complete || isFinishing() || Policy.oncePending(this)) return false;
        KeyguardManager keyguard=getSystemService(KeyguardManager.class);
        if (keyguard==null || keyguard.isKeyguardLocked() || keyguard.isDeviceLocked()) return false;
        Policy policy=Policy.forApp(this,origin());
        return policy.capture && policy.share && !policy.copyOnly && (search || delivery.allowed(this));
    }

    void header() {
        body.setPadding(d(18),d(12),d(18),d(16));
        LinearLayout row=row();
        ImageView mark=new ImageView(this);
        mark.setImageResource(android.R.drawable.ic_btn_speak_now);
        row.addView(mark,d(36),d(36));
        spacer(row,10);
        TextView title=txt(search?"Голосовой поиск":"Голосовой ввод",19,ink,true);
        title.setMaxLines(2);
        grow(row,title,WRAP);
        row.addView(glyph("close","Закрыть без передачи",sub,panelColor,this::finish),d(48),d(48));
        add(body,row,WRAP,0);
        String description=source==null?"Запрос без указания приложения":
            (!search && !delivery.deferred()?"Получатель":"Запрос от")+" · "+source;
        TextView recipient=txt(description,13,sub,false);
        recipient.setTextDirection(View.TEXT_DIRECTION_LTR);
        add(body,recipient,WRAP,4);
        body.setFilterTouchesWhenObscured(true);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (isFinishing())return;
        Configuration c=getResources().getConfiguration();
        int width=Math.min(520, Math.max(220,c.screenWidthDp-24));
        getWindow().setLayout(d(width), WindowManager.LayoutParams.WRAP_CONTENT);
        if (c.screenWidthDp<600 && c.orientation==Configuration.ORIENTATION_PORTRAIT) {
            getWindow().setGravity(Gravity.BOTTOM);
            WindowManager.LayoutParams params=getWindow().getAttributes();
            params.y=d(12);
            getWindow().setAttributes(params);
        }
        setFinishOnTouchOutside(true);
    }

    @Override void microphone() {
        if (permissionStart.waiting() || !visible || !canCapture()) return;
        if (Prefs.option(this,"asked",false)
                && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            // A trip to Settings is not a permission result. Require another tap on return.
            super.microphone();
            return;
        }
        permissionStart.begin();
        try { super.microphone(); }
        catch (RuntimeException denied) {
            permissionStart.clear();
            notifyUser("Не удалось запросить доступ к микрофону");
        }
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] grants) {
        super.onRequestPermissionsResult(code,names,grants);
        if (code!=10 || !permissionStart.waiting()) return;
        boolean granted=names.length==1 && grants.length==1 && Manifest.permission.RECORD_AUDIO.equals(names[0])
            && grants[0]==PackageManager.PERMISSION_GRANTED && permission();
        permissionStart.result(granted);
        if (!granted) notifyUser("Доступ к микрофону не предоставлен. Можно ввести текст вручную.");
        else resumeAfterPermission();
    }
    private void resumeAfterPermission() {
        if (permissionStart.take(visible && hasWindowFocus() && !isFinishing(),permission())
            && canCapture()) afterRequestPermission();
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && visible) resumeAfterPermission();
    }
    @Override protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        visible=true;
        resumeAfterPermission();
    }
    @Override protected void onPause() {
        visible=false;
        if (!permissionStart.waiting() || isFinishing()) permissionStart.clear();
        if (choice!=null) choice.dismiss();
        super.onPause();
    }
    private void notifyUser(String text) {
        if (visible && !isFinishing()) {
            hint(text);
            Toast.makeText(this,text,Toast.LENGTH_LONG).show();
        }
    }

    void confirm(String text,boolean unverified) {
        if (!visible || isFinishing() || complete || choice!=null) return;
        if (!canCapture()) { notifyUser("Передача запрещена настройками приватности");return; }
        if (text==null || text.trim().isEmpty()) { notifyUser("Введите текст");return; }
        if (text.length()>12000) { notifyUser("Сократите текст до 12 000 знаков");return; }
        if (!search) {
            if (delivery.deferred() || unverified) {
                review("Передать текст?",(delivery.deferred()?"Запрос от · ":"Получатель · ")+source,
                    text,"Передать",unverified,()->deliver(text,null));
            } else deliver(text,null);
            return;
        }
        List<VoiceSearchTarget> targets=new ArrayList<>();
        for(VoiceSearchTarget target:VoiceSearchTarget.available(this)) if(target.allowed(this))targets.add(target);
        if (targets.isEmpty()) { notifyUser("Нет доступного приложения для веб-поиска");return; }
        if (targets.size()==1) {reviewSearch(targets.get(0),text,unverified);return;}
        String[] names=new String[targets.size()];
        for(int i=0;i<names.length;i++)names[i]=describe(targets.get(i));
        show(new AlertDialog.Builder(this).setTitle("Где искать?").setItems(names,(dialog,index)->{
            dialog.dismiss();
            reviewSearch(targets.get(index),text,unverified);
        }).setNegativeButton("Отмена",null).create());
    }
    private String describe(VoiceSearchTarget target) { return target.label()+"\n"+target.recipient(); }
    private void reviewSearch(VoiceSearchTarget target,String text,boolean unverified) {
        review("Искать в интернете?",describe(target),text,"Искать",unverified,()->deliver(text,target));
    }
    private void review(String title,String recipient,String text,String action,boolean unverified,Runnable ok) {
        String warning=unverified?"Запись проверена не полностью. Сверьте текст.\n\n":"";
        AlertDialog confirm=new AlertDialog.Builder(this).setTitle(title)
            .setMessage(warning+recipient+"\n\n"+text)
            .setNegativeButton("Отмена",null).setPositiveButton(action,(d,i)->ok.run()).create();
        show(confirm);
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }
    private void show(AlertDialog dialog) {
        choice=dialog;
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d->{if(choice==d)choice=null;});
        dialog.show();
    }
    private void deliver(String text,VoiceSearchTarget target) {
        if (!visible || isFinishing() || complete) return;
        if (!canCapture()) {notifyUser("Получатель недоступен");return;}
        String error=target==null?delivery.send(this,text):target.send(this,text);
        if (!error.isEmpty()) {notifyUser(error);return;}
        complete=true;
        // PendingIntent and web search have no parallel Activity result.
        finish();
    }
}
