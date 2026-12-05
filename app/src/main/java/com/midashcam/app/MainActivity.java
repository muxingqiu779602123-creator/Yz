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
    private TextView status,clock,storage,previewMessage,savedClips;
    private TextureView liveImage;
    private LivePreview live;
    private LinearLayout settingsPanel,rail,recordControls;
    private ScrollView railScroll;
    private Button settingsButton,latestButton,recordButton,lock,railToggle,orientationButton;
    private FrameLayout screenRoot;
    private int screenMode=0,lastRotation=-1,safeRight=0;
    private final android.hardware.display.DisplayManager.DisplayListener displayListener=new android.hardware.display.DisplayManager.DisplayListener(){
        public void onDisplayAdded(int id){}
        public void onDisplayRemoved(int id){}
        public void onDisplayChanged(int id){if(resumed&&id==getWindowManager().getDefaultDisplay().getDisplayId())updateOrientation();}
    };
    private Spinner quality,minutes,quota;
    private CheckBox audio;
    private boolean requestedStart=false,exporting=false,resumed=false,railHidden=false;
    private ReplayPanel replay;
    private volatile File[] cached=new File[0];
    private final java.util.concurrent.ExecutorService disk=java.util.concurrent.Executors.newSingleThreadExecutor();
    private boolean scanning=false;
    private long lastScan;
    private final Runnable tick=new Runnable(){public void run(){refresh();if(resumed)ui.postDelayed(this,1000);}};
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(size);t.setPadding(0,dp(5),0,dp(5));return t;}
    private LinearLayout stack(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private void pad(LinearLayout l){l.setPadding(dp(16),dp(12),dp(16),dp(12));}
    private Button button(String label,int color){Button b=new Button(this);b.setText(label);b.setTextColor(WHITE);b.setTextSize(12);b.setAllCaps(false);b.setMinHeight(dp(40));b.setMinimumHeight(dp(40));b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(color));return b;}
    private Spinner spinner(String[] choices,int idx){Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,choices);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);s.setSelection(idx);return s;}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        immersive();
        screenMode=Math.max(0,Math.min(2,getSharedPreferences("settings",MODE_PRIVATE).getInt("screenMode",0)));
        FrameLayout root=new FrameLayout(this);screenRoot=root;root.setBackgroundColor(0xff050707);setContentView(root);
        liveImage=new TextureView(this);root.addView(liveImage,new FrameLayout.LayoutParams(-1,-1));
        previewMessage=text("开始录像后显示实时画面",16,MUTED);previewMessage.setGravity(Gravity.CENTER);root.addView(previewMessage,new FrameLayout.LayoutParams(-1,-1));
        live=new LivePreview(liveImage,()->{if(!isFinishing()&&recordButton!=null)refresh();});
        replay=new ReplayPanel(this,this::closeReplay,()->stepReplay(-1),()->stepReplay(1));root.addView(replay,new FrameLayout.LayoutParams(-1,-1));
        railScroll=new ScrollView(this);railScroll.setFillViewport(false);railScroll.setBackgroundColor(0xcc111b1b);
        rail=stack();rail.setPadding(dp(8),dp(4),dp(8),dp(4));railScroll.addView(rail);
        FrameLayout.LayoutParams rp=new FrameLayout.LayoutParams(dp(178),-1,Gravity.RIGHT);root.addView(railScroll,rp);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            int safe=0;
            if(insets.getDisplayCutout()!=null)safe=insets.getDisplayCutout().getSafeInsetRight();
            safeRight=safe;rail.setPadding(dp(6),dp(4),dp(6)+safeRight,dp(4));layoutRail();return insets;
        });
        railToggle=button("隐藏 ›",CARD);rail.addView(railToggle);railToggle.setOnClickListener(v->toggleRail(root));
        TextView title=text("RIDE  /  V4.1",12,MUTED);rail.addView(title);
        orientationButton=button(orientationLabel(),CARD);rail.addView(orientationButton);orientationButton.setOnClickListener(v->chooseOrientation());
        status=text("待机",13,WHITE);status.setMaxLines(2);rail.addView(status);
        clock=text("00:00:00",24,WHITE);rail.addView(clock);
        recordControls=stack();rail.addView(recordControls);
        recordButton=button("● 开始录像",RED);recordControls.addView(recordButton);lock=button("紧急锁定",TEAL);recordControls.addView(lock);
        latestButton=button("▶ 最新录像",TEAL);recordControls.addView(latestButton);
        LinearLayout options=new LinearLayout(this);Button library=button("录像库",CARD);settingsButton=button("设置",CARD);
        options.setOrientation(LinearLayout.VERTICAL);options.addView(library,new LinearLayout.LayoutParams(-1,-2));options.addView(settingsButton,new LinearLayout.LayoutParams(-1,-2));recordControls.addView(options);
        rail.addView(replay.controls());
        savedClips=text("暂无已保存录像",11,MUTED);rail.addView(savedClips);storage=text("",10,MUTED);rail.addView(storage);
        settingsPanel=stack();pad(settingsPanel);
        SharedPreferences p=getSharedPreferences("settings",MODE_PRIVATE);
        settingsPanel.addView(text("分辨率 / 目标帧率",14,MUTED));quality=spinner(new String[]{"720p / 30fps","1080p / 30fps"},p.getInt("quality",1));settingsPanel.addView(quality);
        settingsPanel.addView(text("回看更新间隔（按码率估算）",14,MUTED));minutes=spinner(new String[]{"约 15 秒","约 30 秒","约 1 分钟","约 3 分钟","约 5 分钟"},Math.min(4,p.getInt("minutes",0)));settingsPanel.addView(minutes);
        settingsPanel.addView(text("录像空间上限（包含锁定文件）",14,MUTED));quota=spinner(new String[]{"5 GiB","10 GiB","20 GiB","40 GiB"},p.getInt("quota",1));settingsPanel.addView(quota);
        audio=new CheckBox(this);audio.setText("同时录制麦克风声音");audio.setChecked(p.getBoolean("audio",false));settingsPanel.addView(audio);
        settingsPanel.addView(text("全屏取景可能裁切边缘。自动方向跟随手机系统旋转设置。录制期间旋转仅改变界面和取景方向，保存的视频方向按本次录像开始时固定。回看已完成片段时不暂停录像。请停车后操作。",13,MUTED));
        recordButton.setOnClickListener(v->{if(RecorderService.active)action(RecorderService.STOP);else requestStart();});
        lock.setOnClickListener(v->action(RecorderService.LOCK));latestButton.setOnClickListener(v->playLatest());library.setOnClickListener(v->showLibrary());settingsButton.setOnClickListener(v->showSettings());
        applyOrientation();layoutRail();refresh();
    }
    private String orientationLabel(){return new String[]{"方向：自动","方向：横屏","方向：竖屏"}[screenMode];}
    private void chooseOrientation(){
        AlertDialog d=new AlertDialog.Builder(this).setTitle("屏幕方向").setSingleChoiceItems(new String[]{"自动（跟随系统旋转）","锁定横屏","锁定竖屏"},screenMode,(dialog,which)->{
            screenMode=which;getSharedPreferences("settings",MODE_PRIVATE).edit().putInt("screenMode",which).apply();orientationButton.setText(orientationLabel());dialog.dismiss();applyOrientation();
        }).setNegativeButton("关闭",null).create();rightDialog(d);
    }
    private void applyOrientation(){
        int target=screenMode==1?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:screenMode==2?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER;
        if(getRequestedOrientation()!=target)setRequestedOrientation(target);
        if(screenRoot!=null)screenRoot.post(this::updateOrientation);
    }
    private void layoutRail(){
        if(railScroll==null||screenRoot==null)return;
        boolean portrait=getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_PORTRAIT;
        int width=dp(portrait?126:178)+safeRight;
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)railScroll.getLayoutParams();
        if(lp.width!=width){lp.width=width;railScroll.setLayoutParams(lp);}
        if(showRailButton!=null){FrameLayout.LayoutParams sp=(FrameLayout.LayoutParams)showRailButton.getLayoutParams();if(sp.rightMargin!=safeRight){sp.rightMargin=safeRight;showRailButton.setLayoutParams(sp);}}
    }
    private void updateOrientation(){
        if(isDestroyed()||live==null)return;
        int r=displayRotation();if(lastRotation!=r){lastRotation=r;live.orientation(r);}layoutRail();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration cfg){
        super.onConfigurationChanged(cfg);immersive();layoutRail();if(screenRoot!=null){screenRoot.requestApplyInsets();screenRoot.post(()->{lastRotation=-1;updateOrientation();});}
    }
    private Button showRailButton;
    private void toggleRail(FrameLayout root){
        railHidden=!railHidden;railScroll.setVisibility(railHidden?View.GONE:View.VISIBLE);
        if(showRailButton==null){showRailButton=button("‹ 控制",CARD);FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(dp(84),-2,Gravity.RIGHT|Gravity.TOP);p.topMargin=dp(8);p.rightMargin=safeRight;root.addView(showRailButton,p);showRailButton.setOnClickListener(v->toggleRail(root));}
        showRailButton.setVisibility(railHidden?View.VISIBLE:View.GONE);
    }
    private void immersive(){
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        if(Build.VERSION.SDK_INT>=30&&getWindow().getInsetsController()!=null){getWindow().getInsetsController().setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);getWindow().getInsetsController().hide(WindowInsets.Type.systemBars());}
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused)immersive();}
    private void rightDialog(AlertDialog d){d.show();Window win=d.getWindow();if(win!=null){win.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);win.setLayout(Math.min(dp(350),getResources().getDisplayMetrics().widthPixels),-2);}}
    private void showSettings(){
        if(RecorderService.active)return;
        if(settingsPanel.getParent() instanceof ViewGroup)((ViewGroup)settingsPanel.getParent()).removeView(settingsPanel);
        ScrollView v=new ScrollView(this);v.addView(settingsPanel);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("录像设置").setView(v).setPositiveButton("完成",(x,y)->saveSettings()).create();
        d.setOnDismissListener(x->{saveSettings();v.removeView(settingsPanel);immersive();});rightDialog(d);
    }
    private void saveSettings(){
        getSharedPreferences("settings",MODE_PRIVATE).edit().putInt("quality",quality.getSelectedItemPosition()).putInt("minutes",minutes.getSelectedItemPosition()).putInt("quota",quota.getSelectedItemPosition()).putBoolean("audio",audio.isChecked()).apply();
    }
    private int displayRotation(){
        int r=getWindowManager().getDefaultDisplay().getRotation();
        return r==Surface.ROTATION_90?90:r==Surface.ROTATION_180?180:r==Surface.ROTATION_270?270:0;
    }
    @Override protected void onResume(){
        super.onResume();resumed=true;immersive();lastRotation=-1;updateOrientation();LivePreview.visibility(!replay.showing());
        getSystemService(android.hardware.display.DisplayManager.class).registerDisplayListener(displayListener,ui);
        ui.removeCallbacks(tick);ui.post(tick);
    }
    @Override protected void onPause(){
        resumed=false;getSystemService(android.hardware.display.DisplayManager.class).unregisterDisplayListener(displayListener);ui.removeCallbacks(tick);closeReplay();LivePreview.visibility(false);super.onPause();
    }
    @Override protected void onDestroy(){
        resumed=false;ui.removeCallbacksAndMessages(null);if(replay!=null)replay.dispose();disk.shutdownNow();super.onDestroy();
    }
    private void setText(TextView view,String text){if(!text.contentEquals(view.getText()))view.setText(text);}
    private void refresh(){
        if(recordButton==null)return;
        if(resumed)updateOrientation();
        boolean active=RecorderService.active;setText(status,RecorderService.status);
        long t=RecorderService.startedAt==0?0:(SystemClock.elapsedRealtime()-RecorderService.startedAt)/1000;
        setText(clock,String.format(Locale.US,"%02d:%02d:%02d",t/3600,t/60%60,t%60));
        setText(recordButton,active?"■ 停止保存":"● 开始录像");
        recordButton.setEnabled(active||(!requestedStart&&!exporting&&LivePreview.ready()));
        lock.setEnabled(active&&RecorderService.startedAt>0);quality.setEnabled(!active);minutes.setEnabled(!active);quota.setEnabled(!active);audio.setEnabled(!active);settingsButton.setEnabled(!active);
        latestButton.setEnabled(cached.length>0&&!exporting);
        if(!replay.showing()){
            liveImage.setAlpha(1f);
            previewMessage.setVisibility(active&&RecorderService.previewOn?View.GONE:View.VISIBLE);
            if(previewMessage.getVisibility()==View.VISIBLE)setText(previewMessage,active?LivePreview.state:"开始录像后显示实时画面");
        }
        if(resumed&&!scanning&&SystemClock.elapsedRealtime()-lastScan>=3000){
            scanning=true;lastScan=SystemClock.elapsedRealtime();
            disk.execute(()->{File dir=Clips.dir(this);File[] all=Clips.files(dir);long bytes=0;ArrayList<File> valid=new ArrayList<>();
                for(File f:all){long n=f.length();bytes+=n;if(f.getName().endsWith(".mp4")&&n>0)valid.add(f);}
                File[] saved=valid.toArray(new File[0]);String space=String.format(Locale.CHINA,"录像 %.1fG / 可用 %.1fG",bytes/(double)Clips.GB,dir.getUsableSpace()/(double)Clips.GB);
                String detail=saved.length==0?"暂无已保存录像":"已保存 "+saved.length+" 段";
                ui.post(()->{if(isDestroyed())return;cached=saved;setText(storage,space);setText(savedClips,detail);latestButton.setEnabled(saved.length>0&&!exporting);scanning=false;});
            });
        }
    }
    private boolean granted(String p){return checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED;}
    private void requestStart(){
        if(RecorderService.active||exporting||!LivePreview.ready())return;
        closeReplay();
        ArrayList<String> need=new ArrayList<>();if(!granted(Manifest.permission.CAMERA))need.add(Manifest.permission.CAMERA);if(audio.isChecked()&&!granted(Manifest.permission.RECORD_AUDIO))need.add(Manifest.permission.RECORD_AUDIO);if(Build.VERSION.SDK_INT>=33&&!granted(Manifest.permission.POST_NOTIFICATIONS))need.add(Manifest.permission.POST_NOTIFICATIONS);
        if(!need.isEmpty()){requestedStart=true;requestPermissions(need.toArray(new String[0]),71);return;}launch();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] result){super.onRequestPermissionsResult(r,p,result);if(r==71){requestedStart=false;if(granted(Manifest.permission.CAMERA)&&(!audio.isChecked()||granted(Manifest.permission.RECORD_AUDIO))){if(Build.VERSION.SDK_INT>=33&&!granted(Manifest.permission.POST_NOTIFICATIONS))new AlertDialog.Builder(this).setMessage("通知权限未开启，锁屏时可能看不到录制控制。建议授权后再使用。是否仍开始？").setPositiveButton("仍然开始",(d,w)->launch()).setNegativeButton("取消",null).show();else launch();}else Toast.makeText(this,"需要相机权限；若选择录音还需要麦克风权限",Toast.LENGTH_LONG).show();}}
    private void launch(){
        saveSettings();
        live.orientation(displayRotation());LivePreview.visibility(true);
        int degrees=displayRotation();
        Intent i=new Intent(this,RecorderService.class).setAction(RecorderService.START).putExtra("quality",new int[]{720,1080}[quality.getSelectedItemPosition()]).putExtra("seconds",new int[]{15,30,60,180,300}[minutes.getSelectedItemPosition()]).putExtra("gb",new int[]{5,10,20,40}[quota.getSelectedItemPosition()]).putExtra("audio",audio.isChecked()).putExtra("rotation",degrees);
        try{startForegroundService(i);}catch(Exception e){Toast.makeText(this,"启动失败："+e.getMessage(),Toast.LENGTH_LONG).show();}
    }
    private void action(String a){if(RecorderService.active)try{startService(new Intent(this,RecorderService.class).setAction(a));}catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();}}
    private void showLibrary(){
        if(exporting){Toast.makeText(this,"正在导出，请稍后",Toast.LENGTH_SHORT).show();return;}
        File[] a=Clips.files(Clips.dir(this));ArrayList<File> list=new ArrayList<>();ArrayList<String> labels=new ArrayList<>();
        for(int k=a.length-1;k>=0;k--){File f=a[k];boolean part=f.getName().endsWith(".part");if(part&&RecorderService.active)continue;list.add(f);labels.add((Clips.locked(f)?"[锁定] ":part?"[未完成] ":"")+f.getName()+String.format(Locale.CHINA,"\n%.1f MB",f.length()/1048576.0));}
        labels.add("从系统文件打开视频（含旧版本已导出视频）");
        rightDialog(new AlertDialog.Builder(this).setTitle("录像库 · "+list.size()+" 个文件").setItems(labels.toArray(new String[0]),(d,w)->{if(w==list.size())pickVideo();else clipMenu(list.get(w));}).setNegativeButton("关闭",null).create());
    }
    private void clipMenu(File f){boolean part=f.getName().endsWith(".part");String[] options=part?new String[]{"导出原始文件（尝试恢复用）","删除"}:new String[]{"播放","导出到系统相册","删除"};new AlertDialog.Builder(this).setTitle(f.getName()).setItems(options,(d,w)->{if(!part&&w==0)play(f);else if(w==options.length-2)export(f,part);else new AlertDialog.Builder(this).setMessage("确认永久删除此文件？").setPositiveButton("删除",(x,y)->{Toast.makeText(this,Clips.delete(f)?"已删除":"删除失败",Toast.LENGTH_SHORT).show();showLibrary();}).setNegativeButton("取消",null).show();}).setNegativeButton("返回",(d,w)->showLibrary()).show();}
    private File[] playable(){return cached;}
    private void playLatest(){File[] f=playable();if(f.length==0){Toast.makeText(this,"当前片段尚未保存",Toast.LENGTH_SHORT).show();return;}play(f[f.length-1]);}
    private void stepReplay(int step){
        File now=replay.current();if(now==null)return;File[] all=playable();int idx=-1;
        for(int i=0;i<all.length;i++)if(all[i].equals(now)||all[i].getName().replaceFirst("^LOCK_","").equals(now.getName().replaceFirst("^LOCK_",""))){idx=i;break;}
        int next=idx+step;if(idx<0||next<0||next>=all.length){Toast.makeText(this,"没有更多已保存片段",Toast.LENGTH_SHORT).show();return;}play(all[next]);
    }
    private void closeReplay(){if(replay!=null&&replay.showing()){replay.close();liveImage.setAlpha(1f);recordControls.setVisibility(View.VISIBLE);LivePreview.visibility(resumed);refresh();}}
    private void play(File f){
        if(exporting)return;
        if(!f.isFile()){Toast.makeText(this,"文件不存在或已被循环清理",Toast.LENGTH_SHORT).show();return;}
        LivePreview.visibility(false);liveImage.setAlpha(0f);previewMessage.setVisibility(View.GONE);recordControls.setVisibility(View.GONE);replay.open(f);railScroll.smoothScrollTo(0,0);
    }
    private void pickVideo(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("video/*");
        try{startActivityForResult(i,99);}catch(Exception e){Toast.makeText(this,"没有系统文件选择器",Toast.LENGTH_SHORT).show();}
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(req==99&&result==RESULT_OK&&data!=null&&data.getData()!=null){Uri u=data.getData();ui.post(()->{if(!isFinishing()){LivePreview.visibility(false);liveImage.setAlpha(0f);previewMessage.setVisibility(View.GONE);recordControls.setVisibility(View.GONE);replay.open(u);}});}
    }
    @Override public void onBackPressed(){if(replay.showing())closeReplay();else super.onBackPressed();}
    private void export(File f,boolean part){
        if(exporting)return;closeReplay();exporting=true;Clips.setBusy(f);Toast.makeText(this,"正在导出",Toast.LENGTH_SHORT).show();
        new Thread(()->{Uri uri=null;String result;try{
            ContentValues v=new ContentValues();v.put(MediaStore.MediaColumns.DISPLAY_NAME,f.getName());v.put(MediaStore.MediaColumns.MIME_TYPE,part?"application/octet-stream":"video/mp4");v.put(MediaStore.MediaColumns.RELATIVE_PATH,part?Environment.DIRECTORY_DOWNLOADS+"/RideDashcam":Environment.DIRECTORY_MOVIES+"/RideDashcam");v.put(MediaStore.MediaColumns.IS_PENDING,1);
            uri=getContentResolver().insert(part?MediaStore.Downloads.EXTERNAL_CONTENT_URI:MediaStore.Video.Media.EXTERNAL_CONTENT_URI,v);if(uri==null)throw new IOException("无法创建导出文件");
            try(InputStream in=new FileInputStream(f);OutputStream out=getContentResolver().openOutputStream(uri)){if(out==null)throw new IOException("无法写入");byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);}
            v.clear();v.put(MediaStore.MediaColumns.IS_PENDING,0);getContentResolver().update(uri,v,null,null);result=part?"已导出到下载目录":"已导出到 Movies/RideDashcam";
        }catch(Exception e){if(uri!=null)try{getContentResolver().delete(uri,null,null);}catch(Exception ignored){}result="导出失败："+e.getMessage();}finally{Clips.setBusy(null);}String msg=result;runOnUiThread(()->{exporting=false;Toast.makeText(this,msg,Toast.LENGTH_LONG).show();refresh();});}).start();
    }
}
