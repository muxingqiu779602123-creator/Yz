package com.xuanzhi.sleep;
import android.content.Context;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

final class Store {
    static File root(Context c){File f=new File(c.getFilesDir(),"sleep");f.mkdirs();return f;}
    static File[] nights(Context c){
        File[] f=root(c).listFiles(File::isDirectory);if(f==null)return new File[0];
        Arrays.sort(f,(a,b)->b.getName().compareTo(a.getName()));return f;
    }
    static JSONObject read(File dir){
        try(FileInputStream in=new AtomicFile(new File(dir,"report.json")).openRead()){
            ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){out.write(b,0,n);if(out.size()>4000000)throw new IOException("too long");}
            return new JSONObject(out.toString("UTF-8"));
        }catch(Exception e){return new JSONObject();}
    }
    static void write(File dir,JSONObject j)throws IOException{
        AtomicFile af=new AtomicFile(new File(dir,"report.json"));FileOutputStream out=null;
        try{out=af.startWrite();out.write(j.toString().getBytes(StandardCharsets.UTF_8));af.finishWrite(out);}
        catch(IOException e){if(out!=null)af.failWrite(out);throw e;}
    }
    static String date(long ms){return new SimpleDateFormat("MM月dd日 HH:mm:ss",Locale.CHINA).format(new Date(ms));}
    static String duration(long ms){long s=Math.max(0,ms/1000);return String.format(Locale.US,"%02d:%02d:%02d",s/3600,s/60%60,s%60);}
    static String size(long n){return String.format(Locale.US,"%.1f MB",n/1048576.0);}
    static void delete(File f){File[] children=f.listFiles();if(children!=null)for(File x:children)delete(x);f.delete();}
    static long used(Context c){long n=0;for(File d:nights(c)){File[] fs=d.listFiles();if(fs!=null)for(File f:fs)n+=f.length();}return n;}
    static class Wav implements Closeable{
        private final RandomAccessFile out;private long bytes;
        Wav(File f)throws IOException{out=new RandomAccessFile(f,"rw");out.setLength(0);out.write(new byte[44]);}
        void append(short[] samples)throws IOException{byte[] b=new byte[samples.length*2];for(int i=0;i<samples.length;i++){b[2*i]=(byte)samples[i];b[2*i+1]=(byte)(samples[i]>>8);}out.write(b);bytes+=b.length;}
        long bytes(){return bytes;}
        private void le(int value,int n)throws IOException{for(int i=0;i<n;i++)out.write((value>>(i*8))&255);}
        public void close()throws IOException{try{out.seek(0);out.writeBytes("RIFF");le((int)bytes+36,4);out.writeBytes("WAVEfmt ");le(16,4);le(1,2);le(1,2);le(16000,4);le(32000,4);le(2,2);le(16,2);out.writeBytes("data");le((int)bytes,4);}finally{out.close();}}
    }
}
