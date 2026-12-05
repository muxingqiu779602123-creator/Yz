package com.midashcam.app;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.Locale;

/** In-page local MP4 player with a dedicated decoding surface and explicit file descriptor. */
final class ReplayPanel extends LinearLayout implements TextureView.SurfaceTextureListener {
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final TextureView video;
    private final TextView heading,info,time;
    private final SeekBar seek;
    private final Button toggle,back,forward;
    private final Runnable onClose;
    private final Runnable onNext,onPrevious;
    private MediaPlayer mp;
    private Surface surface;
    private File file;
    private Uri uri;
    private boolean prepared,dragging,closed=true;
    private int retries,videoW,videoH;
    private final Runnable progress=new Runnable(){public void run(){
        if(closed)return;
        if(prepared&&mp!=null&&!dragging)try{int at=mp.getCurrentPosition();seek.setProgress(at);time.setText(format(at)+" / "+format(mp.getDuration()));}catch(IllegalStateException ignored){}
        ui.postDelayed(this,250);
    }};
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private Button button(String x){Button b=new Button(getContext());b.setText(x);b.setAllCaps(false);b.setMinHeight(dp(40));b.setMinimumHeight(dp(40));b.setTextSize(13);return b;}
    private TextView label(String x,int size){TextView t=new TextView(getContext());t.setText(x);t.setTextColor(0xfff1f6f5);t.setTextSize(size);t.setPadding(dp(6),dp(3),dp(6),dp(3));return t;}
    ReplayPanel(Context context,Runnable close,Runnable previous,Runnable next){
        super(context);onClose=close;onPrevious=previous;onNext=next;setOrientation(VERTICAL);setBackgroundColor(0xff060808);
        LinearLayout top=new LinearLayout(context);top.setOrientation(HORIZONTAL);heading=label("录像回看",13);heading.setMaxLines(2);top.addView(heading,new LayoutParams(0,-2,1));Button live=button("返回取景");top.addView(live);live.setOnClickListener(v->onClose.run());addView(top);
        video=new TextureView(context);video.setSurfaceTextureListener(this);addView(video,new LayoutParams(-1,0,1));
        info=label("",12);addView(info);time=label("00:00 / 00:00",13);addView(time);
        seek=new SeekBar(context);seek.setMax(1);addView(seek,new LayoutParams(-1,-2));
        LinearLayout buttons=new LinearLayout(context);buttons.setOrientation(HORIZONTAL);
        back=button("上一段");toggle=button("播放");forward=button("下一段");
        buttons.addView(back,new LayoutParams(0,-2,1));buttons.addView(toggle,new LayoutParams(0,-2,1));buttons.addView(forward,new LayoutParams(0,-2,1));addView(buttons);
        back.setOnClickListener(v->onPrevious.run());forward.setOnClickListener(v->onNext.run());
        toggle.setOnClickListener(v->{if(mp==null||!prepared){if(!closed){retries=0;openDecoder();}return;}try{if(mp.isPlaying()){mp.pause();toggle.setText("播放");}else{if(mp.getCurrentPosition()>=mp.getDuration()-100)mp.seekTo(0);mp.start();toggle.setText("暂停");}}catch(IllegalStateException e){error("播放状态异常，可重试");}});
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;}
            public void onProgressChanged(SeekBar s,int p,boolean user){if(user&&prepared&&mp!=null)try{time.setText(format(p)+" / "+format(mp.getDuration()));}catch(IllegalStateException ignored){}}
            public void onStopTrackingTouch(SeekBar s){if(prepared&&mp!=null)try{mp.seekTo(s.getProgress(),MediaPlayer.SEEK_CLOSEST);}catch(IllegalStateException ignored){}dragging=false;}
        });
        setVisibility(GONE);
    }
    static String format(int ms){int t=Math.max(ms,0)/1000;return String.format(Locale.US,"%02d:%02d",t/60,t%60);}
    boolean showing(){return !closed;}
    File current(){return file;}
    void open(File f){start(f,null,f.getName());}
    void open(Uri u){start(null,u,"从系统文件打开的视频");}
    private void start(File f,Uri u,String title){
        close();file=f;uri=u;closed=false;retries=0;Clips.setBusy(f);heading.setText(title);
        setVisibility(VISIBLE);back.setEnabled(f!=null);forward.setEnabled(f!=null);info.setText("正在读取已保存的视频…");
        time.setText("00:00 / 00:00");seek.setProgress(0);seek.setEnabled(false);toggle.setText("读取中");toggle.setEnabled(false);
        if(video.isAvailable()){if(surface==null)surface=new Surface(video.getSurfaceTexture());openDecoder();}
        ui.post(progress);
    }
    private void openDecoder(){
        if(closed||surface==null||!surface.isValid())return;
        releaseDecoder();prepared=false;seek.setEnabled(false);toggle.setText("读取中");toggle.setEnabled(false);
        try{
            MediaPlayer p=new MediaPlayer();mp=p;
            if(file!=null){try(FileInputStream input=new FileInputStream(file)){p.setDataSource(input.getFD());}}
            else p.setDataSource(getContext(),uri);
            p.setSurface(surface);p.setScreenOnWhilePlaying(false);
            p.setOnVideoSizeChangedListener((q,vw,vh)->{if(q==mp){videoW=vw;videoH=vh;fit();}});
            p.setOnPreparedListener(q->{if(closed||q!=mp)return;prepared=true;videoW=q.getVideoWidth();videoH=q.getVideoHeight();fit();int dur=q.getDuration();if(dur<=0||videoW<=0||videoH<=0){retryOrError("文件缺少有效视频或时长");return;}seek.setMax(dur);seek.setEnabled(true);toggle.setEnabled(true);info.setText("已保存视频 · "+videoW+"×"+videoH+" · "+format(dur));try{q.start();toggle.setText("暂停");}catch(IllegalStateException e){retryOrError("无法启动解码");}});
            p.setOnCompletionListener(q->{if(q==mp){toggle.setText("重播");seek.setProgress(seek.getMax());time.setText(format(seek.getMax())+" / "+format(seek.getMax()));}});
            p.setOnErrorListener((q,what,extra)->{if(q==mp)retryOrError("解码错误 "+what+" / "+extra);return true;});
            p.prepareAsync();
        }catch(Exception e){retryOrError("读取失败："+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage()));}
    }
    private void retryOrError(String msg){
        releaseDecoder();if(closed)return;
        if(retries++<2){info.setText("正在重试读取视频…");ui.postDelayed(()->{if(!closed&&mp==null)openDecoder();},700);}
        else error(msg+"；请尝试其他片段或重新录像");
    }
    private void error(String msg){releaseDecoder();info.setText(msg);toggle.setEnabled(true);toggle.setText("重试");seek.setEnabled(false);}
    private void fit(){
        if(videoW<=0||videoH<=0||video.getWidth()==0||video.getHeight()==0)return;
        float vw=video.getWidth(),vh=video.getHeight(),scale=Math.min(vw/videoW,vh/videoH);
        Matrix transform=new Matrix();transform.setScale(videoW*scale/vw,videoH*scale/vh,vw/2,vh/2);video.setTransform(transform);
    }
    private void releaseDecoder(){MediaPlayer p=mp;mp=null;prepared=false;if(p!=null){try{p.release();}catch(RuntimeException ignored){}}}
    void close(){
        closed=true;ui.removeCallbacksAndMessages(null);releaseDecoder();Clips.setBusy(null);file=null;uri=null;setVisibility(GONE);
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture t,int width,int height){if(surface!=null)surface.release();surface=new Surface(t);if(!closed)openDecoder();}
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t,int width,int height){fit();}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t){releaseDecoder();if(surface!=null)surface.release();surface=null;return true;}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t){}
}
