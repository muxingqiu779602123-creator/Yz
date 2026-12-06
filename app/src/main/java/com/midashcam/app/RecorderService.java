package com.midashcam.app;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaRecorder;
import android.os.*;
import android.util.Size;
import android.util.Range;
import android.view.Surface;
import java.io.*;
import java.util.*;

public class RecorderService extends Service {
    static final String START="com.midashcam.START", STOP="com.midashcam.STOP", LOCK="com.midashcam.LOCK";
    static volatile String status="待机";
    static volatile boolean active=false;
    static volatile long startedAt=0;
    static volatile int count=0;
    static volatile String stabilizationStatus="防抖：待机";
    private int stabilizationPreference;
    private int eisMode=CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF;
    private int oisMode=CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF;
    private boolean eisAvailable,previewStabAvailable,oisAvailable;
    private boolean eisKey,oisKey;
    private boolean stabilizationFallback;
    private long lastStabCheck;
    private boolean captureConfirmed;
    private void selectStabilization(CameraCharacteristics cc){
        int[] e=cc.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES);
        int[] o=cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
        eisKey=e!=null&&e.length>0;oisKey=o!=null&&o.length>0;
        eisAvailable=contains(e,CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON);
        previewStabAvailable=Build.VERSION.SDK_INT>=33&&contains(e,CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION);
        oisAvailable=contains(o,CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON);
        eisMode=0;oisMode=0;stabilizationFallback=false;captureConfirmed=false;lastStabCheck=0;
        if(stabilizationPreference==1){stabilizationStatus="防抖：关闭";return;}
        if(stabilizationPreference==2){
            if(oisAvailable)oisMode=CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON;
        }else if(eisAvailable)eisMode=CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON;
        else if(previewStabAvailable)eisMode=CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION;
        else if(oisAvailable)oisMode=CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON;
        stabilizationStatus=eisMode!=0||oisMode!=0?"防抖：初始化中":"防抖：设备未提供所选模式";
    }
    private static boolean contains(int[] values,int value){if(values!=null)for(int v:values)if(v==value)return true;return false;}
    private void applyStabilization(CaptureRequest.Builder b){
        if(eisKey)b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,eisMode);
        if(oisKey)b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,oisMode);
    }
    // Only use one independent stabilization mode at a time. Preserve recording if a mode fails.
    private boolean downgradeStabilization(){
        if(eisMode!=0){eisMode=0;oisMode=oisAvailable?CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON:0;}
        else if(oisMode!=0)oisMode=0;
        else return false;
        stabilizationFallback=true;captureConfirmed=false;
        stabilizationStatus=eisMode!=0||oisMode!=0?"防抖：备用模式初始化":"防抖：不兼容，已关闭";
        return true;
    }
    private final CameraCaptureSession.CaptureCallback stabilizationResult=new CameraCaptureSession.CaptureCallback(){
        @Override public void onCaptureCompleted(CameraCaptureSession cs,CaptureRequest req,TotalCaptureResult result){
            if(!running||!recording||cs!=session)return;
            long now=SystemClock.elapsedRealtime();
            if(now-lastStabCheck<800)return;lastStabCheck=now;
            Integer e=result.get(CaptureResult.CONTROL_VIDEO_STABILIZATION_MODE);
            Integer o=result.get(CaptureResult.LENS_OPTICAL_STABILIZATION_MODE);
            String next;
            if(e!=null&&e==CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION){next="防抖：EIS+预览 已启用";captureConfirmed=true;}
            else if(e!=null&&e==CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON){next="防抖：EIS 已启用";captureConfirmed=true;}
            else if(o!=null&&o==CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON){next="防抖：OIS 已启用";captureConfirmed=true;}
            else if(eisMode==0&&oisMode==0){next=stabilizationPreference==1?"防抖：关闭":stabilizationFallback?"防抖：不兼容，已关闭":"防抖：设备未提供所选模式";}
            else if(now-startedAt<5000&&!captureConfirmed){next="防抖：初始化中";}
            else {next=e==null&&o==null?"防抖：设备未返回状态":"防抖：设备未确认启用";}
            if(!next.equals(stabilizationStatus)){stabilizationStatus=next;getSystemService(NotificationManager.class).notify(NOTIF,notification());}
        }
    };
    private HandlerThread thread;
    private Handler h;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private MediaRecorder recorder;
    private static volatile RecorderService instance;
    private Surface previewSurface;
    private CaptureRequest.Builder request;
    private boolean previewTarget;
    static volatile boolean previewOn=false;
    static void previewChanged(){RecorderService x=instance;if(x!=null&&x.h!=null)x.h.post(x::updatePreviewTarget);}
    private PowerManager.WakeLock wake;
    private File dir, current, pending, previous;
    private boolean running, recording, protectCurrent, protectPending, audio, carManaged;
    private boolean powerRegistered;
    private final Runnable powerStop=()->{if(carManaged&&active&&!PowerWakeService.wired(this))finishAll("车辆断电，已保存录像");};
    private final BroadcastReceiver carPowerReceiver=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){if(h!=null)h.post(()->checkCarPower());}};
    private void checkCarPower(){h.removeCallbacks(powerStop);if(carManaged&&active&&!PowerWakeService.wired(this)){update("车辆断电 · 30秒后保存");h.postDelayed(powerStop,30000);}else if(carManaged&&active&&recording)update("车辆供电 · 录像中");}
    private int width,height,bitrate,minutes,rotation;
    private long cap, segmentBytes;
    private static final int NOTIF=42;
    private static final String CHANNEL="ride_recording";
    @Override public void onCreate() {
        super.onCreate(); instance=this; thread=new HandlerThread("ride-camera"); thread.start(); h=new Handler(thread.getLooper());
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"骑行录像",NotificationManager.IMPORTANCE_LOW));
        IntentFilter f=new IntentFilter();f.addAction(Intent.ACTION_POWER_CONNECTED);f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(carPowerReceiver,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(carPowerReceiver,f);powerRegistered=true;
    }
    @Override public int onStartCommand(Intent i,int flags,int id) {
        if(i==null) { stopSelf(); return START_NOT_STICKY; }
        String a=i.getAction();
        if(START.equals(a)) {
            if(active) return START_NOT_STICKY;
            carManaged=i.getBooleanExtra("carStart",false)||(PowerWakeService.enabled(this)&&PowerWakeService.wired(this));
            audio=i.getBooleanExtra("audio",false); stabilizationPreference=Math.max(0,Math.min(2,i.getIntExtra("stabilization",0))); stabilizationStatus="防抖：初始化中"; active=true; status="正在启动相机"; count=0; startedAt=0;
            try {
                int type=ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
                if(audio) type|=ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                startForeground(NOTIF,notification(),type);
            } catch(Exception e) { status="启动失败："+e.getMessage(); active=false; stopSelf(); return START_NOT_STICKY; }
            final int quality=i.getIntExtra("quality",1080), min=i.getIntExtra("seconds",15), gb=i.getIntExtra("gb",10), rot=i.getIntExtra("rotation",0);
            h.post(()->{begin(quality,min,gb,rot);checkCarPower();});
        } else if(STOP.equals(a)) {PowerWakeService.suppress(this);h.post(()->finishAll("已停止录像"));}
        else if(LOCK.equals(a)) h.post(this::protect);
        return START_NOT_STICKY;
    }
    private Notification notification() {
        Intent open=new Intent(this,MainActivity.class);
        PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,RecorderService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent lock=PendingIntent.getService(this,2,new Intent(this,RecorderService.class).setAction(LOCK),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_record).setContentTitle("记录仪 · 录像服务").setContentText(status+" · "+stabilizationStatus).setVisibility(Notification.VISIBILITY_PUBLIC).setWhen(startedAt>0?System.currentTimeMillis()-(SystemClock.elapsedRealtime()-startedAt):System.currentTimeMillis()).setUsesChronometer(startedAt>0).setShowWhen(startedAt>0).setContentIntent(pi).setOngoing(true).setOnlyAlertOnce(true).addAction(new Notification.Action.Builder(null,"锁定片段",lock).build()).addAction(new Notification.Action.Builder(null,"停止",stop).build()).build();
    }
    private void update(String s) { status=s; if(active) getSystemService(NotificationManager.class).notify(NOTIF,notification()); }
    private void begin(int quality,int min,int gb,int rot) {
        if(running) return; running=true; minutes=min; cap=gb*Clips.GB; rotation=rot; dir=Clips.dir(this);
        try {
            if(!dir.isDirectory()) throw new IOException("录像目录不可用");
            PowerManager pm=getSystemService(PowerManager.class); wake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MiDashcam:record"); wake.acquire();
            CameraManager cm=getSystemService(CameraManager.class); String chosen=null; CameraCharacteristics cc=null;
            for(String id:cm.getCameraIdList()) { CameraCharacteristics c=cm.getCameraCharacteristics(id); Integer facing=c.get(CameraCharacteristics.LENS_FACING); if(facing!=null&&facing==CameraCharacteristics.LENS_FACING_BACK) { chosen=id;cc=c;break; } }
            if(chosen==null) throw new IOException("未找到后置摄像头");
            StreamConfigurationMap map=cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(map==null) throw new IOException("相机配置不可用");
            Size[] sizes=map.getOutputSizes(MediaRecorder.class);
            Size preferred=new Size(quality==1080?1920:1280,quality); Size fallback=new Size(1280,720);
            if(sizes==null) throw new IOException("不支持视频录制");
            List<Size> list=Arrays.asList(sizes); Size actual=list.contains(preferred)?preferred:list.contains(fallback)?fallback:null;
            if(actual==null) throw new IOException("设备没有所需的720p/1080p录像模式");
            width=actual.getWidth();height=actual.getHeight();bitrate=height==1080?10_000_000:5_000_000;
            segmentBytes=(long)(bitrate+(audio?128000:0))*Math.max(10,minutes)/8;
            if(!Clips.reserve(dir,cap,segmentBytes+16*1024*1024L)) throw new IOException("空间不足；请导出或删除旧锁定视频");
            Integer sensor=cc.get(CameraCharacteristics.SENSOR_ORIENTATION); int orientation=((sensor==null?90:sensor)-rotation+360)%360;
            selectStabilization(cc);
            prepare(orientation);
            try { previewSurface=LivePreview.configure(map,sensor==null?90:sensor,rotation); } catch(RuntimeException ignored){ previewSurface=null; }
            if(previewSurface==null) LivePreview.state="设备取景输出不可用，尝试仅录像";
            final Range<Integer>[] ranges=cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            cm.openCamera(chosen,new CameraDevice.StateCallback(){
                @Override public void onOpened(CameraDevice c){ if(!running){c.close();return;}camera=c;configure(ranges); }
                @Override public void onDisconnected(CameraDevice c){c.close();if(running)finishAll("摄像头已断开，录像停止");}
                @Override public void onError(CameraDevice c,int error){c.close();if(running)finishAll("相机错误 "+error+"，录像停止");}
            },h);
            h.postDelayed(()->{if(running&&!recording)finishAll("相机启动超时");},15000);
        } catch(Exception e){ finishAll("启动失败："+e.getMessage()); }
    }
    private void prepare(int orientation) throws IOException {
        current=Clips.newPart(dir);
        recorder=Build.VERSION.SDK_INT>=31?new MediaRecorder(this):new MediaRecorder();
        if(audio) recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
        recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        recorder.setVideoSize(width,height); recorder.setVideoFrameRate(30); recorder.setVideoEncodingBitRate(bitrate);
        if(audio){recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);recorder.setAudioEncodingBitRate(128000);recorder.setAudioSamplingRate(44100);}
        recorder.setOrientationHint(orientation); recorder.setOutputFile(current.getAbsolutePath()); recorder.setMaxFileSize(segmentBytes);
        recorder.setOnInfoListener((r,what,extra)->{ if(h!=null) h.post(()->{if(running&&r==recorder)info(what);}); });
        recorder.setOnErrorListener((r,what,extra)->{ if(h!=null) h.post(()->{if(running&&r==recorder)finishAll("编码器错误 "+what+"，录像停止");}); });
        recorder.prepare();
    }
    private void configure(Range<Integer>[] ranges){
        try {
            Surface target=recorder.getSurface(); CaptureRequest.Builder b=camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD); b.addTarget(target);
            if(ranges!=null) for(Range<Integer> r:ranges) if(r.getLower()==30&&r.getUpper()==30){b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,r);break;}
            applyStabilization(b);
            ArrayList<Surface> outputs=new ArrayList<>(); outputs.add(target);
            final Surface configuredPreview=previewSurface;
            previewTarget=false;
            if(configuredPreview!=null){outputs.add(configuredPreview);if(LivePreview.showing()){b.addTarget(configuredPreview);previewTarget=true;}}
            CameraCaptureSession.StateCallback callback=new CameraCaptureSession.StateCallback(){
                @Override public void onConfigured(CameraCaptureSession s){
                    if(!running){s.close();return;} session=s;request=b;
                    try{s.setRepeatingRequest(b.build(),stabilizationResult,h);recorder.start();recording=true;startedAt=SystemClock.elapsedRealtime();previewOn=previewTarget;updatePreviewTarget();update("录像中 · "+height+"p / 30fps目标");h.postDelayed(monitor,5000);}catch(Exception e){finishAll("录制失败："+e.getMessage());}
                }
                @Override public void onConfigureFailed(CameraCaptureSession s){
                    s.close();if(!running)return;
                    if(configuredPreview!=null&&previewSurface==configuredPreview){
                        previewSurface=null;previewOn=false;LivePreview.state="双路取景不兼容，已切换为仅录像";configure(ranges);
                    }else if(downgradeStabilization())configure(ranges);
                    else finishAll("相机录像配置失败");
                }
            };
            ArrayList<android.hardware.camera2.params.OutputConfiguration> outConfigs=new ArrayList<>();
            for(Surface x:outputs)outConfigs.add(new android.hardware.camera2.params.OutputConfiguration(x));
            android.hardware.camera2.params.SessionConfiguration config=new android.hardware.camera2.params.SessionConfiguration(android.hardware.camera2.params.SessionConfiguration.SESSION_REGULAR,outConfigs,command->h.post(command),callback);
            CaptureRequest.Builder sessionParams=camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            applyStabilization(sessionParams);
            config.setSessionParameters(sessionParams.build());
            camera.createCaptureSession(config);
        }catch(Exception e){
            if(!recording&&downgradeStabilization())configure(ranges);
            else if(previewSurface!=null&&!recording){previewSurface=null;previewOn=false;LivePreview.state="双路取景不兼容，已切换为仅录像";configure(ranges);}
            else finishAll("相机配置失败："+e.getMessage());
        }
    }
    private void updatePreviewTarget(){
        if(!running||!recording||session==null||request==null||previewSurface==null)return;
        boolean want=LivePreview.showing();
        if(want==previewTarget)return;
        try{
            if(want)request.addTarget(previewSurface);else request.removeTarget(previewSurface);
            session.setRepeatingRequest(request.build(),stabilizationResult,h);
            previewTarget=want;previewOn=want;
        }catch(Exception e){
            previewOn=false;LivePreview.state="取景切换失败；请检查录像状态";
            // Prefer preserving the encoder target even if the preview is unavailable.
            try{request.removeTarget(previewSurface);session.setRepeatingRequest(request.build(),stabilizationResult,h);previewTarget=false;}
            catch(Exception fatal){finishAll("相机输出切换失败，录像已停止");}
        }
    }
    private final Runnable monitor=new Runnable(){public void run(){if(!running||!recording)return; if(!Clips.reserve(dir,cap,16*1024*1024L)){finishAll("录像空间不足，已停止以保护文件");return;}h.postDelayed(this,5000);}};
    private void info(int what){
        if(what==MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING){
            if(pending!=null)return;
            if(!Clips.reserve(dir,cap,segmentBytes+16*1024*1024L)){finishAll("空间不足，已停止以保护锁定视频");return;}
            try{pending=Clips.newPart(dir);if(!pending.createNewFile())throw new IOException("无法创建下一片段");recorder.setNextOutputFile(pending);}
            catch(Exception e){finishAll("切片准备失败："+e.getMessage());}
        } else if(what==MediaRecorder.MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED){
            if(pending==null){finishAll("切片状态异常，录像停止");return;}
            previous=Clips.finish(current,protectCurrent); if(previous!=null)count++;
            current=pending; pending=null; protectCurrent=protectPending;protectPending=false;
            update(previous==null?"上一段未通过视频校验，已保留原始文件；继续录像":"录像中 · "+height+"p · 已保存 "+count+" 段");
        } else if(what==MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED){finishAll("编码器达到文件限制，录像停止");}
    }
    private void protect(){
        if(!running||!recording)return;
        protectCurrent=true; protectPending=true;
        if(previous!=null&&previous.exists())previous=Clips.lock(previous);
        update("已标记保护当前及下一段；上一段如存在则尝试锁定");
    }
    private void finishAll(String message){
        if(!running&&!active)return;running=false;h.removeCallbacks(monitor);h.removeCallbacks(powerStop);
        if(session!=null){try{session.stopRepeating();}catch(Exception ignored){}}
        boolean valid=false;
        if(recorder!=null){if(recording){try{recorder.stop();valid=true;}catch(Exception ignored){}}try{recorder.release();}catch(Exception ignored){}recorder=null;}
        if(session!=null){try{session.close();}catch(Exception ignored){}session=null;}
        if(camera!=null){try{camera.close();}catch(Exception ignored){}camera=null;}
        request=null;previewSurface=null;previewTarget=false;previewOn=false;LivePreview.state="开始录像后显示实时画面";
        if(valid){if(Clips.finish(current,protectCurrent)!=null)count++;else message+="；最后片段未通过视频校验，保留原始文件";if(pending!=null&&pending.length()>0){if(Clips.finish(pending,protectPending)!=null)count++;}else if(pending!=null)pending.delete();}
        else { if(current!=null&&current.length()==0)current.delete();if(pending!=null&&pending.length()==0)pending.delete();if(recording)message+="；最后片段可能损坏，保留.part"; }
        current=null;pending=null;previous=null;recording=false;protectCurrent=false;protectPending=false;
        if(wake!=null&&wake.isHeld())wake.release();wake=null;startedAt=0;status=message;stabilizationStatus="防抖：待机";active=false;
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){if(powerRegistered){unregisterReceiver(carPowerReceiver);powerRegistered=false;}if(instance==this)instance=null;if(h!=null){h.post(()->{if(running||active)finishAll("录像服务已结束");thread.quitSafely();});}super.onDestroy();}
    @Override public IBinder onBind(Intent i){return null;}
}
