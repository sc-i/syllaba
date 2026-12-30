package ru.stormcage.syllaba;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Build;
import android.provider.Settings;
import android.view.inputmethod.*;
import java.util.ArrayList;

/** Read-only snapshot. No AudioRecord, IME changes, client IDs or stored hardware inventory. */
final class InputStatus {
    static String abi(String[] candidates, boolean is64) {
        for (String code : candidates) {
            if (is64 ? "arm64-v8a".equals(code) || "x86_64".equals(code)
                    : "armeabi-v7a".equals(code) || "x86".equals(code)) return code;
        }
        return "";
    }
    static String abi() { return abi(Build.SUPPORTED_ABIS, android.os.Process.is64Bit()); }
    static String check(String abi, Languages.Pack pack, long free, long needed) {
        if (abi.isEmpty()) return "Эта сборка не поддерживает архитектуру устройства";
        if (pack==null) return "Нужен проверенный языковой пакет";
        if (free<needed) return "Не хватает места для распаковки модели";
        return "";
    }
    static String microphone(Context c) {
        if (!c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_MICROPHONE))
            return "Android не сообщает о наличии микрофона";
        if (c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
            return "Нужен доступ к микрофону";
        AudioManager audio=c.getSystemService(AudioManager.class);
        if (audio==null) return "Служба звука недоступна";
        try {
            int mode=audio.getMode();
            if (mode==AudioManager.MODE_IN_CALL || mode==AudioManager.MODE_IN_COMMUNICATION)
                return "Активен звонок или голосовая связь. Микрофон может быть занят";
            if (audio.isMicrophoneMute()) return "Микрофон отключён в системе";
        } catch (SecurityException ignored) {
            return "Android не сообщает состояние микрофона";
        }
        return "";
    }
    private static String label(Context c, InputMethodInfo ime) {
        PackageManager manager=c.getPackageManager();
        String name=ime.loadLabel(manager).toString();
        try {
            String version=manager.getPackageInfo(ime.getPackageName(),0).versionName;
            if (version!=null && !version.isEmpty()) name+=" · "+version;
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {}
        return name;
    }
    static final class Keyboards {
        String current="Android не сообщает о выборе";
        boolean enabled, voice;
        final ArrayList<String> others=new ArrayList<>();
        Keyboards(Context context) {
            InputMethodManager manager=context.getSystemService(InputMethodManager.class);
            if (manager==null) return;
            String selected=null;
            try {
                selected=Settings.Secure.getString(context.getContentResolver(),Settings.Secure.DEFAULT_INPUT_METHOD);
            } catch (SecurityException ignored) {}
            ComponentName chosen=selected==null?null:ComponentName.unflattenFromString(selected);
            for (InputMethodInfo ime:manager.getEnabledInputMethodList()) {
                String name=label(context,ime);
                if (ime.getComponent().equals(chosen)) current=name;
                if (!ime.getPackageName().equals(context.getPackageName())) {
                    others.add(name);
                    continue;
                }
                enabled=true;
                for (InputMethodSubtype subtype:manager.getEnabledInputMethodSubtypeList(ime,true))
                    if ("voice".equalsIgnoreCase(subtype.getMode())) voice=true;
            }
        }
    }
    static String handler(Context c) {
        try {
            ComponentName component=new ComponentName(c,VoiceService.class);
            if (!c.getPackageManager().getServiceInfo(component,0).enabled) return "Служба Syllaba отключена";
            String id=Settings.Secure.getString(c.getContentResolver(),"voice_recognition_service");
            if (id==null || id.isEmpty()) return "Android не сообщает выбранную службу";
            return component.equals(ComponentName.unflattenFromString(id)) ? "В Android выбрана Syllaba" :
                "В Android выбрана другая служба";
        } catch (PackageManager.NameNotFoundException disabled) {
            return "Служба Syllaba недоступна";
        } catch (SecurityException restricted) {
            return "Android скрыл состояние службы";
        }
    }
    private InputStatus() {}
}
