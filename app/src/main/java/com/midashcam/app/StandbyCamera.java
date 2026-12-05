package com.midashcam.app;

import android.content.Context;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.*;
import android.view.Surface;
import java.util.Collections;

/** Standby camera only. Wait for camera close before starting the recorder. */
final class StandbyCamera {
    private final CameraManager manager;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private CameraDevice device;
    private CameraCaptureSession session;
    private boolean opening,closing,wanted;
    private long retryAfter;
    private Runnable afterClose;
    boolean showing;
    String state="正在启动取景";
    StandbyCamera(Context c,Runnable changed){manager=c.getSystemService(CameraManager.class);this.changed=changed;}
    void start(int rotation){
        wanted=true;
        if(opening||closing||device!=null||!LivePreview.ready()||SystemClock.elapsedRealtime()<retryAfter)return;
        try {
            String id=null;CameraCharacteristics cc=null;
            for(String x:manager.getCameraIdList()){
                CameraCharacteristics q=manager.getCameraCharacteristics(x);
                Integer facing=q.get(CameraCharacteristics.LENS_FACING);
                if(facing!=null&&facing==CameraCharacteristics.LENS_FACING_BACK){id=x;cc=q;break;}
            }
            if(id==null)throw new IllegalStateException("无后置相机");
            StreamConfigurationMap map=cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Integer sensor=cc.get(CameraCharacteristics.SENSOR_ORIENTATION);
            Surface surface=LivePreview.configure(map,sensor==null?90:sensor,rotation);
            if(surface==null)throw new IllegalStateException("取景窗口未就绪");
            state="正在启动取景";opening=true;
            manager.openCamera(id,new CameraDevice.StateCallback(){
                @Override public void onOpened(CameraDevice c){
                    opening=false;device=c;
                    if(!wanted){closeDevice();return;}
                    try{
                        CaptureRequest.Builder b=c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        b.addTarget(surface);
                        c.createCaptureSession(Collections.singletonList(surface),new CameraCaptureSession.StateCallback(){
                            @Override public void onConfigured(CameraCaptureSession x){
                                if(!wanted||device!=c||closing){x.close();return;}
                                session=x;
                                try{x.setRepeatingRequest(b.build(),null,ui);showing=true;state="待机取景";changed.run();}
                                catch(Exception e){fail("取景启动失败");}
                            }
                            @Override public void onConfigureFailed(CameraCaptureSession x){x.close();if(device==c&&!closing)fail("取景配置失败");}
                        },ui);
                    }catch(Exception e){fail("取景配置失败");}
                }
                @Override public void onDisconnected(CameraDevice c){opening=false;device=c;fail("相机暂不可用");}
                @Override public void onError(CameraDevice c,int e){opening=false;device=c;fail("相机暂不可用 "+e);}
                @Override public void onClosed(CameraDevice c){
                    if(device==c){device=null;closing=false;showing=false;}
                    if(!opening&&!closing&&device==null)closed();
                }
            },ui);
        }catch(Exception e){opening=false;retryAfter=SystemClock.elapsedRealtime()+2500;state="无法取景，请检查相机权限";changed.run();closed();}
    }
    private void fail(String msg){retryAfter=SystemClock.elapsedRealtime()+2500;state=msg;showing=false;wanted=false;closeDevice();changed.run();}
    void stop(Runnable done){
        wanted=false;showing=false;
        if(done!=null)afterClose=done;
        if(!opening)closeDevice();
    }
    private void closeDevice(){
        if(session!=null){try{session.stopRepeating();}catch(Exception ignored){}session.close();session=null;}
        if(device!=null){if(!closing){closing=true;device.close();}}
        else if(!opening)closed();
    }
    private void closed(){Runnable r=afterClose;afterClose=null;if(r!=null)r.run();}
}
