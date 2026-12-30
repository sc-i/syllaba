package ru.stormcage.syllaba;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.function.BooleanSupplier;

/** One private history dialog, on the main thread. A seek alone never starts audio. */
final class HistoryPlayer {
    private final Context context;
    private final File file;
    private final BooleanSupplier allowed;
    private final HistoryWave wave;
    private final TextView elapsed;
    private final Button back,forward;
    private final ImageButton play;
    private final AudioManager audio;
    private final AudioAttributes attributes;
    private AudioFocusRequest focus;
    private boolean listening;
    private MediaPlayer player;
    private boolean ready,requested,dragging,closed;
    private int seeking=-1;
    private final Runnable tick=this::update;
    private final BroadcastReceiver unplugged=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent intent){ pause(); }
    };

    HistoryPlayer(Context c,LinearLayout content,File file,float[] peaks,int durationMs,BooleanSupplier allowed) {
        context=c;
        this.file=file;
        this.allowed=allowed;
        audio=c.getSystemService(AudioManager.class);
        AudioAttributes.Builder sound=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH);
        if(Build.VERSION.SDK_INT>=29) sound.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE);
        attributes=sound.build();

        LinearLayout panel=new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Design.shape(Design.surfaceAlt(c),22,c));
        panel.setPadding(dp(12),dp(6),dp(12),dp(12));
        LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(-1,-2);
        layout.topMargin=dp(10);
        content.addView(panel,layout);
        wave=new HistoryWave(c,peaks,durationMs);
        panel.addView(wave,-1,dp(62));
        LinearLayout times=row(panel);
        elapsed=clock(times,0,true);
        clock(times,wave.getMax(),false);
        LinearLayout controls=row(panel);
        back=jump(controls,-5000);
        play=new ImageButton(c);
        play.setBackground(Design.ripple(c,Design.accent(c),28));
        play.setColorFilter(Design.onAccent(c));
        play.setScaleType(ImageButton.ScaleType.FIT_CENTER);
        play.setPadding(dp(12),dp(12),dp(12),dp(12));
        play.setOnClickListener(v->toggle());
        controls.addView(play,dp(54),dp(54));
        forward=jump(controls,5000);
        wave.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar){ dragging=true; }
            public void onStopTrackingTouch(SeekBar bar){ dragging=false; seek(); }
            public void onProgressChanged(SeekBar bar,int ms,boolean user){
                position();
                if(user && !dragging) seek();
            }
        });
        wave.setOnKeyListener((v,key,event)->{
            if(key!=KeyEvent.KEYCODE_SPACE && key!=KeyEvent.KEYCODE_ENTER && key!=KeyEvent.KEYCODE_DPAD_CENTER)
                return false;
            if(event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled()) toggle();
            return true;
        });
        position();
    }

    private int dp(int n){return Design.dp(context,n);}
    private LinearLayout row(LinearLayout panel){
        LinearLayout row=new LinearLayout(context);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(row,-1,-2);
        return row;
    }
    private TextView clock(LinearLayout row,int ms,boolean current){
        TextView label=Design.label(context,wave.time(ms),14,
            current?Design.accent(context):Design.muted(context),current);
        label.setGravity(current?Gravity.LEFT:Gravity.RIGHT);
        label.setFontFeatureSettings("tnum");
        label.setPadding(dp(8),0,dp(8),dp(4));
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        return label;
    }
    private Button jump(LinearLayout row,int delta){
        Button button=new Button(context,null,android.R.attr.borderlessButtonStyle);
        button.setText(delta<0?"−5 с":"+5 с");
        button.setContentDescription(delta<0?"Назад на 5 секунд":"Вперёд на 5 секунд");
        button.setAllCaps(false);
        button.setTextColor(Design.accent(context));
        button.setPadding(0,0,0,0);
        button.setSingleLine(true);
        button.setAutoSizeTextTypeUniformWithConfiguration(11,16,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        button.setOnClickListener(v->{
            if(closed) return;
            wave.setProgress(wave.getProgress()+delta);
            seek();
        });
        row.addView(button,new LinearLayout.LayoutParams(0,dp(52),1));
        return button;
    }
    private void icon(){
        String label=requested?"Пауза":wave.getProgress()==0?"Воспроизвести":
            wave.getProgress()==wave.getMax()?"Воспроизвести снова":"Продолжить воспроизведение";
        if(label.equals(play.getContentDescription())) return;
        play.setContentDescription(label);
        play.setImageResource(requested?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play);
    }
    private void position(){
        String text=wave.time(wave.getProgress());
        if(!text.contentEquals(elapsed.getText())) elapsed.setText(text);
        back.setEnabled(!closed && wave.getProgress()>0);
        forward.setEnabled(!closed && wave.getProgress()<wave.getMax());
        back.setAlpha(back.isEnabled()?1f:.38f);
        forward.setAlpha(forward.isEnabled()?1f:.38f);
        if(!requested) icon();
    }

    private boolean available(){
        if(closed) return false;
        if(wave.isAttachedToWindow() && allowed.getAsBoolean()) return true;
        stop();
        return false;
    }
    private void toggle(){
        if(requested){ pause(); return; }
        if(!available()) return;
        if(wave.getProgress()==wave.getMax()) wave.setProgress(0);
        // A headset can disconnect while prepareAsync or the initial seek is still pending.
        IntentFilter filter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        try {
            if(Build.VERSION.SDK_INT>=33) context.registerReceiver(unplugged,filter,Context.RECEIVER_NOT_EXPORTED);
            else context.registerReceiver(unplugged,filter);
            listening=true;
        } catch(RuntimeException e){ failed(); return; }
        requested=true;
        icon();
        if(player!=null){ seek(); return; }
        try(FileInputStream input=new FileInputStream(file)){
            player=new MediaPlayer();
            player.setAudioAttributes(attributes);
            player.setDataSource(input.getFD());
            player.setOnPreparedListener(mp->{
                if(mp==player){ ready=true; seek(); }
            });
            player.setOnSeekCompleteListener(mp->{
                if(mp!=player) return;
                int target=seeking;
                seeking=-1;
                if(target!=wave.getProgress()) seek();
                else start();
            });
            player.setOnCompletionListener(mp->{if(mp==player) finish();});
            player.setOnErrorListener((mp,what,extra)->{if(mp==player) failed();return true;});
            player.prepareAsync();
        } catch(IOException|RuntimeException e){ failed(); }
    }

    // Keep at most one asynchronous seek in flight. A later jump supersedes its target.
    private void seek(){
        if(!ready || dragging || seeking>=0 || !available()) return;
        int target=wave.getProgress();
        if(target==wave.getMax()){ finish(); return; }
        try {
            if(target==player.getCurrentPosition()){ start(); return; }
            seeking=target;
            player.seekTo(target,MediaPlayer.SEEK_CLOSEST);
        } catch(RuntimeException e){ failed(); }
    }
    private void start(){
        if(!requested || dragging || focus!=null || !available()) return;
        try {
            MediaPlayer active=player;
            focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes).setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(change->{if(change<0 && player==active) pause();}).build();
            if(audio==null || audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){
                focus=null;
                pause();
                Toast.makeText(context,"Звук занят. Попробуйте ещё раз.",Toast.LENGTH_SHORT).show();
                return;
            }
            player.start();
            wave.postDelayed(tick,120);
        } catch(RuntimeException e){ failed(); }
    }
    private void update(){
        if(focus==null || !available()) return;
        try {
            if(!dragging && seeking<0) wave.setProgress(player.getCurrentPosition());
            wave.postDelayed(tick,120);
        } catch(RuntimeException e){ failed(); }
    }
    private void silence(){
        requested=false;
        wave.removeCallbacks(tick);
        if(listening){context.unregisterReceiver(unplugged);listening=false;}
        if(focus!=null){audio.abandonAudioFocusRequest(focus);focus=null;}
        icon();
    }
    private void pause(){
        if(!requested) return;
        try {
            if(focus!=null){
                player.pause();
                if(!dragging && seeking<0) wave.setProgress(player.getCurrentPosition());
            }
            silence();
        } catch(RuntimeException e){ failed(); }
    }
    private void release(){
        MediaPlayer old=player;
        player=null;
        ready=false;
        seeking=-1;
        if(old!=null) old.release();
        silence();
    }
    private void failed(){
        stop();
        Toast.makeText(context,"Не удалось воспроизвести запись.",Toast.LENGTH_SHORT).show();
    }
    private void finish(){ release(); wave.setProgress(wave.getMax()); }
    void stop(){ release(); wave.setProgress(0); }
    void close(){
        if(closed) return;
        closed=true;
        stop();
        position();
        play.setEnabled(false);
        wave.setEnabled(false);
    }
}
