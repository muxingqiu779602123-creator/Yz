package com.midashcam.app;

import android.app.*;
import android.accessibilityservice.AccessibilityService;
import android.content.*;
import android.os.*;
import android.view.accessibility.AccessibilityEvent;

/** User-enabled, dedicated-phone power trigger. No accessibility content or gestures. */
public class PowerWakeService extends AccessibilityService {
    static final String ACTION="com.midashcam.app.CAR_POWER_START";
    static final String KEY="carPower";
    private static final int NOTICE=61;
    private static volatile long token;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private boolean registered=false;
    private static SharedPreferences settings(Context c){return c.getSharedPreferences("settings",MODE_PRIVATE);}
    static boolean enabled(Context c){return settings(c).getBoolean(KEY,false);}
    static boolean wired(Context c){
        Intent b=c.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if(b==null)return false;
        int p=b.getIntExtra(BatteryManager.EXTRA_PLUGGED,0);
        return (p&(BatteryManager.BATTERY_PLUGGED_USB|BatteryManager.BATTERY_PLUGGED_AC))!=0;
    }
    static void suppress(Context c){if(enabled(c)&&wired(c))settings(c).edit().putBoolean("carSuppressed",true).apply();}
    static boolean valid(Context c,Intent i){
        return i!=null&&ACTION.equals(i.getAction())&&token!=0&&i.getLongExtra("carToken",0)==token&&enabled(c)&&wired(c)&&!settings(c).getBoolean("carSuppressed",false);
    }
    static void consume(Context c){token=0;c.getSystemService(NotificationManager.class).cancel(NOTICE);}
    private final Runnable launch=()->{
        if(!enabled(this)||!wired(this)||RecorderService.active||settings(this).getBoolean("carSuppressed",false))return;
        token=new java.security.SecureRandom().nextLong();if(token==0)token=1;
        Intent i=new Intent(this,MainActivity.class).setAction(ACTION).putExtra("carToken",token)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("car_wake","车载自动启动提醒",NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent pi=PendingIntent.getActivity(this,61,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        try{nm.notify(NOTICE,new Notification.Builder(this,"car_wake").setSmallIcon(R.drawable.ic_record)
            .setContentTitle("记录仪：检测到车辆供电").setContentText("若未自动录像，请解锁并点击此通知").setContentIntent(pi).setAutoCancel(true).build());}catch(Exception ignored){}
        // Respect secure lock; never dismiss or bypass the keyguard.
        KeyguardManager km=getSystemService(KeyguardManager.class);
        if(km!=null&&km.isKeyguardLocked()&&km.isDeviceSecure())return;
        try{startActivity(i);}catch(Exception ignored){}
    };
    private void checkPower(){
        handler.removeCallbacks(launch);
        if(!wired(this)){
            settings(this).edit().remove("carSuppressed").apply();consume(this);return;
        }
        if(enabled(this))handler.postDelayed(launch,1500);
    }
    private final BroadcastReceiver power=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){checkPower();}
    };
    @Override protected void onServiceConnected(){
        super.onServiceConnected();
        if(!registered){
            IntentFilter f=new IntentFilter();f.addAction(Intent.ACTION_POWER_CONNECTED);f.addAction(Intent.ACTION_POWER_DISCONNECTED);
            if(Build.VERSION.SDK_INT>=33)registerReceiver(power,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(power,f);
            registered=true;
        }
        checkPower();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e){}
    @Override public void onInterrupt(){}
    @Override public void onDestroy(){handler.removeCallbacksAndMessages(null);if(registered)unregisterReceiver(power);registered=false;consume(this);super.onDestroy();}
}
