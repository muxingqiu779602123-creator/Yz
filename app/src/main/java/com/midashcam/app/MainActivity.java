package com.midashcam.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import android.net.Uri;
import java.io.*;
import java.util.*;

public class MainActivity extends Activity {
    private static final int BG=0xff111b1b, CARD=0xff213030, WHITE=0xfff1f6f5, MUTED=0xffb6cac6, RED=0xffe45d53, TEAL=0xff2c796d;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private TextView status,clock,storage,previewMessage;
    private ImageView liveImage;
    private LinearLayout settingsPanel;
    private Button settingsButton;
    private LivePreview.Frame displayedFrame;
    private final Runnable frameTick=new Runnable(){public void run(){refreshPreview();ui.postDelayed(this,100);}};
    private Spinner quality,minutes,quota;
    private CheckBox audio;
    private Button start,stop,lock;
    private boolean requestedStart=false,exporting=false;
    private Dialog player;
    private final Runnable tick=new Runnable(){public void run(){refresh();ui.postDelayed(this,1000);}};
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(size);t.setPadding(0,dp(5),0,dp(5));return t;}
    private LinearLayout stack(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private void pad(LinearLayout l){l.setPadding(dp(16),dp(12),dp(16),dp(12));}
    private Button button(String label,int color){Button b=new Button(this);b.setText(label);b.setTextColor(WHITE);b.setTextSize(17);b.setAllCaps(false);b.setMinHeight(dp(56));b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(color));return b;}
    private Spinner spinner(String[] choices,int idx){Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,choices);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);s.setSelection(idx);return s;}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root=stack();root.setBackgroundColor(BG);setContentView(root);
        boolean landscape=getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        root.setOrientation(landscape?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(dp(8)+insets.getSystemWindowInsetLeft(),dp(6)+insets.getSystemWindowInsetTop(),dp(8)+insets.getSystemWindowInsetRight(),dp(6)+insets.getSystemWindowInsetBottom());return insets;});root.requestApplyInsets();
        FrameLayout cameraFrame=new FrameLayout(this);cameraFrame.setBackgroundColor(0xff050707);
        liveImage=new ImageView(this);liveImage.setScaleType(ImageView.ScaleType.FIT_CENTER);cameraFrame.addView(liveImage,new FrameLayout.LayoutParams(-1,-1));
        previewMessage=text("开始录像后显示实时画面",16,MUTED);previewMessage.setGravity(Gravity.CENTER);previewMessage.setPadding(dp(16),dp(12),dp(16),dp(12));cameraFrame.addView(previewMessage,new FrameLayout.LayoutParams(-1,-1));
        TextView previewTitle=text("后置摄像头 · 实时取景",12,WHITE);previewTitle.setBackgroundColor(0x99000000);previewTitle.setPadding(dp(10),dp(5),dp(10),dp(5));FrameLayout.LayoutParams titleP=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START);cameraFrame.addView(previewTitle,titleP);
        root.addView(cameraFrame,landscape?new LinearLayout.LayoutParams(0,-1,1):new LinearLayout.LayoutParams(-1,0,1));
        ScrollView controlsScroll=new ScrollView(this);controlsScroll.setFillViewport(false);
        LinearLayout controls=stack();controls.setPadding(dp(10),dp(4),dp(10),dp(4));controlsScroll.addView(controls);
        root.addView(controlsScroll,landscape?new LinearLayout.LayoutParams(dp(260),-1):new LinearLayout.LayoutParams(-1,-2));
        TextView title=text("骑行记录仪  V2.0",18,WHITE);controls.addView(title);
        status=text("待机",15,WHITE);controls.addView(status);
        clock=text("00:00:00",32,WHITE);controls.addView(clock);
        storage=text("",12,MUTED);controls.addView(storage);
        start=button("● 开始录像",RED);stop=button("■ 停止保存",CARD);lock=button("紧急锁定",TEAL);
        LinearLayout recordRow=new LinearLayout(this);recordRow.setOrientation(LinearLayout.HORIZONTAL);
        recordRow.addView(start,new LinearLayout.LayoutParams(0,-2,1));recordRow.addView(stop,new LinearLayout.LayoutParams(0,-2,1));controls.addView(recordRow);
        controls.addView(lock);
        Button library=button("录像库",CARD);settingsButton=button("录像设置",CARD);
        LinearLayout utility=new LinearLayout(this);utility.setOrientation(LinearLayout.HORIZONTAL);utility.addView(library,new LinearLayout.LayoutParams(0,-2,1));utility.addView(settingsButton,new LinearLayout.LayoutParams(0,-2,1));controls.addView(utility);
        settingsPanel=stack();pad(settingsPanel);
        SharedPreferences p=getSharedPreferences("settings",MODE_PRIVATE);
        settingsPanel.addView(text("分辨率 / 目标帧率",14,MUTED));quality=spinner(new String[]{"720p / 30fps","1080p / 30fps"},p.getInt("quality",1));settingsPanel.addView(quality);
        settingsPanel.addView(text("切片长度（按码率估算）",14,MUTED));minutes=spinner(new String[]{"约 1 分钟","约 3 分钟","约 5 分钟"},p.getInt("minutes",1));settingsPanel.addView(minutes);
        settingsPanel.addView(text("录像空间上限（包含锁定文件）",14,MUTED));quota=spinner(new String[]{"5 GiB","10 GiB","20 GiB","40 GiB"},p.getInt("quota",1));settingsPanel.addView(quota);
        audio=new CheckBox(this);audio.setText("同时录制麦克风声音（默认关闭）");audio.setChecked(p.getBoolean("audio",false));settingsPanel.addView(audio);
        settingsPanel.addView(text("取景约10帧/秒，录制目标30帧/秒。录像中可熄屏，后台保持录像；请停车测试并确认手机省电策略。旋转手机只改变取景方向，录像方向以开始时为准。",14,MUTED));
        start.setOnClickListener(v->requestStart());stop.setOnClickListener(v->action(RecorderService.STOP));lock.setOnClickListener(v->action(RecorderService.LOCK));library.setOnClickListener(v->showLibrary());
        settingsButton.setOnClickListener(v->showSettings());
        refresh();
    }
    private void showSettings(){
        if(RecorderService.active)return;
        if(settingsPanel.getParent() instanceof ViewGroup)((ViewGroup)settingsPanel.getParent()).removeView(settingsPanel);
        ScrollView s=new ScrollView(this);s.addView(settingsPanel);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("录像设置").setView(s).setPositiveButton("完成",(a,b)->saveSettings()).create();
        d.setOnDismissListener(x->{saveSettings();s.removeView(settingsPanel);});d.show();
    }
    private void saveSettings(){
        getSharedPreferences("settings",MODE_PRIVATE).edit().putInt("quality",quality.getSelectedItemPosition()).putInt("minutes",minutes.getSelectedItemPosition()).putInt("quota",quota.getSelectedItemPosition()).putBoolean("audio",audio.isChecked()).apply();
    }
    private int displayRotation(){
        int r=getWindowManager().getDefaultDisplay().getRotation();
        return r==Surface.ROTATION_90?90:r==Surface.ROTATION_180?180:r==Surface.ROTATION_270?270:0;
    }
    @Override protected void onResume(){
        super.onResume();LivePreview.displayDegrees=displayRotation();LivePreview.visible=true;
        ui.removeCallbacks(tick);ui.post(tick);ui.removeCallbacks(frameTick);ui.post(frameTick);
    }
    @Override protected void onPause(){
        LivePreview.visible=false;LivePreview.frame=null;ui.removeCallbacks(tick);ui.removeCallbacks(frameTick);
        displayedFrame=null;liveImage.setImageDrawable(null);super.onPause();
    }
    private void refreshPreview(){
        LivePreview.displayDegrees=displayRotation();
        LivePreview.Frame f=LivePreview.frame;
        boolean good=RecorderService.active&&f!=null&&SystemClock.elapsedRealtime()-f.timestamp<2000;
        if(good){
            if(f!=displayedFrame){liveImage.setImageBitmap(f.bitmap);displayedFrame=f;}
            previewMessage.setVisibility(View.GONE);
        }else{
            if(displayedFrame!=null){displayedFrame=null;liveImage.setImageDrawable(null);}
            previewMessage.setText(RecorderService.active?LivePreview.state:"开始录像后显示实时画面");
            previewMessage.setVisibility(View.VISIBLE);
        }
    }
    private void refresh(){boolean active=RecorderService.active;status.setText(RecorderService.status);long t=RecorderService.startedAt==0?0:(SystemClock.elapsedRealtime()-RecorderService.startedAt)/1000;clock.setText(String.format(Locale.US,"%02d:%02d:%02d",t/3600,t/60%60,t%60));File d=Clips.dir(this);storage.setText(String.format(Locale.CHINA,"已保存 %d 段（本次） · 录像 %.2f GiB · 可用 %.1f GiB",RecorderService.count,Clips.used(d)/(double)Clips.GB,d.getUsableSpace()/(double)Clips.GB));start.setEnabled(!active&&!requestedStart&&!exporting);stop.setEnabled(active);lock.setEnabled(active&&RecorderService.startedAt>0);quality.setEnabled(!active);minutes.setEnabled(!active);quota.setEnabled(!active);audio.setEnabled(!active);settingsButton.setEnabled(!active);}
    private boolean granted(String p){return checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED;}
    private void requestStart(){
        if(RecorderService.active||exporting)return;
        ArrayList<String> need=new ArrayList<>();if(!granted(Manifest.permission.CAMERA))need.add(Manifest.permission.CAMERA);if(audio.isChecked()&&!granted(Manifest.permission.RECORD_AUDIO))need.add(Manifest.permission.RECORD_AUDIO);if(Build.VERSION.SDK_INT>=33&&!granted(Manifest.permission.POST_NOTIFICATIONS))need.add(Manifest.permission.POST_NOTIFICATIONS);
        if(!need.isEmpty()){requestedStart=true;requestPermissions(need.toArray(new String[0]),71);return;}launch();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] result){super.onRequestPermissionsResult(r,p,result);if(r==71){requestedStart=false;if(granted(Manifest.permission.CAMERA)&&(!audio.isChecked()||granted(Manifest.permission.RECORD_AUDIO))){if(Build.VERSION.SDK_INT>=33&&!granted(Manifest.permission.POST_NOTIFICATIONS))new AlertDialog.Builder(this).setMessage("通知权限未开启，锁屏时可能看不到录制控制。建议授权后再使用。是否仍开始？").setPositiveButton("仍然开始",(d,w)->launch()).setNegativeButton("取消",null).show();else launch();}else Toast.makeText(this,"需要相机权限；若选择录音还需要麦克风权限",Toast.LENGTH_LONG).show();}}
    private void launch(){
        saveSettings();
        int degrees=displayRotation();
        Intent i=new Intent(this,RecorderService.class).setAction(RecorderService.START).putExtra("quality",new int[]{720,1080}[quality.getSelectedItemPosition()]).putExtra("minutes",new int[]{1,3,5}[minutes.getSelectedItemPosition()]).putExtra("gb",new int[]{5,10,20,40}[quota.getSelectedItemPosition()]).putExtra("audio",audio.isChecked()).putExtra("rotation",degrees);
        try{startForegroundService(i);}catch(Exception e){Toast.makeText(this,"启动失败："+e.getMessage(),Toast.LENGTH_LONG).show();}
    }
    private void action(String a){if(RecorderService.active)try{startService(new Intent(this,RecorderService.class).setAction(a));}catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();}}
    private void showLibrary(){
        if(exporting){Toast.makeText(this,"正在导出，请稍后",Toast.LENGTH_SHORT).show();return;}
        File[] a=Clips.files(Clips.dir(this));ArrayList<File> list=new ArrayList<>();ArrayList<String> labels=new ArrayList<>();
        for(int k=a.length-1;k>=0;k--){File f=a[k];boolean part=f.getName().endsWith(".part");if(part&&RecorderService.active)continue;list.add(f);labels.add((Clips.locked(f)?"[锁定] ":part?"[未完成] ":"")+f.getName()+String.format(Locale.CHINA,"\n%.1f MB",f.length()/1048576.0));}
        if(list.isEmpty()){new AlertDialog.Builder(this).setTitle("录像库").setMessage("暂无已完成视频").setPositiveButton("关闭",null).show();return;}
        new AlertDialog.Builder(this).setTitle("录像库 · "+list.size()+" 个文件").setItems(labels.toArray(new String[0]),(d,w)->clipMenu(list.get(w))).setNegativeButton("关闭",null).show();
    }
    private void clipMenu(File f){boolean part=f.getName().endsWith(".part");String[] options=part?new String[]{"导出原始文件（尝试恢复用）","删除"}:new String[]{"播放","导出到系统相册","删除"};new AlertDialog.Builder(this).setTitle(f.getName()).setItems(options,(d,w)->{if(!part&&w==0)play(f);else if(w==options.length-2)export(f,part);else new AlertDialog.Builder(this).setMessage("确认永久删除此文件？").setPositiveButton("删除",(x,y)->{Toast.makeText(this,Clips.delete(f)?"已删除":"删除失败",Toast.LENGTH_SHORT).show();showLibrary();}).setNegativeButton("取消",null).show();}).setNegativeButton("返回",(d,w)->showLibrary()).show();}
    private void play(File f){
        if(!f.exists()){Toast.makeText(this,"文件已被循环清理",Toast.LENGTH_SHORT).show();return;}
        Clips.setBusy(f);VideoView video=new VideoView(this);MediaController mc=new MediaController(this);mc.setAnchorView(video);video.setMediaController(mc);video.setVideoPath(f.getAbsolutePath());
        player=new Dialog(this);player.setContentView(video);player.setOnDismissListener(d->{video.stopPlayback();Clips.setBusy(null);player=null;});player.show();if(player.getWindow()!=null)player.getWindow().setLayout(-1,-1);video.setOnErrorListener((m,a,b)->{Toast.makeText(this,"无法播放此视频",Toast.LENGTH_LONG).show();return false;});video.start();
    }
    private void export(File f,boolean part){
        if(exporting)return;exporting=true;Clips.setBusy(f);Toast.makeText(this,"正在导出",Toast.LENGTH_SHORT).show();
        new Thread(()->{Uri uri=null;String result;try{
            ContentValues v=new ContentValues();v.put(MediaStore.MediaColumns.DISPLAY_NAME,f.getName());v.put(MediaStore.MediaColumns.MIME_TYPE,part?"application/octet-stream":"video/mp4");v.put(MediaStore.MediaColumns.RELATIVE_PATH,part?Environment.DIRECTORY_DOWNLOADS+"/RideDashcam":Environment.DIRECTORY_MOVIES+"/RideDashcam");v.put(MediaStore.MediaColumns.IS_PENDING,1);
            uri=getContentResolver().insert(part?MediaStore.Downloads.EXTERNAL_CONTENT_URI:MediaStore.Video.Media.EXTERNAL_CONTENT_URI,v);if(uri==null)throw new IOException("无法创建导出文件");
            try(InputStream in=new FileInputStream(f);OutputStream out=getContentResolver().openOutputStream(uri)){if(out==null)throw new IOException("无法写入");byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);}
            v.clear();v.put(MediaStore.MediaColumns.IS_PENDING,0);getContentResolver().update(uri,v,null,null);result=part?"已导出到下载目录":"已导出到 Movies/RideDashcam";
        }catch(Exception e){if(uri!=null)try{getContentResolver().delete(uri,null,null);}catch(Exception ignored){}result="导出失败："+e.getMessage();}finally{Clips.setBusy(null);}String msg=result;runOnUiThread(()->{exporting=false;Toast.makeText(this,msg,Toast.LENGTH_LONG).show();refresh();});}).start();
    }
}
