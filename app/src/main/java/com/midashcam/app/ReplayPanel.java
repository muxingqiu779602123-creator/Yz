package com.midashcam.app;
import android.content.Context;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.Locale;

/** SurfaceView playback, media operations isolated from the UI thread. */
final class ReplayPanel extends FrameLayout implements SurfaceHolder.Callback {
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final HandlerThread worker=new HandlerThread("ride-playback");
    private final Handler media;
    private final SurfaceView video;
    private final LinearLayout controls;
    private final TextView heading,info,time;
    private final SeekBar seek;
    private final Button toggle,back,forward;
    private final Runnable onClose;
    private MediaPlayer mp; // media thread only
    private volatile boolean closed=true,prepared,dragging;
    private volatile int generation,duration,position,videoW,videoH;
    private volatile boolean playing;
    private File file;private Uri uri;
    private Surface output;
    private int resumePosition;
    private boolean resumePlaying=true;
    private final Runnable pulse=new Runnable(){public void run(){
        if(closed)return;
        int id=generation;
        media.post(()->{if(id==generation&&mp!=null&&prepared)try{position=mp.getCurrentPosition();playing=mp.isPlaying();}catch(RuntimeException ignored){}});
        if(!dragging){seek.setProgress(Math.min(position,Math.max(duration,1)));time.setText(format(position)+" / "+format(duration));}
        ui.postDelayed(this,500);
    }};
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private Button button(String x){Button b=new Button(getContext());b.setText(x);b.setAllCaps(false);b.setMinHeight(dp(38));b.setMinimumHeight(dp(38));b.setTextSize(12);b.setTextColor(0xfff1f6f5);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff263b39));return b;}
    private TextView label(String x,int size){TextView t=new TextView(getContext());t.setText(x);t.setTextColor(0xfff1f6f5);t.setTextSize(size);t.setPadding(dp(4),dp(2),dp(4),dp(2));return t;}
    ReplayPanel(Context context,Runnable close,Runnable previous,Runnable next){
        super(context);onClose=close;worker.start();media=new Handler(worker.getLooper());setBackgroundColor(0xff050707);
        video=new SurfaceView(context);video.getHolder().addCallback(this);
        addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        controls=new LinearLayout(context);controls.setOrientation(LinearLayout.VERTICAL);
        heading=label("录像回看",12);heading.setMaxLines(2);controls.addView(heading);
        info=label("",11);info.setMaxLines(3);controls.addView(info);
        time=label("00:00 / 00:00",12);controls.addView(time);
        seek=new SeekBar(context);seek.setMax(1);controls.addView(seek,new LinearLayout.LayoutParams(-1,dp(34)));
        toggle=button("暂停");controls.addView(toggle);
        LinearLayout row=new LinearLayout(context);row.setOrientation(LinearLayout.VERTICAL);back=button("上一段");forward=button("下一段");row.addView(back,new LinearLayout.LayoutParams(-1,-2));row.addView(forward,new LinearLayout.LayoutParams(-1,-2));controls.addView(row);
        Button live=button("返回取景");controls.addView(live);live.setOnClickListener(v->onClose.run());
        back.setOnClickListener(v->previous.run());forward.setOnClickListener(v->next.run());
        toggle.setOnClickListener(v->{
            int id=generation;
            if(!prepared){openDecoder();return;}
            media.post(()->{if(id!=generation||mp==null||!prepared)return;try{
                if(mp.isPlaying()){mp.pause();playing=false;}else{if(mp.getCurrentPosition()>=mp.getDuration()-100)mp.seekTo(0,MediaPlayer.SEEK_PREVIOUS_SYNC);mp.start();playing=true;}
                ui.post(()->{if(id==generation)toggle.setText(playing?"暂停":"播放");});
            }catch(RuntimeException e){postError(id,"播放失败，可重试");}});
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;}
            public void onProgressChanged(SeekBar s,int p,boolean user){if(user)time.setText(format(p)+" / "+format(duration));}
            public void onStopTrackingTouch(SeekBar s){
                int p=s.getProgress(),id=generation;position=p;
                media.post(()->{if(id==generation&&mp!=null&&prepared)try{mp.seekTo(p,MediaPlayer.SEEK_CLOSEST_SYNC);}catch(RuntimeException ignored){}});
                dragging=false;
            }
        });
        setVisibility(GONE);controls.setVisibility(GONE);
    }
    View controls(){return controls;}
    static String format(int ms){int t=Math.max(ms,0)/1000;return String.format(Locale.US,"%02d:%02d",t/60,t%60);}
    boolean showing(){return !closed;}
    File current(){return file;}
    void open(File f){start(f,null,f.getName());}
    void open(Uri u){start(null,u,"系统视频");}
    private void start(File f,Uri u,String title){
        close();file=f;uri=u;closed=false;resumePosition=0;resumePlaying=true;Clips.setBusy(f);heading.setText(title);
        info.setText("读取已保存的视频…");time.setText("00:00 / 00:00");seek.setProgress(0);seek.setEnabled(false);
        toggle.setText("读取中");toggle.setEnabled(false);back.setEnabled(f!=null);forward.setEnabled(f!=null);
        setVisibility(VISIBLE);controls.setVisibility(VISIBLE);if(output!=null&&output.isValid())openDecoder();ui.post(pulse);
    }
    private void openDecoder(){
        if(closed||output==null||!output.isValid())return;
        int id=++generation;Surface target=output;File f=file;Uri u=uri;
        final int restore=resumePosition;final boolean autoplay=resumePlaying;
        prepared=false;playing=false;position=restore;duration=0;toggle.setEnabled(false);seek.setEnabled(false);toggle.setText("读取中");
        media.post(()->{
            release();if(id!=generation||closed)return;
            try{
                MediaPlayer p=new MediaPlayer();mp=p;
                if(f!=null){try(FileInputStream in=new FileInputStream(f)){p.setDataSource(in.getFD());}}else p.setDataSource(getContext(),u);
                p.setSurface(target);p.setScreenOnWhilePlaying(false);
                p.setOnVideoSizeChangedListener((q,x,y)->{if(id==generation&&q==mp){videoW=x;videoH=y;ui.post(()->{if(id==generation)fit();});}});
                p.setOnPreparedListener(q->{if(id!=generation||q!=mp||closed)return;
                    try{
                        duration=q.getDuration();videoW=q.getVideoWidth();videoH=q.getVideoHeight();
                        if(duration<=0)throw new IllegalStateException("没有有效视频时长");
                        prepared=true;if(restore>0)q.seekTo(Math.min(restore,Math.max(0,duration-1)),MediaPlayer.SEEK_CLOSEST_SYNC);if(autoplay)q.start();playing=autoplay;
                        ui.post(()->{if(id!=generation)return;fit();seek.setMax(duration);seek.setProgress(Math.min(restore,duration));seek.setEnabled(true);toggle.setEnabled(true);toggle.setText(playing?"暂停":"播放");info.setText("已保存 · "+videoW+"×"+videoH);});
                    }catch(RuntimeException e){postError(id,"无法启动视频解码");}
                });
                p.setOnCompletionListener(q->{if(id==generation&&q==mp){playing=false;position=duration;ui.post(()->{if(id==generation)toggle.setText("重播");});}});
                p.setOnErrorListener((q,what,extra)->{if(q==mp&&id==generation)postError(id,"解码错误 "+what+" / "+extra);return true;});
                p.prepareAsync();
            }catch(Exception e){postError(id,"读取失败："+e.getClass().getSimpleName());}
        });
    }
    private void postError(int id,String msg){
        if(id!=generation)return;release();prepared=false;playing=false;
        ui.post(()->{if(id!=generation||closed)return;info.setText(msg+"；可重试或换片段");toggle.setText("重试");toggle.setEnabled(true);seek.setEnabled(false);});
    }
    private void fit(){
        if(videoW<=0||videoH<=0||getWidth()==0||getHeight()==0)return;
        float scale=Math.min(getWidth()/(float)videoW,getHeight()/(float)videoH);
        int vw=Math.max(1,Math.round(videoW*scale)),vh=Math.max(1,Math.round(videoH*scale));
        FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)video.getLayoutParams();
        if(p.width!=vw||p.height!=vh){p.width=vw;p.height=vh;p.gravity=Gravity.CENTER;video.setLayoutParams(p);}
    }
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){super.onSizeChanged(w,h,ow,oh);fit();}
    private void release(){MediaPlayer p=mp;mp=null;if(p!=null)try{p.release();}catch(RuntimeException ignored){}}
    void close(){
        closed=true;++generation;prepared=false;playing=false;dragging=false;ui.removeCallbacksAndMessages(null);media.post(this::release);
        Clips.setBusy(null);file=null;uri=null;setVisibility(GONE);controls.setVisibility(GONE);
    }
    void dispose(){close();media.post(worker::quitSafely);}
    @Override public void surfaceCreated(SurfaceHolder holder){output=holder.getSurface();if(!closed)openDecoder();}
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int w,int h){output=holder.getSurface();}
    @Override public void surfaceDestroyed(SurfaceHolder holder){if(!closed){resumePosition=position;resumePlaying=playing;}output=null;++generation;prepared=false;media.post(this::release);}
}
