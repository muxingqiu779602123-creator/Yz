package com.midashcam.app;
import android.graphics.SurfaceTexture;
import android.graphics.Matrix;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;

/** One retained preview texture. The camera targets it only when the UI is displaying it. */
final class LivePreview implements TextureView.SurfaceTextureListener {
    private static SurfaceTexture retained;
    private static Surface output;
    private static volatile boolean visible;
    private static volatile int sensor=90,display=90,bufferW=1280,bufferH=720;
    private static volatile boolean ready;
    static volatile String state="开始录像后显示实时画面";
    private final TextureView view;
    private final Runnable changed;
    private boolean attached;
    private boolean fill=true;
    private int correction=0;
    private int lastW=-1,lastH=-1,lastBW=-1,lastBH=-1,lastSensor=-1,lastDisplay=-1,lastCorrection=-1;
    private boolean lastFill;
    LivePreview(TextureView v,Runnable changed){view=v;this.changed=changed;v.setSurfaceTextureListener(this);if(v.isAvailable())onSurfaceTextureAvailable(v.getSurfaceTexture(),v.getWidth(),v.getHeight());}
    static synchronized Surface output(){return output;}
    static boolean ready(){return ready;}
    static boolean showing(){return visible&&ready;}
    static void visibility(boolean yes){visible=yes;RecorderService.previewChanged();}
    static synchronized Surface configure(StreamConfigurationMap map,int sensorDegrees,int rotation){
        sensor=sensorDegrees;
        if(retained==null||output==null)return null;
        Size[] sizes=map.getOutputSizes(SurfaceTexture.class);
        Size best=null;double score=Double.MAX_VALUE;
        if(sizes!=null)for(Size z:sizes){
            if(z.getWidth()>1920||z.getHeight()>1080||z.getWidth()<320||z.getHeight()<180)continue;
            double rank=8*Math.abs(z.getWidth()/(double)z.getHeight()-16.0/9.0)+Math.abs(Math.log((double)z.getWidth()*z.getHeight()/(1280*720)));
            if(rank<score){score=rank;best=z;}
        }
        if(best==null)return null;
        bufferW=best.getWidth();bufferH=best.getHeight();retained.setDefaultBufferSize(bufferW,bufferH);
        return output;
    }
    void orientation(int degrees){display=degrees;fit();}
    void presentation(boolean fullscreen,int manualDegrees){fill=fullscreen;correction=manualDegrees;fit();}
    private void fit(){
        int vw=view.getWidth(),vh=view.getHeight();
        int bw=bufferW,bh=bufferH,ss=sensor,dd=display,manual=correction;
        if(vw<=0||vh<=0||bw<=0||bh<=0)return;
        if(vw==lastW&&vh==lastH&&bw==lastBW&&bh==lastBH&&ss==lastSensor&&dd==lastDisplay&&manual==lastCorrection&&fill==lastFill)return;
        // Camera2 / TextureView already rotates the buffer to the device's natural orientation.
        // Only compensate display rotation here, not sensor rotation again.
        boolean sensorSwaps=(ss%180)!=0;
        float naturalW=sensorSwaps?bh:bw,naturalH=sensorSwaps?bw:bh;
        int rotation=((manual-dd)%360+360)%360;
        boolean swaps=(rotation%180)!=0;
        float orientedW=swaps?naturalH:naturalW,orientedH=swaps?naturalW:naturalH;
        float sx=vw/orientedW,sy=vh/orientedH;
        float scale=fill?Math.max(sx,sy):Math.min(sx,sy);
        // Undo the view's default stretching, then apply one uniform image-space scale.
        Matrix mat=new Matrix();
        mat.setScale(naturalW*scale/vw,naturalH*scale/vh,vw/2f,vh/2f);
        if(rotation!=0)mat.postRotate(rotation,vw/2f,vh/2f);
        view.setTransform(mat);
        lastW=vw;lastH=vh;lastBW=bw;lastBH=bh;lastSensor=ss;lastDisplay=dd;lastCorrection=manual;lastFill=fill;
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture,int w,int h){
        synchronized(LivePreview.class){
            if(retained==null){retained=texture;retained.setDefaultBufferSize(bufferW,bufferH);output=new Surface(retained);}
            else if(retained!=texture){
                try{view.setSurfaceTexture(retained);}catch(RuntimeException e){ready=false;attached=false;state="取景窗口恢复失败；录像可继续";changed.run();return;}
            }
            ready=true;attached=true;
        }
        lastW=-1;fit();RecorderService.previewChanged();changed.run();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h){fit();}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t){
        synchronized(LivePreview.class){if(t==retained&&attached){ready=false;attached=false;visible=false;RecorderService.previewChanged();changed.run();return false;}}
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t){fit();}
}
