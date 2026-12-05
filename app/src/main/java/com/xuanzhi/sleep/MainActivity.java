package com.xuanzhi.sleep;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;

public class MainActivity extends Activity {
    static final int BG=0xff10182b,PANEL=0xff1a2940,WHITE=0xffeaf0ff,MUTED=0xffa9b9d5,BLUE=0xff82b1ff;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private TextView status,timer,liveStats;
    private Button start,stop,history;
    private Spinner sensitivity;
    private CheckBox saveAudio;
    private Meter meter;
    private MediaPlayer player;
    private Dialog playerDialog;
    private boolean starting;
    private final Runnable tick=new Runnable(){public void run(){refresh();ui.postDelayed(this,500);}};
    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setPadding(0,dp(4),0,dp(4));return t;}
    private LinearLayout stack(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private GradientDrawable round(int c){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(18));return d;}
    private LinearLayout panel(){LinearLayout p=stack();p.setPadding(dp(15),dp(13),dp(15),dp(13));p.setBackground(round(PANEL));return p;}
    private Button button(String t,int c){Button b=new Button(this);b.setText(t);b.setTextColor(WHITE);b.setTextSize(15);b.setAllCaps(false);b.setMinHeight(dp(52));b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(c));return b;}
    private void add(LinearLayout l,View v){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(10);l.addView(v,p);}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setBackgroundColor(BG);LinearLayout root=stack();root.setPadding(dp(20),dp(16),dp(20),dp(16));sc.addView(root);setContentView(sc);
        root.addView(text("☾  睡眠监测",30,WHITE));root.addView(text("SLEEP AUDIO  /  V1.0",12,BLUE));
        LinearLayout p=panel();status=text("准备开始",16,BLUE);p.addView(status);timer=text("00:00:00",40,WHITE);timer.setTypeface(Typeface.MONOSPACE);p.addView(timer);
        p.addView(text("实时麦克风相对声级",13,MUTED));meter=new Meter();p.addView(meter,new LinearLayout.LayoutParams(-1,dp(44)));liveStats=text("疑似鼾声 0 组 · 累计 00:00:00",14,WHITE);p.addView(liveStats);add(root,p);
        start=button("开始整夜监测",0xff35568f);stop=button("结束并保存报告",0xff89475a);add(root,start);add(root,stop);
        LinearLayout settings=panel();settings.addView(text("识别灵敏度",16,WHITE));sensitivity=new Spinner(this);ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"低：减少误报","中：默认","高：容易检出，也可能误报"});adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);sensitivity.setAdapter(adapter);sensitivity.setSelection(Math.max(0,Math.min(2,getPreferences(0).getInt("sensitivity",1))));settings.addView(sensitivity);
        saveAudio=new CheckBox(this);saveAudio.setText("保存疑似鼾声片段（可回听）");saveAudio.setChecked(getPreferences(0).getBoolean("save",true));settings.addView(saveAudio);
        settings.addView(text("仅保存疑似事件附近声音，每组最多30秒；音频总占用达到约256 MB后停止保存片段，仍尝试统计。所有数据保存在手机内。",12,MUTED));add(root,settings);
        history=button("历史监测报告 / 鼾声回听",0xff294566);add(root,history);
        root.addView(text("睡前将手机放在床头稳定位置，勿盖在枕头或被子下。开始后可锁屏；小米系统建议允许后台运行。若同室有人，请事先征得同意。",13,MUTED));
        root.addView(text("这是未经临床验证的声音监测工具。监测时长不等于睡眠时长；声音识别可能误判说话、婴儿哭声、风扇等。不能测定睡眠分期、血氧或呼吸暂停指数。",13,0xffe5caa1));
        start.setOnClickListener(v->requestStart());stop.setOnClickListener(v->{try{startService(new Intent(this,MonitorService.class).setAction(MonitorService.STOP));}catch(Exception e){status.setText("无法发送停止指令");}});
        history.setOnClickListener(v->showHistory());refresh();
    }
    @Override protected void onResume(){super.onResume();ui.removeCallbacks(tick);ui.post(tick);}
    @Override protected void onPause(){ui.removeCallbacks(tick);super.onPause();}
    @Override protected void onDestroy(){ui.removeCallbacksAndMessages(null);if(playerDialog!=null)playerDialog.dismiss();releasePlayer();super.onDestroy();}
    private void refresh(){
        boolean active=MonitorService.active;if(active)starting=false;
        long elapsed=active?SystemClock.elapsedRealtime()-MonitorService.startedAt:MonitorService.observedMs;
        status.setText(MonitorService.status);timer.setText(Store.duration(elapsed));meter.setLevel(active?MonitorService.level:-90);
        liveStats.setText("疑似鼾声 "+MonitorService.events+" 组 · 累计 "+Store.duration(MonitorService.suspectMs));
        start.setEnabled(!active&&!starting);stop.setEnabled(active&&!MonitorService.stopping);sensitivity.setEnabled(!active&&!starting);saveAudio.setEnabled(!active&&!starting);
    }
    private void requestStart(){
        if(MonitorService.active||starting)return;
        new AlertDialog.Builder(this).setTitle("开始声音监测？").setMessage("将使用麦克风持续分析房间声音，并按设置保存疑似鼾声附近的录音。可能录到同室人员声音，请征得同意。音频仅保存在本机，可随时结束。").setNegativeButton("取消",null).setPositiveButton("同意并开始",(d,w)->{
            ArrayList<String> list=new ArrayList<>();if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)list.add(Manifest.permission.RECORD_AUDIO);
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)list.add(Manifest.permission.POST_NOTIFICATIONS);
            if(list.isEmpty())launch();else requestPermissions(list.toArray(new String[0]),70);
        }).show();
    }
    @Override public void onRequestPermissionsResult(int req,String[] p,int[] r){super.onRequestPermissionsResult(req,p,r);if(req==70){if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)launch();else Toast.makeText(this,"需要麦克风权限",Toast.LENGTH_LONG).show();}}
    private void launch(){
        if(MonitorService.active||starting)return;starting=true;getPreferences(0).edit().putInt("sensitivity",sensitivity.getSelectedItemPosition()).putBoolean("save",saveAudio.isChecked()).apply();
        try{startForegroundService(new Intent(this,MonitorService.class).setAction(MonitorService.START).putExtra("sensitivity",sensitivity.getSelectedItemPosition()).putExtra("save",saveAudio.isChecked()));ui.postDelayed(()->{starting=false;refresh();},3000);}
        catch(Exception e){starting=false;Toast.makeText(this,"启动失败："+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}
    }
    private void showHistory(){
        File[] files=Store.nights(this);ArrayList<File> list=new ArrayList<>();ArrayList<String> names=new ArrayList<>();
        for(File f:files){if(f.equals(MonitorService.currentDir))continue;JSONObject j=Store.read(f);if(j.optLong("start")<=0)continue;list.add(f);names.add(Store.date(j.optLong("start"))+" · "+Store.duration(j.optLong("observed"))+"\n疑似鼾声 "+j.optInt("events")+" 组 · "+(j.optBoolean("complete")?"已结束":"中断或未完整保存"));}
        if(list.isEmpty()){new AlertDialog.Builder(this).setTitle("历史报告").setMessage("暂无已结束的监测记录。").setPositiveButton("关闭",null).show();return;}
        new AlertDialog.Builder(this).setTitle("历史报告 · "+list.size()+" 晚").setItems(names.toArray(new String[0]),(d,w)->showReport(list.get(w))).setNegativeButton("关闭",null).show();
    }
    private void showReport(File dir){
        JSONObject j=Store.read(dir);long observed=j.optLong("observed"),suspect=j.optLong("suspect");
        Dialog d=new Dialog(this,android.R.style.Theme_Material_NoActionBar);
        LinearLayout root=stack();root.setPadding(dp(16),dp(12),dp(16),dp(12));root.setBackgroundColor(BG);
        LinearLayout head=new LinearLayout(this);Button back=button("‹ 返回",0xff294566);head.addView(back,new LinearLayout.LayoutParams(dp(84),dp(48)));TextView title=text("  睡眠声音报告",22,WHITE);head.addView(title,new LinearLayout.LayoutParams(0,-2,1));root.addView(head);
        back.setOnClickListener(v->d.dismiss());
        ScrollView sc=new ScrollView(this);LinearLayout body=stack();sc.addView(body);root.addView(sc,new LinearLayout.LayoutParams(-1,0,1));
        body.addView(text(Store.date(j.optLong("start")),15,BLUE));body.addView(text(j.optString("status")+(j.optBoolean("complete")?"":" · 非完整记录"),13,MUTED));
        LinearLayout p=panel();p.addView(text("实际采集时长",13,MUTED));p.addView(text(Store.duration(observed),32,WHITE));
        p.addView(text("监测经过 "+Store.duration(j.optLong("elapsed")),13,MUTED));
        p.addView(text("疑似鼾声组数  "+j.optInt("events"),21,WHITE));
        p.addView(text("疑似鼾声累计  "+Store.duration(suspect),18,WHITE));
        double percent=observed>0?100.0*suspect/observed:0;
        p.addView(text(String.format(Locale.CHINA,"疑似鼾声时间占比  %.1f%%",Math.min(100,percent)),17,BLUE));
        p.addView(text(observed>0?String.format(Locale.US,"最高输入声级 %.1f dBFS（非环境分贝）",j.optDouble("peak",-90)):"暂无有效声音",13,MUTED));add(body,p);
        LinearLayout graph=panel();graph.addView(text("疑似鼾声时间分布",17,WHITE));graph.addView(text("每根柱代表10分钟内累计疑似鼾声时间",12,MUTED));graph.addView(new Timeline(j.optJSONArray("timeline")),new LinearLayout.LayoutParams(-1,dp(145)));add(body,graph);
        JSONArray clips=j.optJSONArray("clips");int clipCount=clips==null?0:clips.length();
        body.addView(text("鼾声片段 · "+clipCount+" 段",21,WHITE));
        if(j.optBoolean("limited"))body.addView(text("部分录音因空间上限或写入失败未保存。",13,0xffe5caa1));
        if(clipCount==0)body.addView(text(j.optBoolean("save",true)?"没有可回听的片段。":"本次关闭了录音保存。",14,MUTED));
        // A recycled list in a fixed height region avoids allocating thousands of views.
        if(clipCount>0){
            ArrayList<JSONObject> items=new ArrayList<>();for(int k=0;k<clipCount;k++){JSONObject c=clips.optJSONObject(k);if(c!=null)items.add(c);}
            ListView lv=new ListView(this);lv.setNestedScrollingEnabled(true);lv.setDivider(new android.graphics.drawable.ColorDrawable(BG));lv.setDividerHeight(dp(5));
            lv.setAdapter(new BaseAdapter(){public int getCount(){return items.size();}public Object getItem(int i){return items.get(i);}public long getItemId(int i){return i;}public View getView(int i,View old,ViewGroup parent){
                TextView t=old instanceof TextView?(TextView)old:text("",14,WHITE);t.setPadding(dp(12),dp(10),dp(12),dp(10));t.setBackground(round(PANEL));
                JSONObject c=items.get(i);t.setText("▶  "+Store.date(j.optLong("start")+c.optLong("offset"))+"    "+Store.duration(c.optLong("duration"))+"\n"+Store.size(c.optLong("bytes"))+" · 事件峰值 "+String.format(Locale.US,"%.1f dBFS",c.optDouble("peak",-90)));return t;
            }});
            lv.setOnItemClickListener((parent,view,i,id)->{JSONObject c=items.get(i);String name=c.optString("file");if(!name.matches("clip_\\d+\\.wav"))return;play(new File(dir,name));});
            body.addView(lv,new LinearLayout.LayoutParams(-1,dp(Math.min(390,Math.max(80,items.size()*76)))));
        }
        body.addView(text("解释：此报告是启发式声学统计，不等同于睡眠时间、鼾症严重度或呼吸暂停诊断。疑似声音需结合回听判断。",13,MUTED));
        Button delete=button("删除本次记录和录音",0xff71394a);add(body,delete);delete.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("确认删除？").setMessage("该晚的报告和声音片段将永久删除。").setNegativeButton("取消",null).setPositiveButton("删除",(a,b)->{Store.delete(dir);d.dismiss();}).show());
        d.setContentView(root);d.show();if(d.getWindow()!=null)d.getWindow().setLayout(-1,-1);
    }
    private void releasePlayer(){if(player!=null){try{player.release();}catch(Exception ignored){}player=null;}}
    private void play(File f){
        if(!f.isFile()){Toast.makeText(this,"录音不存在",Toast.LENGTH_SHORT).show();return;}
        if(playerDialog!=null)playerDialog.dismiss();releasePlayer();
        try{
            MediaPlayer p=new MediaPlayer();player=p;p.setDataSource(f.getAbsolutePath());p.prepareAsync();
            LinearLayout content=panel();TextView note=text("正在读取声音…",14,WHITE);content.addView(note);SeekBar bar=new SeekBar(this);bar.setEnabled(false);content.addView(bar);
            Button toggle=button("暂停 / 播放",0xff35568f);toggle.setEnabled(false);content.addView(toggle);
            AlertDialog d=new AlertDialog.Builder(this).setTitle("疑似鼾声回听").setView(content).setPositiveButton("关闭",null).create();playerDialog=d;
            Runnable progress=new Runnable(){public void run(){if(player!=p)return;try{int at=p.getCurrentPosition();bar.setProgress(at);note.setText(Store.duration(at)+" / "+Store.duration(p.getDuration()));}catch(Exception ignored){}ui.postDelayed(this,300);}};
            p.setOnPreparedListener(x->{if(player!=p)return;bar.setMax(p.getDuration());bar.setEnabled(true);toggle.setEnabled(true);p.start();ui.post(progress);});
            p.setOnCompletionListener(x->{if(player==p){toggle.setText("重播");}});
            p.setOnErrorListener((x,a,b)->{note.setText("无法播放录音");return true;});
            toggle.setOnClickListener(v->{try{if(p.isPlaying()){p.pause();toggle.setText("播放");}else{if(p.getCurrentPosition()>=p.getDuration()-100)p.seekTo(0);p.start();toggle.setText("暂停");}}catch(Exception ignored){}});
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar b){}public void onProgressChanged(SeekBar b,int i,boolean user){if(user)try{p.seekTo(i);}catch(Exception ignored){}}public void onStopTrackingTouch(SeekBar b){}});
            d.setOnDismissListener(x->{ui.removeCallbacks(progress);releasePlayer();playerDialog=null;});d.show();
        }catch(Exception e){releasePlayer();Toast.makeText(this,"无法打开录音",Toast.LENGTH_SHORT).show();}
    }
    private final class Meter extends View{
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);double db=-90;
        Meter(){super(MainActivity.this);}
        void setLevel(double v){db=v;invalidate();}
        protected void onDraw(Canvas c){float w=getWidth(),h=getHeight(),mid=h*.45f;float fraction=(float)Math.max(0,Math.min(1,(db+75)/75));p.setColor(0xff30415c);c.drawRoundRect(0,0,w,mid,dp(8),dp(8),p);p.setColor(BLUE);c.drawRoundRect(0,0,w*fraction,mid,dp(8),dp(8),p);p.setColor(MUTED);p.setTextSize(dp(12));c.drawText(String.format(Locale.US,"%.1f dBFS",db),0,h-dp(3),p);}
    }
    private final class Timeline extends View{
        final JSONArray data;final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Timeline(JSONArray d){super(MainActivity.this);data=d;}
        protected void onDraw(Canvas c){
            if(data==null||data.length()==0)return;float h=getHeight()-dp(20),w=getWidth(),step=w/data.length();long max=1000;for(int i=0;i<data.length();i++)max=Math.max(max,data.optLong(i));
            p.setColor(0xff42516b);c.drawLine(0,h,w,h,p);p.setColor(BLUE);
            for(int i=0;i<data.length();i++){float x=i*step,b=(float)(h*.9*data.optLong(i)/max);if(b>0)c.drawRect(x,h-b,x+Math.max(1,step*.8f),h,p);}
            p.setColor(MUTED);p.setTextSize(dp(11));c.drawText("开始",0,h+dp(14),p);String end=String.format(Locale.US,"约 %.1f h",data.length()/6.0);c.drawText(end,Math.max(0,w-p.measureText(end)),h+dp(14),p);
        }
    }
}
