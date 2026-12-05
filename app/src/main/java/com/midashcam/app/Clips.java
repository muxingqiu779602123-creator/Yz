package com.midashcam.app;

import android.content.Context;
import android.os.Environment;
import java.io.File;
import java.util.*;
import java.text.SimpleDateFormat;

final class Clips {
    static final long GB = 1024L*1024*1024;
    static File dir(Context c) {
        File base = c.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        if (base == null) base = c.getFilesDir();
        File d = new File(base, "RideClips");
        if (!d.exists()) d.mkdirs();
        return d;
    }
    static File newPart(File d) {
        String time = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
        return new File(d, "RIDE_"+time+"_"+UUID.randomUUID().toString().substring(0,6)+".part");
    }
    static File[] files(File d) {
        File[] a=d.listFiles(f -> f.isFile() && (f.getName().startsWith("RIDE_")||f.getName().startsWith("LOCK_")));
        if(a==null) return new File[0];
        Arrays.sort(a, Comparator.comparingLong(File::lastModified).thenComparing(File::getName));
        return a;
    }
    static boolean locked(File f) { return f.getName().startsWith("LOCK_"); }
    static synchronized File lock(File f) {
        if(f==null || locked(f) || !f.isFile()) return f;
        File n=new File(f.getParentFile(),"LOCK_"+f.getName());
        if(f.renameTo(n)){if(f.equals(busy))busy=n;return n;}return f;
    }
    static File finish(File p, boolean protect) {
        if(p==null || !p.isFile() || p.length()==0) { if(p!=null) p.delete(); return null; }
        if(!validVideo(p)){if(protect&&!locked(p)){File n=new File(p.getParentFile(),"LOCK_"+p.getName());p.renameTo(n);}return null;}
        String name=p.getName().replaceFirst("\\.part$", ".mp4");
        if(protect && !name.startsWith("LOCK_")) name="LOCK_"+name;
        File n=new File(p.getParentFile(),name);
        return p.renameTo(n) ? n : null;
    }
    private static boolean validVideo(File file){
        for(int tries=0;tries<3;tries++){
            android.media.MediaExtractor e=new android.media.MediaExtractor();
            try{
                e.setDataSource(file.getAbsolutePath());
                for(int i=0;i<e.getTrackCount();i++){
                    android.media.MediaFormat f=e.getTrackFormat(i);
                    String mime=f.getString(android.media.MediaFormat.KEY_MIME);
                    if(mime!=null&&mime.startsWith("video/")){
                        e.selectTrack(i);
                        if(e.getSampleTime()>=0)return true;
                        e.unselectTrack(i);
                    }
                }
            }catch(Exception ignored){}finally{try{e.release();}catch(Exception ignored){}}
            if(tries<2)android.os.SystemClock.sleep(150);
        }
        return false;
    }
    static long used(File d) { long n=0; for(File f:files(d)) n+=f.length(); return n; }
    static synchronized boolean reserve(File d,long cap,long upcoming) {
        long used=used(d);
        for(File f:files(d)) {
            if(used+upcoming<=cap && d.getUsableSpace()>=GB+upcoming) return true;
            if(locked(f)||!f.getName().endsWith(".mp4")||f.equals(busy)) continue;
            long bytes=f.length(); if(f.delete()) used-=bytes;
        }
        return used+upcoming<=cap && d.getUsableSpace()>=GB+upcoming;
    }
    static File busy;
    static synchronized void setBusy(File f) { busy=f; }
    static synchronized boolean delete(File f) { return f!=null && !f.equals(busy) && f.delete(); }
}
