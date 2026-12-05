package com.xuanzhi.sleep;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.os.*;
import org.json.*;
import java.io.*;
import java.util.*;

public class MonitorService extends Service {
    static final String START="sleep.START",STOP="sleep.STOP";
    static volatile boolean active,stopping;
    static volatile long startedAt,observedMs,suspectMs;
    static volatile int events;
    static volatile double level=-90,peak=-90;
    static volatile String status="待机";
    static volatile File currentDir;
    private volatile boolean stop;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private Thread worker;
    private PowerManager.WakeLock wake;
    private static final String CHANNEL="sleep_capture";
    @Override public void onCreate(){super.onCreate();getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"睡眠声音监测",NotificationManager.IMPORTANCE_LOW));}
    @Override public int onStartCommand(Intent i,int flags,int id){
        if(i==null){stopSelf();return START_NOT_STICKY;}
        if(STOP.equals(i.getAction())){stop=true;stopping=true;status="正在保存报告";return START_NOT_STICKY;}
        if(!START.equals(i.getAction())||active)return START_NOT_STICKY;
        stop=false;active=true;stopping=false;startedAt=SystemClock.elapsedRealtime();observedMs=0;suspectMs=0;events=0;level=-90;peak=-90;status="正在启动麦克风";currentDir=null;
        try{
            startForeground(51,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"SleepMonitor:audio");wake.acquire();
        }catch(Exception e){status="启动失败："+e.getClass().getSimpleName();active=false;if(wake!=null&&wake.isHeld())wake.release();stopSelf();return START_NOT_STICKY;}
        int sensitivity=Math.max(0,Math.min(2,i.getIntExtra("sensitivity",1)));boolean save=i.getBooleanExtra("save",true);
        worker=new Thread(()->capture(sensitivity,save),"sleep-audio");worker.start();return START_NOT_STICKY;
    }
    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent end=PendingIntent.getService(this,1,new Intent(this,MonitorService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.moon).setContentTitle("睡眠监测 · 麦克风使用中").setContentText(status+" · 疑似鼾声 "+events+" 组").setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).setWhen(System.currentTimeMillis()-(SystemClock.elapsedRealtime()-startedAt)).setUsesChronometer(true).setContentIntent(open).addAction(new Notification.Action.Builder(null,"结束监测",end).build()).build();
    }
    private void capture(int sensitivity,boolean save){
        AudioRecord audio=null;Night n=null;String finalStatus="监测结束";boolean complete=false;
        try{
            File root=Store.root(this);long wall=System.currentTimeMillis();File dir=new File(root,String.format(Locale.US,"%013d-%s",wall,UUID.randomUUID().toString().substring(0,6)));
            if(!dir.mkdirs())throw new IOException("目录不可用");currentDir=dir;
            n=new Night(dir,wall,sensitivity,save,Store.used(this));n.report(false,"正在监测");
            int min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if(min<=0)throw new IOException("麦克风参数不可用");
            audio=new AudioRecord(MediaRecorder.AudioSource.MIC,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(min*2,32000));
            if(audio.getState()!=AudioRecord.STATE_INITIALIZED)throw new IOException("麦克风初始化失败");
            audio.startRecording();
            if(audio.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("麦克风不可录制");
            status="声音监测中";
            short[] frame=new short[4000];int pos=0;long last=SystemClock.elapsedRealtime();int silent=0;
            while(!stop&&SystemClock.elapsedRealtime()-startedAt<14*3600000L){
                int read=audio.read(frame,pos,frame.length-pos,AudioRecord.READ_BLOCKING);
                if(read<0)throw new IOException("麦克风读取错误 "+read);
                if(read==0){SystemClock.sleep(10);continue;}
                pos+=read;if(pos<frame.length)continue;pos=0;
                long offset=SystemClock.elapsedRealtime()-startedAt;
                SnoreDetector.Result result=n.detector.analyze(frame);level=result.db;peak=Math.max(peak,level);
                observedMs+=250;
                if(result.db<-95)silent++;else silent=0;
                if(silent>=80)status="输入近乎静音，请检查麦克风";
                else status="声音监测中";
                n.accept(frame,result,offset);
                long now=SystemClock.elapsedRealtime();
                if(now-last>=15000){n.report(false,status);last=now;ui.post(()->{if(active)getSystemService(NotificationManager.class).notify(51,notification());});}
            }
            complete=true;finalStatus=stop?"监测结束":"已达到14小时监测上限";
        }catch(Exception e){finalStatus="监测中断："+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());}
        finally{
            if(audio!=null){try{audio.stop();}catch(Exception ignored){}audio.release();}
            if(n!=null){try{n.endEvent();n.report(complete,finalStatus);}catch(Exception e){finalStatus+="；报告保存失败";}}
            String end=finalStatus;
            ui.post(()->{status=end;stopping=false;active=false;currentDir=null;if(wake!=null&&wake.isHeld())wake.release();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();});
        }
    }
    private final class Night{
        final File dir;final long wall;final int sensitivity;final boolean save;
        final SnoreDetector detector;final JSONArray clips=new JSONArray();
        final long[] bins=new long[84]; // 10-minute buckets, maximum 14h
        final ArrayDeque<short[]> pre=new ArrayDeque<>();
        final long storageLimit=256L*1024*1024;
        long totalUsed,clipStart,eventStart,eventMs;
        double eventPeak=-100;
        int streak,quiet,clipIndex;
        boolean inEvent,limited;
        Store.Wav wav;File wavTemp;
        Night(File d,long w,int s,boolean save,long used){dir=d;wall=w;sensitivity=s;this.save=save;totalUsed=used;detector=new SnoreDetector(s);}
        void accept(short[] frame,SnoreDetector.Result r,long offset)throws Exception{
            if(r.candidate)streak++;else streak=0;
            if(!inEvent&&streak>=3){
                inEvent=true;events++;quiet=0;eventMs=750;eventStart=Math.max(0,offset-750);eventPeak=r.db;
                suspectMs+=750;addBin(eventStart,750);
                if(save)startClip(Math.max(0,offset-pre.size()*250L-250));
                if(wav!=null)for(short[] p:pre)append(p);
            }else if(inEvent){
                if(r.candidate){quiet=0;eventMs+=250;suspectMs+=250;addBin(Math.max(0,offset-250),250);eventPeak=Math.max(eventPeak,r.db);}
                else quiet++;
            }
            if(inEvent){
                if(wav!=null){append(frame);if(wav!=null&&wav.bytes()>=30L*32000)finishClip();}
                if(quiet>=5){endEvent();streak=0;}
            }
            pre.addLast(frame.clone());while(pre.size()>6)pre.removeFirst();
        }
        void addBin(long offset,long ms){int idx=(int)(offset/600000);if(idx>=0&&idx<bins.length)bins[idx]+=ms;}
        void startClip(long start){
            if(totalUsed>=storageLimit||dir.getUsableSpace()<100*1024*1024L||clipIndex>=3000){limited=true;return;}
            clipStart=start;wavTemp=new File(dir,String.format(Locale.US,"clip_%05d.tmp",++clipIndex));
            try{wav=new Store.Wav(wavTemp);}catch(IOException e){limited=true;wav=null;}
        }
        void append(short[] frame){
            if(wav==null)return;
            if(totalUsed+frame.length*2L>storageLimit||dir.getUsableSpace()<100*1024*1024L){limited=true;finishClip();return;}
            try{wav.append(frame);totalUsed+=frame.length*2L;}catch(IOException e){limited=true;finishClip();}
        }
        void finishClip(){
            if(wav==null)return;
            long bytes=wav.bytes();File f=new File(dir,wavTemp.getName().replace(".tmp",".wav"));
            try{wav.close();if(bytes>0&&wavTemp.renameTo(f)){
                JSONObject c=new JSONObject();c.put("file",f.getName());c.put("offset",clipStart);c.put("duration",bytes*1000/32000);c.put("eventMs",eventMs);c.put("peak",eventPeak);c.put("bytes",f.length());clips.put(c);
            }else limited=true;}catch(Exception e){limited=true;}
            wav=null;wavTemp=null;
        }
        void endEvent(){if(!inEvent)return;finishClip();inEvent=false;quiet=0;eventMs=0;}
        void report(boolean complete,String message)throws Exception{
            JSONObject j=new JSONObject();j.put("start",wall);j.put("elapsed",SystemClock.elapsedRealtime()-startedAt);j.put("observed",observedMs);j.put("suspect",suspectMs);j.put("events",events);j.put("peak",peak);j.put("complete",complete);j.put("status",message);j.put("sensitivity",sensitivity);j.put("save",save);j.put("limited",limited);j.put("clips",clips);
            JSONArray timeline=new JSONArray();int count=Math.min(bins.length,Math.max(1,(int)((SystemClock.elapsedRealtime()-startedAt)/600000)+1));for(int i=0;i<count;i++)timeline.put(bins[i]);j.put("timeline",timeline);Store.write(dir,j);
        }
    }
    @Override public void onDestroy(){stop=true;super.onDestroy();}
    @Override public IBinder onBind(Intent i){return null;}
}
