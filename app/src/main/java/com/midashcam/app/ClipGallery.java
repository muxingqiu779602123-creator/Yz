package com.midashcam.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Virtualized gallery; read actual duration and thumbnails on a worker, not UI thread. */
final class ClipGallery {
    private final Activity host;
    private final Dialog dialog;
    private final GridView grid;
    private final TextView summary;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final HashSet<String> pending=new HashSet<>();
    private final LruCache<String,Meta> cache=new LruCache<String,Meta>(10*1024*1024){
        @Override protected int sizeOf(String k,Meta m){return 512+(m.thumb==null?0:m.thumb.getAllocationByteCount());}
    };
    private final Consumer<File> play,menu;
    private final Runnable external,closed;
    private final Adapter adapter=new Adapter();
    private File[] all=new File[0], shown=new File[0];
    private boolean lockedOnly=false,disposed=false;
    private static final int WHITE=0xfff0f2f3,MUTED=0xffaab3bd;
    private static class Meta{
        final String duration;final Bitmap thumb;
        Meta(String d,Bitmap b){duration=d;thumb=b;}
    }
    private int dp(int n){return (int)(n*host.getResources().getDisplayMetrics().density+.5f);}
    private TextView text(String s,int size,int color){TextView t=new TextView(host);t.setText(s);t.setTextSize(size);t.setTextColor(color);return t;}
    private GradientDrawable bg(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private Button button(String name){Button b=new Button(host);b.setText(name);b.setTextSize(13);b.setTextColor(WHITE);b.setAllCaps(false);b.setMinHeight(dp(44));b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff263039));return b;}
    ClipGallery(Activity host,Consumer<File> play,Consumer<File> menu,Runnable external,Runnable closed){
        this.host=host;this.play=play;this.menu=menu;this.external=external;this.closed=closed;
        dialog=new Dialog(host,android.R.style.Theme_Material_NoActionBar);
        LinearLayout root=new LinearLayout(host);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(0xff0b1015);
        root.setPadding(dp(12),dp(8),dp(12),dp(8));
        root.setOnApplyWindowInsetsListener((v,i)->{
            android.graphics.Insets inset=android.graphics.Insets.NONE;
            if(android.os.Build.VERSION.SDK_INT>=30)inset=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            root.setPadding(dp(12)+inset.left,dp(8)+inset.top,dp(12)+inset.right,dp(8)+inset.bottom);return i;
        });
        LinearLayout header=new LinearLayout(host);header.setGravity(Gravity.CENTER_VERTICAL);
        Button back=button("‹ 返回");header.addView(back,new LinearLayout.LayoutParams(dp(80),dp(48)));
        TextView title=text("录像库",23,WHITE);title.setPadding(dp(12),0,0,0);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button open=button("系统文件");header.addView(open,new LinearLayout.LayoutParams(dp(95),dp(48)));
        root.addView(header);
        summary=text("正在读取录像…",13,MUTED);summary.setPadding(dp(4),dp(8),0,dp(8));root.addView(summary);
        LinearLayout filters=new LinearLayout(host);Button everything=button("全部录像"),locked=button("已锁定");
        filters.addView(everything,new LinearLayout.LayoutParams(0,dp(44),1));filters.addView(locked,new LinearLayout.LayoutParams(0,dp(44),1));root.addView(filters);
        grid=new GridView(host);grid.setNumColumns(GridView.AUTO_FIT);grid.setColumnWidth(dp(150));grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);grid.setHorizontalSpacing(dp(8));grid.setVerticalSpacing(dp(8));grid.setPadding(0,dp(10),0,dp(10));grid.setClipToPadding(false);grid.setAdapter(adapter);
        root.addView(grid,new LinearLayout.LayoutParams(-1,0,1));
        TextView tip=text("轻点播放 · 长按管理 / 导出 / 删除 · 最新在前",12,MUTED);tip.setGravity(Gravity.CENTER);root.addView(tip);
        dialog.setContentView(root);
        back.setOnClickListener(v->dialog.dismiss());open.setOnClickListener(v->{dialog.dismiss();external.run();});
        everything.setOnClickListener(v->{lockedOnly=false;applyFilter();});locked.setOnClickListener(v->{lockedOnly=true;applyFilter();});
        grid.setOnItemClickListener((p,v,i,id)->{if(i>=shown.length)return;File f=shown[i];dialog.dismiss();if(f.getName().endsWith(".mp4"))play.accept(f);else menu.accept(f);});
        grid.setOnItemLongClickListener((p,v,i,id)->{if(i<shown.length){File f=shown[i];dialog.dismiss();menu.accept(f);}return true;});
        dialog.setOnDismissListener(d->{dispose();closed.run();});
        dialog.show();Window win=dialog.getWindow();if(win!=null)win.setLayout(-1,-1);root.requestApplyInsets();
        worker.execute(()->{
            File[] raw=Clips.files(Clips.dir(host));ArrayList<File> list=new ArrayList<>();
            for(int i=raw.length-1;i>=0;i--){File f=raw[i];if(f.getName().endsWith(".mp4")||(!RecorderService.active&&f.getName().endsWith(".part")))list.add(f);}
            ui.post(()->{if(!disposed){all=list.toArray(new File[0]);applyFilter();}});
        });
    }
    void dismiss(){if(dialog.isShowing())dialog.dismiss();}
    private void dispose(){disposed=true;worker.shutdownNow();ui.removeCallbacksAndMessages(null);cache.evictAll();pending.clear();}
    private void applyFilter(){
        ArrayList<File> list=new ArrayList<>();long bytes=0;
        for(File f:all)if(!lockedOnly||Clips.locked(f)){list.add(f);bytes+=f.length();}
        shown=list.toArray(new File[0]);
        summary.setText((lockedOnly?"已锁定":"全部录像")+" · "+shown.length+" 个文件 · "+size(bytes)+(shown.length==0?" · 暂无录像":""));
        adapter.notifyDataSetChanged();grid.setSelection(0);
    }
    private static String size(long n){return n>=Clips.GB?String.format(Locale.US,"%.2f GB",n/(double)Clips.GB):String.format(Locale.US,"%.1f MB",n/1048576.0);}
    private static String duration(long ms){long sec=Math.max(0,ms/1000);return sec>=3600?String.format(Locale.US,"%d:%02d:%02d",sec/3600,sec/60%60,sec%60):String.format(Locale.US,"%02d:%02d",sec/60,sec%60);}
    private String key(File f){return f.getAbsolutePath()+":"+f.length()+":"+f.lastModified();}
    private String date(File f){
        String n=f.getName().replaceFirst("^LOCK_","");
        if(n.matches("RIDE_\\d{8}_\\d{6}_.*"))return n.substring(5,9)+"-"+n.substring(9,11)+"-"+n.substring(11,13)+" "+n.substring(14,16)+":"+n.substring(16,18)+":"+n.substring(18,20);
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.CHINA).format(new Date(f.lastModified()));
    }
    private void load(File f,String key,Holder h){
        if(disposed||!pending.add(key))return;
        worker.execute(()->{
            Bitmap bmp=null;String len="时长不可读";
            MediaMetadataRetriever r=new MediaMetadataRetriever();
            try{
                r.setDataSource(f.getAbsolutePath());
                String value=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if(value!=null)len=duration(Long.parseLong(value));
                bmp=r.getScaledFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,320,180);
            }catch(Exception ignored){}finally{try{r.release();}catch(Exception ignored){}}
            Meta m=new Meta(len,bmp);
            ui.post(()->{if(disposed)return;pending.remove(key);cache.put(key,m);if(key.equals(h.key))h.bindMeta(m);else adapter.notifyDataSetChanged();});
        });
    }
    private final class Holder {
        final LinearLayout tile;
        final ImageView image;final TextView stamp,title,detail;
        String key;
        Holder(){
            tile=new LinearLayout(host);tile.setOrientation(LinearLayout.VERTICAL);tile.setPadding(dp(6),dp(6),dp(6),dp(8));tile.setBackground(bg(0xff1a232b,12));
            FrameLayout picture=new FrameLayout(host);picture.setBackgroundColor(0xff080c10);
            image=new ImageView(host);image.setScaleType(ImageView.ScaleType.CENTER_CROP);picture.addView(image,new FrameLayout.LayoutParams(-1,-1));
            stamp=text("…",13,Color.WHITE);stamp.setPadding(dp(6),dp(3),dp(6),dp(3));stamp.setBackground(bg(0xc0000000,6));FrameLayout.LayoutParams pos=new FrameLayout.LayoutParams(-2,-2,Gravity.RIGHT|Gravity.BOTTOM);pos.rightMargin=dp(4);pos.bottomMargin=dp(4);picture.addView(stamp,pos);
            tile.addView(picture,new LinearLayout.LayoutParams(-1,dp(106)));
            title=text("",12,WHITE);title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);title.setPadding(0,dp(6),0,0);tile.addView(title);
            detail=text("",12,MUTED);detail.setPadding(0,dp(4),0,0);tile.addView(detail);
            tile.setTag(this);
        }
        void bindMeta(Meta m){stamp.setText(m.duration);image.setImageBitmap(m.thumb);}
    }
    private final class Adapter extends BaseAdapter{
        public int getCount(){return shown.length;}public Object getItem(int i){return shown[i];}public long getItemId(int i){return i;}
        public View getView(int i,View old,ViewGroup parent){
            Holder h=old==null?new Holder():(Holder)old.getTag();File f=shown[i];h.key=key(f);
            h.title.setText(date(f));h.detail.setText(size(f.length())+(Clips.locked(f)?" · 已锁定":"")+(f.getName().endsWith(".part")?" · 未完成":""));
            h.image.setImageDrawable(null);
            Meta m=cache.get(h.key);
            if(m!=null)h.bindMeta(m);else if(f.getName().endsWith(".part"))h.stamp.setText("未完成");else{h.stamp.setText("读取时长…");load(f,h.key,h);}
            return h.tile;
        }
    }
}
