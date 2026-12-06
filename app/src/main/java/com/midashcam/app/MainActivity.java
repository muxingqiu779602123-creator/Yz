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
    private TextView status,clock,storage,previewMessage,savedClips,gpsStatus;
    private FrameLayout hudLayer;
    private FrameLayout sleepHud;
    private TextView sleepDot,sleepTime,sleepHint;
    private boolean sleepMode=false,libraryOpen=false;
    private long lastTouch=0;
    private ClipGallery gallery;
    private Spinner sleepDelay,stabilization;
    private TextView stabLabel;
    private LinearLayout topHud,leftHud,rightHud;
    private SpeedHud speedHud;
    private StandbyCamera standby;
    private boolean starting=false,initialPermissionsAsked=false,dimmed=false,gpsListening=false;
    private int satellites=0;
    private android.location.Location lastFix;
    private android.location.LocationManager gps;
    private final android.location.LocationListener fixes=new android.location.LocationListener(){public void onLocationChanged(android.location.Location x){lastFix=x;updateGps();} public void onProviderEnabled(String p){} public void onProviderDisabled(String p){lastFix=null;updateGps();} public void onStatusChanged(String p,int s,Bundle b){} };
    private final android.location.GnssStatus.Callback satelliteCallback=new android.location.GnssStatus.Callback(){@Override public void onSatelliteStatusChanged(android.location.GnssStatus x){satellites=0;for(int i=0;i<x.getSatelliteCount();i++)if(x.usedInFix(i))satellites++;updateGps();}};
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
    private Spinner quality,minutes,quota,previewMode,previewCorrection;
    private CheckBox audio;
    private boolean requestedStart=false,exporting=false,resumed=false,railHidden=false;
    private boolean carPending=false,carStarting=false; private long carDeadline; private CheckBox carMode;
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
    private android.graphics.drawable.GradientDrawable pill(int color,int radius){
        android.graphics.drawable.GradientDrawable x=new android.graphics.drawable.GradientDrawable();x.setColor(color);x.setCornerRadius(dp(radius));return x;
    }
    private Button overlay(String label,String description,int color,int size){
        Button b=new Button(this);b.setText(label);b.setContentDescription(description);b.setAllCaps(false);b.setTextColor(WHITE);b.setTextSize(size);b.setPadding(dp(3),0,dp(3),0);b.setMinHeight(0);b.setMinimumHeight(0);b.setMinWidth(0);b.setMinimumWidth(0);b.setBackground(pill(color,18));return b;
    }
    private void place(View v,int width,int height,int gravity,int x,int y){
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(width,height,gravity);
        p.leftMargin=dp(x);p.rightMargin=dp(x);p.topMargin=dp(y);p.bottomMargin=dp(y);hudLayer.addView(v,p);
    }
    private void side(LinearLayout box,Button b){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(50),dp(48));p.bottomMargin=dp(8);box.addView(b,p);}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);immersive();
        screenMode=Math.max(0,Math.min(2,getSharedPreferences("settings",MODE_PRIVATE).getInt("screenMode",0)));
        FrameLayout root=new FrameLayout(this);screenRoot=root;root.setBackgroundColor(0xff050707);setContentView(root);
        liveImage=new TextureView(this);root.addView(liveImage,new FrameLayout.LayoutParams(-1,-1));
        previewMessage=text("正在启动取景",16,WHITE);previewMessage.setGravity(Gravity.CENTER);root.addView(previewMessage,new FrameLayout.LayoutParams(-1,-1));
        live=new LivePreview(liveImage,()->{if(!isFinishing()&&recordButton!=null){refresh();syncStandby();}});
        standby=new StandbyCamera(this,()->{if(!isFinishing()&&recordButton!=null){live.orientation(displayRotation());refresh();}});
        replay=new ReplayPanel(this,this::closeReplay,()->stepReplay(-1),()->stepReplay(1));root.addView(replay,new FrameLayout.LayoutParams(-1,-1));
        railScroll=new ScrollView(this);railScroll.setBackgroundColor(0xc0111919);rail=stack();rail.setPadding(dp(8),dp(6),dp(8),dp(6));railScroll.addView(rail);rail.addView(replay.controls());
        root.addView(railScroll,new FrameLayout.LayoutParams(dp(178),-1,Gravity.RIGHT));railScroll.setVisibility(View.GONE);
        hudLayer=new FrameLayout(this);root.addView(hudLayer,new FrameLayout.LayoutParams(-1,-1));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets i=android.graphics.Insets.NONE;
            if(Build.VERSION.SDK_INT>=30)i=insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout()|WindowInsets.Type.systemBars());
            else if(insets.getDisplayCutout()!=null)i=android.graphics.Insets.of(insets.getDisplayCutout().getSafeInsetLeft(),insets.getDisplayCutout().getSafeInsetTop(),insets.getDisplayCutout().getSafeInsetRight(),insets.getDisplayCutout().getSafeInsetBottom());
            safeRight=i.right;hudLayer.setPadding(i.left,i.top,i.right,i.bottom);layoutRail();return insets;
        });
        topHud=stack();topHud.setPadding(dp(10),dp(5),dp(10),dp(5));topHud.setBackground(pill(0x77000000,12));
        status=text("待机",14,WHITE);status.setMaxLines(2);topHud.addView(status);
        clock=text("00:00:00",18,WHITE);topHud.addView(clock);
        gpsStatus=text("GPS · 未定位",12,WHITE);topHud.addView(gpsStatus);
        stabLabel=text("防抖：自动",12,WHITE);topHud.addView(stabLabel);
        storage=text("",11,MUTED);topHud.addView(storage);savedClips=text("",11,MUTED);topHud.addView(savedClips);
        place(topHud,-2,-2,Gravity.TOP|Gravity.LEFT,12,8);
        leftHud=stack();rightHud=stack();
        lock=overlay("锁定","紧急锁定视频",0x99000000,12);side(leftHud,lock);lock.setOnClickListener(v->action(RecorderService.LOCK));
        orientationButton=overlay("旋转","屏幕方向",0x99000000,12);side(leftHud,orientationButton);orientationButton.setOnClickListener(v->chooseOrientation());
        Button dim=overlay("息屏","低亮度录像提示",0x99000000,12);side(rightHud,dim);dim.setOnClickListener(v->{if(RecorderService.active&&RecorderService.startedAt>0)enterSleep();else Toast.makeText(this,"开始录像后可进入息屏提示模式",Toast.LENGTH_SHORT).show();});
        latestButton=overlay("回看","播放最近已保存片段",0x99000000,12);side(rightHud,latestButton);latestButton.setOnClickListener(v->playLatest());
        place(leftHud,-2,-2,Gravity.LEFT|Gravity.CENTER_VERTICAL,10,0);place(rightHud,-2,-2,Gravity.RIGHT|Gravity.CENTER_VERTICAL,10,0);
        speedHud=new SpeedHud(this);FrameLayout.LayoutParams sp=new FrameLayout.LayoutParams(dp(220),dp(100),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);sp.bottomMargin=dp(88);hudLayer.addView(speedHud,sp);
        recordControls=new LinearLayout(this);recordControls.setOrientation(LinearLayout.HORIZONTAL);recordControls.setGravity(Gravity.CENTER);recordControls.setPadding(dp(5),dp(3),dp(5),dp(3));recordControls.setBackground(pill(0x99000000,42));
        settingsButton=overlay("设置","录像设置",0x77000000,13);recordControls.addView(settingsButton,new LinearLayout.LayoutParams(dp(66),dp(52)));
        recordButton=overlay("●","开始或停止录像",RED,30);recordButton.setBackground(pill(RED,50));LinearLayout.LayoutParams rec=new LinearLayout.LayoutParams(dp(70),dp(70));rec.leftMargin=dp(6);rec.rightMargin=dp(6);recordControls.addView(recordButton,rec);
        Button library=overlay("录像库","打开录像库",0x77000000,13);recordControls.addView(library,new LinearLayout.LayoutParams(dp(66),dp(52)));
        place(recordControls,-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,0,9);
        settingsPanel=stack();pad(settingsPanel);
        SharedPreferences p=getSharedPreferences("settings",MODE_PRIVATE);
        carMode=new CheckBox(this);carMode.setText("车载模式：接入有线电源自动录像");carMode.setChecked(p.getBoolean(PowerWakeService.KEY,false));settingsPanel.addView(carMode);
        carMode.setOnCheckedChangeListener((v,on)->{p.edit().putBoolean(PowerWakeService.KEY,on).remove("carSuppressed").apply();updateCarScreen();});
        Button wakeButton=button("授权车载自动唤醒",CARD);settingsPanel.addView(wakeButton);
        wakeButton.setOnClickListener(v->{saveSettings();try{startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));}catch(Exception ignored){}});
        settingsPanel.addView(text("仅供专用旧手机。首次手动授权相机、通知，启用记录仪车载唤醒服务。服务只监听供电，不读取其他APP或操作手势。断电30秒后保存，恢复供电取消停止。安全锁屏、强行停止和厂商限制可能阻止自动启动。",12,MUTED));
        settingsPanel.addView(text("录像自动息屏提示",14,MUTED));
        sleepDelay=spinner(new String[]{"关闭自动息屏","15 秒","30 秒","60 秒","120 秒"},Math.max(0,Math.min(4,p.getInt("sleepDelay",2))));settingsPanel.addView(sleepDelay);
        settingsPanel.addView(text("黑屏仅保留红色录像标记和计时，轻点恢复。按电源键真正锁屏时由系统通知提示。",12,MUTED));
        settingsPanel.addView(text("取景比例（仅影响屏幕）",14,MUTED));
        previewMode=spinner(new String[]{"等比例全屏（居中裁切）","完整原比例（允许黑边）"},Math.max(0,Math.min(1,p.getInt("previewMode",0))));settingsPanel.addView(previewMode);
        settingsPanel.addView(text("取景方向微调（默认自动）",14,MUTED));
        previewCorrection=spinner(new String[]{"自动 / 0°","顺时针 90°","180°","逆时针 90°"},Math.max(0,Math.min(3,p.getInt("previewCorrection",0))));settingsPanel.addView(previewCorrection);
        live.presentation(previewMode.getSelectedItemPosition()==0,90*previewCorrection.getSelectedItemPosition());
        settingsPanel.addView(text("视频防抖（实际保存的视频）",14,MUTED));
        stabilization=spinner(new String[]{"自动防抖（优先 EIS）","关闭防抖","仅光学防抖 OIS"},Math.max(0,Math.min(2,p.getInt("stabilization",0))));settingsPanel.addView(stabilization);
        settingsPanel.addView(text("自动检测相机支持的模式。录像状态栏显示相机实际返回的防抖状态。电子防抖可能裁切画面，不能完全消除剧烈震动。",12,MUTED));
        settingsPanel.addView(text("分辨率 / 目标帧率",14,MUTED));quality=spinner(new String[]{"720p / 30fps","1080p / 30fps"},p.getInt("quality",1));settingsPanel.addView(quality);
        settingsPanel.addView(text("循环切片（按码率估算）",14,MUTED));minutes=spinner(new String[]{"约 15 秒","约 30 秒","约 1 分钟","约 3 分钟","约 5 分钟"},Math.min(4,p.getInt("minutes",2)));settingsPanel.addView(minutes);
        settingsPanel.addView(text("录像空间上限（包含锁定文件）",14,MUTED));quota=spinner(new String[]{"5 GiB","10 GiB","20 GiB","40 GiB"},p.getInt("quota",1));settingsPanel.addView(quota);
        audio=new CheckBox(this);audio.setText("同时录制麦克风声音");audio.setChecked(p.getBoolean("audio",false));settingsPanel.addView(audio);
        Button gpsButton=button("启用 GPS 速度",CARD);settingsPanel.addView(gpsButton);gpsButton.setOnClickListener(v->requestGps());
        settingsPanel.addView(text("全屏取景保持比例并居中裁切；完整比例模式保留全部画面。方向微调仅影响预览。GPS仅用于屏幕显示，不上传，不写入录像。旋转手机只改变取景方向，录像方向按开始时固定。请停车后操作。",13,MUTED));
        recordButton.setOnClickListener(v->{if(RecorderService.active)action(RecorderService.STOP);else if(!starting)requestStart();});library.setOnClickListener(v->showLibrary());settingsButton.setOnClickListener(v->showSettings());
        buildSleepHud(root);
        Button backToGallery=button("全部录像",CARD);rail.addView(backToGallery);backToGallery.setOnClickListener(v->showLibrary());
        applyOrientation();layoutRail();root.requestApplyInsets();lastTouch=SystemClock.elapsedRealtime();acceptCarIntent(getIntent());updateCarScreen();refresh();
    }
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);acceptCarIntent(i);}
    private void acceptCarIntent(Intent i){
        if(!PowerWakeService.valid(this,i))return;
        carPending=true;carDeadline=SystemClock.elapsedRealtime()+60000;setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void updateCarScreen(){
        if(PowerWakeService.enabled(this)&&!PowerWakeService.wired(this)&&!RecorderService.active&&!starting)
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void tryCarStart(){
        if(!carPending)return;
        if(!PowerWakeService.enabled(this)||!PowerWakeService.wired(this)||SystemClock.elapsedRealtime()>carDeadline){carPending=false;setTurnScreenOn(false);return;}
        if(RecorderService.active){carPending=false;PowerWakeService.consume(this);return;}
        if(!resumed||!hasWindowFocus()||starting||requestedStart||exporting||!LivePreview.ready()||libraryOpen||replay.showing())return;
        if(!granted(Manifest.permission.CAMERA)||(audio.isChecked()&&!granted(Manifest.permission.RECORD_AUDIO))){
            carPending=false;setTurnScreenOn(false);Toast.makeText(this,"请先手动授权并完成一次录像，再启用自动模式",Toast.LENGTH_LONG).show();return;
        }
        carPending=false;carStarting=true;PowerWakeService.consume(this);setTurnScreenOn(false);launch();
    }
    private void buildSleepHud(FrameLayout root){
        sleepHud=new FrameLayout(this);sleepHud.setBackgroundColor(0xff000000);sleepHud.setVisibility(View.GONE);sleepHud.setClickable(true);sleepHud.setContentDescription("录像进行中，点击恢复实时画面");
        LinearLayout center=stack();center.setGravity(Gravity.CENTER);
        sleepDot=text("● REC",18,0xffff4141);sleepDot.setGravity(Gravity.CENTER);center.addView(sleepDot);
        sleepTime=text("00:00:00",26,0xffaaaaaa);sleepTime.setGravity(Gravity.CENTER);sleepTime.setTypeface(android.graphics.Typeface.MONOSPACE);center.addView(sleepTime);
        sleepHint=text("轻点屏幕恢复",12,0xff666666);sleepHint.setGravity(Gravity.CENTER);center.addView(sleepHint);
        sleepHud.addView(center,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));root.addView(sleepHud,new FrameLayout.LayoutParams(-1,-1));
        sleepHud.setOnClickListener(v->exitSleep());
    }
    private void enterSleep(){
        if(sleepMode||!resumed||!RecorderService.active||RecorderService.startedAt<=0||libraryOpen||replay.showing())return;
        sleepMode=true;LivePreview.visibility(false);liveImage.setAlpha(0f);hudLayer.setVisibility(View.GONE);
        sleepHud.setVisibility(View.VISIBLE);
        WindowManager.LayoutParams p=getWindow().getAttributes();p.screenBrightness=0.03f;getWindow().setAttributes(p);
        updateSleep();
    }
    private void exitSleep(){
        lastTouch=SystemClock.elapsedRealtime();
        if(!sleepMode)return;
        sleepMode=false;sleepHud.setVisibility(View.GONE);liveImage.setAlpha(1f);hudLayer.setVisibility(View.VISIBLE);
        WindowManager.LayoutParams p=getWindow().getAttributes();p.screenBrightness=-1f;getWindow().setAttributes(p);
        LivePreview.visibility(resumed&&!libraryOpen&&!replay.showing());
    }
    private void updateSleep(){
        if(sleepHud==null)return;
        long now=SystemClock.elapsedRealtime();
        if(sleepMode){
            if(!RecorderService.active||RecorderService.startedAt<=0){exitSleep();Toast.makeText(this,RecorderService.status,Toast.LENGTH_LONG).show();return;}
            long t=(now-RecorderService.startedAt)/1000;
            sleepTime.setText(String.format(Locale.US,"%02d:%02d:%02d",t/3600,t/60%60,t%60));
            sleepDot.setAlpha(t%2==0?1f:0.35f);
            return;
        }
        if(sleepDelay==null||!resumed||!hasWindowFocus()||libraryOpen||replay.showing()||!RecorderService.active||RecorderService.startedAt<=0)return;
        int seconds=new int[]{0,15,30,60,120}[sleepDelay.getSelectedItemPosition()];
        if(seconds>0&&now-Math.max(lastTouch,RecorderService.startedAt)>=seconds*1000L)enterSleep();
    }
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event){
        if(event.getAction()==android.view.MotionEvent.ACTION_DOWN)lastTouch=SystemClock.elapsedRealtime();
        return super.dispatchTouchEvent(event);
    }
    private void syncStandby(){
        if(standby==null)return;
        if(resumed&&!starting&&!RecorderService.active&&!libraryOpen&&!sleepMode&&!replay.showing()&&granted(Manifest.permission.CAMERA)&&LivePreview.ready())standby.start(displayRotation());
        else standby.stop(null);
    }
    private void requestGps(){
        if(granted(Manifest.permission.ACCESS_FINE_LOCATION)){startGps();return;}
        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},73);
    }
    private void startGps(){
        if(!resumed||gpsListening||!granted(Manifest.permission.ACCESS_FINE_LOCATION))return;
        try{
            gps=getSystemService(android.location.LocationManager.class);
            gps.requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER,1000,0,fixes,Looper.getMainLooper());
            gps.registerGnssStatusCallback(satelliteCallback,ui);gpsListening=true;
        }catch(Exception e){stopGps();}
        updateGps();
    }
    private void stopGps(){
        if(gps!=null){try{gps.removeUpdates(fixes);gps.unregisterGnssStatusCallback(satelliteCallback);}catch(Exception ignored){}}
        gpsListening=false;lastFix=null;satellites=0;
    }
    private void updateGps(){
        if(speedHud==null)return;
        boolean fresh=lastFix!=null&&SystemClock.elapsedRealtimeNanos()-lastFix.getElapsedRealtimeNanos()<5_000_000_000L;
        boolean valid=fresh&&lastFix.hasSpeed()&&lastFix.hasAccuracy()&&lastFix.getAccuracy()<=50;
        speedHud.show(valid?String.format(Locale.US,"%.1f",Math.max(0,lastFix.getSpeed()*3.6)):"--",valid?"GPS 实时速度":granted(Manifest.permission.ACCESS_FINE_LOCATION)?"等待卫星定位":"在设置启用 GPS");
        setText(gpsStatus,"GPS · "+(fresh?"已定位":"未定位")+" · "+satellites+" 颗参与定位");
    }
    private String orientationLabel(){return new String[]{"方向：自动","方向：横屏","方向：竖屏"}[screenMode];}
    private void chooseOrientation(){
        AlertDialog d=new AlertDialog.Builder(this).setTitle("屏幕方向").setSingleChoiceItems(new String[]{"自动（跟随系统旋转）","锁定横屏","锁定竖屏"},screenMode,(dialog,which)->{
            screenMode=which;getSharedPreferences("settings",MODE_PRIVATE).edit().putInt("screenMode",which).apply();orientationButton.setContentDescription(orientationLabel());dialog.dismiss();applyOrientation();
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
        FrameLayout.LayoutParams rp=(FrameLayout.LayoutParams)railScroll.getLayoutParams();
        int width=dp(portrait?140:178)+safeRight;if(rp.width!=width){rp.width=width;railScroll.setLayoutParams(rp);}
        if(topHud!=null){FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)topHud.getLayoutParams();int max=dp(portrait?240:260);if(p.width!=max){p.width=max;topHud.setLayoutParams(p);}}
        if(speedHud!=null){FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)speedHud.getLayoutParams();int margin=dp(portrait?88:76);if(p.bottomMargin!=margin){p.bottomMargin=margin;speedHud.setLayoutParams(p);}}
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
        live.presentation(previewMode.getSelectedItemPosition()==0,90*previewCorrection.getSelectedItemPosition());
        getSharedPreferences("settings",MODE_PRIVATE).edit().putInt("stabilization",stabilization.getSelectedItemPosition()).putInt("sleepDelay",sleepDelay.getSelectedItemPosition()).putInt("previewMode",previewMode.getSelectedItemPosition()).putInt("previewCorrection",previewCorrection.getSelectedItemPosition()).apply();
        getSharedPreferences("settings",MODE_PRIVATE).edit().putInt("quality",quality.getSelectedItemPosition()).putInt("minutes",minutes.getSelectedItemPosition()).putInt("quota",quota.getSelectedItemPosition()).putBoolean("audio",audio.isChecked()).apply();
    }
    private int displayRotation(){
        int r=getWindowManager().getDefaultDisplay().getRotation();
        return r==Surface.ROTATION_90?90:r==Surface.ROTATION_180?180:r==Surface.ROTATION_270?270:0;
    }
    @Override protected void onResume(){
        super.onResume();resumed=true;immersive();lastRotation=-1;updateOrientation();LivePreview.visibility(!replay.showing()&&!libraryOpen&&!sleepMode);lastTouch=SystemClock.elapsedRealtime();
        getSystemService(android.hardware.display.DisplayManager.class).registerDisplayListener(displayListener,ui);
        ui.removeCallbacks(tick);ui.post(tick);
        syncStandby();startGps();
        if(!initialPermissionsAsked&&!granted(Manifest.permission.CAMERA)){initialPermissionsAsked=true;requestPermissions(new String[]{Manifest.permission.CAMERA,Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},72);}
    }
    @Override protected void onPause(){
        resumed=false;exitSleep();standby.stop(null);stopGps();getSystemService(android.hardware.display.DisplayManager.class).unregisterDisplayListener(displayListener);ui.removeCallbacks(tick);closeReplay();LivePreview.visibility(false);super.onPause();
    }
    @Override protected void onDestroy(){
        resumed=false;if(gallery!=null)gallery.dismiss();ui.removeCallbacksAndMessages(null);if(standby!=null)standby.stop(null);stopGps();if(replay!=null)replay.dispose();disk.shutdownNow();super.onDestroy();
    }
    private void setText(TextView view,String text){if(!text.contentEquals(view.getText()))view.setText(text);}
    private void refresh(){
        if(recordButton==null)return;
        if(resumed){updateOrientation();updateCarScreen();tryCarStart();}
        boolean active=RecorderService.active;setText(status,active?(RecorderService.startedAt>0?"● REC  "+RecorderService.status:"正在启动录像"):starting?"正在切换录像":"记录仪 · "+(standby.showing?"待机":standby.state));
        status.setTextColor(active?0xffff7777:WHITE);
        setText(stabLabel,active?RecorderService.stabilizationStatus:new String[]{"防抖：自动（优先 EIS）","防抖：关闭","防抖：仅 OIS"}[stabilization.getSelectedItemPosition()]);
        long t=RecorderService.startedAt==0?0:(SystemClock.elapsedRealtime()-RecorderService.startedAt)/1000;
        setText(clock,String.format(Locale.US,"%02d:%02d:%02d",t/3600,t/60%60,t%60));
        setText(recordButton,active?"■":"●");
        recordButton.setContentDescription(active?"停止录像":"开始录像");
        recordButton.setEnabled(active||(!starting&&!requestedStart&&!exporting&&LivePreview.ready()));
        lock.setEnabled(active&&RecorderService.startedAt>0);quality.setEnabled(!active);minutes.setEnabled(!active);quota.setEnabled(!active);audio.setEnabled(!active);settingsButton.setEnabled(!active);
        latestButton.setEnabled(cached.length>0&&!exporting);
        if(!replay.showing()&&!sleepMode&&!libraryOpen){
            liveImage.setAlpha(1f);
            previewMessage.setVisibility((active?RecorderService.previewOn:standby.showing)&&!starting?View.GONE:View.VISIBLE);
            if(previewMessage.getVisibility()==View.VISIBLE)setText(previewMessage,starting?"正在切换录像":active?LivePreview.state:granted(Manifest.permission.CAMERA)?standby.state:"请授权相机以开始取景");
        }
        if(active)starting=false;
        if(!sleepMode)updateGps();syncStandby();updateSleep();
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
        if(RecorderService.active||starting||exporting||!LivePreview.ready())return;
        closeReplay();
        ArrayList<String> need=new ArrayList<>();if(!granted(Manifest.permission.CAMERA))need.add(Manifest.permission.CAMERA);if(audio.isChecked()&&!granted(Manifest.permission.RECORD_AUDIO))need.add(Manifest.permission.RECORD_AUDIO);if(Build.VERSION.SDK_INT>=33&&!granted(Manifest.permission.POST_NOTIFICATIONS))need.add(Manifest.permission.POST_NOTIFICATIONS);
        if(!need.isEmpty()){requestedStart=true;requestPermissions(need.toArray(new String[0]),71);return;}launch();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] result){super.onRequestPermissionsResult(r,p,result);if(r==72||r==73){syncStandby();startGps();refresh();return;}if(r==71){requestedStart=false;if(granted(Manifest.permission.CAMERA)&&(!audio.isChecked()||granted(Manifest.permission.RECORD_AUDIO))){if(Build.VERSION.SDK_INT>=33&&!granted(Manifest.permission.POST_NOTIFICATIONS))new AlertDialog.Builder(this).setMessage("通知权限未开启，锁屏时可能看不到录制控制。建议授权后再使用。是否仍开始？").setPositiveButton("仍然开始",(d,w)->launch()).setNegativeButton("取消",null).show();else launch();}else Toast.makeText(this,"需要相机权限；若选择录音还需要麦克风权限",Toast.LENGTH_LONG).show();}}
    private void launch(){
        final boolean fromCar=carStarting;carStarting=false;
        saveSettings();
        live.orientation(displayRotation());LivePreview.visibility(true);
        int degrees=displayRotation();
        Intent i=new Intent(this,RecorderService.class).setAction(RecorderService.START).putExtra("quality",new int[]{720,1080}[quality.getSelectedItemPosition()]).putExtra("seconds",new int[]{15,30,60,180,300}[minutes.getSelectedItemPosition()]).putExtra("gb",new int[]{5,10,20,40}[quota.getSelectedItemPosition()]).putExtra("audio",audio.isChecked()).putExtra("stabilization",stabilization.getSelectedItemPosition()).putExtra("rotation",degrees).putExtra("carStart",fromCar);
        starting=true;standby.stop(()->{if(!resumed||isFinishing()||(fromCar&&!PowerWakeService.wired(this))){starting=false;return;}try{startForegroundService(i);ui.postDelayed(()->{if(!RecorderService.active){starting=false;syncStandby();refresh();}},10000);}catch(Exception e){starting=false;Toast.makeText(this,"启动失败："+e.getMessage(),Toast.LENGTH_LONG).show();syncStandby();}});
    }
    private void action(String a){if(RecorderService.active)try{startService(new Intent(this,RecorderService.class).setAction(a));}catch(Exception e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show();}}
    private void showLibrary(){
        if(exporting){Toast.makeText(this,"正在导出",Toast.LENGTH_SHORT).show();return;}
        if(libraryOpen)return;
        exitSleep();closeReplay();libraryOpen=true;standby.stop(null);LivePreview.visibility(false);
        gallery=new ClipGallery(this,
            f->{refreshPlayable();play(f);},
            this::clipMenu,this::pickVideo,
            ()->{gallery=null;libraryOpen=false;lastTouch=SystemClock.elapsedRealtime();if(resumed&&!isFinishing()&&!isDestroyed()){LivePreview.visibility(!replay.showing());syncStandby();}});
    }
    private void refreshPlayable(){
        ArrayList<File> a=new ArrayList<>();for(File f:Clips.files(Clips.dir(this)))if(f.getName().endsWith(".mp4")&&f.length()>0)a.add(f);cached=a.toArray(new File[0]);
    }
    private void clipMenu(File f){boolean part=f.getName().endsWith(".part");String[] options=part?new String[]{"导出原始文件（尝试恢复用）","删除"}:new String[]{"播放","导出到系统相册","删除"};new AlertDialog.Builder(this).setTitle(f.getName()).setItems(options,(d,w)->{if(!part&&w==0)play(f);else if(w==options.length-2)export(f,part);else new AlertDialog.Builder(this).setMessage("确认永久删除此文件？").setPositiveButton("删除",(x,y)->{Toast.makeText(this,Clips.delete(f)?"已删除":"删除失败",Toast.LENGTH_SHORT).show();showLibrary();}).setNegativeButton("取消",null).show();}).setNegativeButton("返回",(d,w)->showLibrary()).show();}
    private File[] playable(){return cached;}
    private void playLatest(){File[] f=playable();if(f.length==0){Toast.makeText(this,"当前片段尚未保存",Toast.LENGTH_SHORT).show();return;}play(f[f.length-1]);}
    private void stepReplay(int step){
        File now=replay.current();if(now==null)return;File[] all=playable();int idx=-1;
        for(int i=0;i<all.length;i++)if(all[i].equals(now)||all[i].getName().replaceFirst("^LOCK_","").equals(now.getName().replaceFirst("^LOCK_",""))){idx=i;break;}
        int next=idx+step;if(idx<0||next<0||next>=all.length){Toast.makeText(this,"没有更多已保存片段",Toast.LENGTH_SHORT).show();return;}play(all[next]);
    }
    private void closeReplay(){if(replay!=null&&replay.showing()){replay.close();liveImage.setAlpha(1f);hudLayer.setVisibility(View.VISIBLE);railScroll.setVisibility(View.GONE);LivePreview.visibility(resumed);refresh();syncStandby();}}
    private void play(File f){
        if(exporting)return;
        exitSleep();
        if(!f.isFile()){Toast.makeText(this,"文件不存在或已被循环清理",Toast.LENGTH_SHORT).show();return;}
        LivePreview.visibility(false);liveImage.setAlpha(0f);previewMessage.setVisibility(View.GONE);hudLayer.setVisibility(View.GONE);railScroll.setVisibility(View.VISIBLE);standby.stop(null);replay.open(f);railScroll.smoothScrollTo(0,0);
    }
    private void pickVideo(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("video/*");
        try{startActivityForResult(i,99);}catch(Exception e){Toast.makeText(this,"没有系统文件选择器",Toast.LENGTH_SHORT).show();}
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(req==99&&result==RESULT_OK&&data!=null&&data.getData()!=null){Uri u=data.getData();ui.post(()->{if(!isFinishing()){LivePreview.visibility(false);liveImage.setAlpha(0f);previewMessage.setVisibility(View.GONE);hudLayer.setVisibility(View.GONE);railScroll.setVisibility(View.VISIBLE);standby.stop(null);replay.open(u);}});}
    }
    @Override public void onBackPressed(){if(sleepMode)exitSleep();else if(replay.showing())closeReplay();else super.onBackPressed();}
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
