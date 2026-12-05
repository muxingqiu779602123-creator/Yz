package com.midashcam.app;

import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Size;
import android.view.Surface;
import java.nio.ByteBuffer;

/** Independent camera preview output: always drain images, render only while UI is visible. */
final class LivePreview {
    static final class Frame {
        final Bitmap bitmap;
        final long timestamp;
        Frame(Bitmap b,long t){bitmap=b;timestamp=t;}
    }
    static volatile boolean visible;
    static volatile int displayDegrees;
    static volatile Frame frame;
    static volatile String state="开始录像后显示实时画面";
    private final HandlerThread worker;
    private final ImageReader reader;
    private final int sensorDegrees;
    private volatile boolean closed;
    private long last;
    private int[] pixels;
    private LivePreview(Size size,int sensor) {
        sensorDegrees=sensor;
        worker=new HandlerThread("ride-preview");worker.start();
        ImageReader r=null;
        try {
            r=ImageReader.newInstance(size.getWidth(),size.getHeight(),ImageFormat.YUV_420_888,3);
            reader=r;
            reader.setOnImageAvailableListener(this::consume,new Handler(worker.getLooper()));
        } catch(RuntimeException e) {
            if(r!=null)r.close();
            worker.quitSafely();
            throw e;
        }
    }
    static LivePreview create(StreamConfigurationMap map,int sensor) {
        Size[] sizes=map.getOutputSizes(ImageFormat.YUV_420_888);
        Size best=null; double score=Double.MAX_VALUE;
        if(sizes!=null) for(Size s:sizes){
            int w=s.getWidth(),h=s.getHeight();
            if(w<2||h<2||w>1280||h>720)continue;
            double aspect=Math.abs((double)w/h-16.0/9.0);
            double distance=Math.abs(Math.log((double)w*h/(640*360)));
            double rank=aspect*8+distance;
            if(rank<score){score=rank;best=s;}
        }
        if(best==null)return null;
        frame=null;state="正在建立实时取景";
        return new LivePreview(best,sensor);
    }
    Surface surface(){return reader.getSurface();}
    private static int clamp(int v){return Math.max(0,Math.min(255,v));}
    private void consume(ImageReader r){
        Image im=null;
        try {
            im=r.acquireLatestImage();
            if(im==null||closed||!visible)return;
            long now=SystemClock.elapsedRealtime();
            if(now-last<95)return; // limit UI conversion to approximately 10 fps
            last=now;
            Image.Plane[] p=im.getPlanes();
            if(p.length<3)return;
            int iw=im.getWidth(),ih=im.getHeight();
            int step=iw>800?2:1;
            int w=iw/step,h=ih/step;
            if(pixels==null||pixels.length!=w*h)pixels=new int[w*h];
            ByteBuffer y=p[0].getBuffer(),u=p[1].getBuffer(),v=p[2].getBuffer();
            int y0=y.position(),u0=u.position(),v0=v.position();
            int yr=p[0].getRowStride(),ur=p[1].getRowStride(),vr=p[2].getRowStride();
            int yp=p[0].getPixelStride(),up=p[1].getPixelStride(),vp=p[2].getPixelStride();
            for(int j=0;j<h;j++){
                int sy=j*step,yi=y0+sy*yr,ui=u0+(sy/2)*ur,vi=v0+(sy/2)*vr;
                for(int i=0;i<w;i++){
                    int sx=i*step;
                    int yy=Math.max(0,(y.get(yi+sx*yp)&255)-16);
                    int uu=(u.get(ui+(sx/2)*up)&255)-128;
                    int vv=(v.get(vi+(sx/2)*vp)&255)-128;
                    int rr=clamp((298*yy+409*vv+128)>>8);
                    int gg=clamp((298*yy-100*uu-208*vv+128)>>8);
                    int bb=clamp((298*yy+516*uu+128)>>8);
                    pixels[j*w+i]=0xff000000|(rr<<16)|(gg<<8)|bb;
                }
            }
            Bitmap bm=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888);
            int degrees=(sensorDegrees-displayDegrees+360)%360;
            if(degrees!=0){
                Matrix m=new Matrix();m.postRotate(degrees);
                Bitmap rotated=Bitmap.createBitmap(bm,0,0,w,h,m,true);
                if(rotated!=bm)bm.recycle();
                bm=rotated;
            }
            if(!closed&&visible){frame=new Frame(bm,now);state="实时取景";}
            else bm.recycle();
        }catch(RuntimeException e){if(!closed)state="取景暂不可用，录像状态见下方";}
        finally{if(im!=null)try{im.close();}catch(RuntimeException ignored){}}
    }
    void close(){
        closed=true;frame=null;
        try{reader.setOnImageAvailableListener(null,null);reader.close();}catch(RuntimeException ignored){}
        worker.quitSafely();
    }
}
