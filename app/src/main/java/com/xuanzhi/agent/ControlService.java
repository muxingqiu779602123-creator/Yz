package com.xuanzhi.agent;

import android.accessibilityservice.*;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import android.widget.*;
import java.util.*;

public class ControlService extends AccessibilityService {
    static volatile ControlService instance;
    static String queued="";
    private WindowManager wm;
    private View bubble,panel;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private boolean executing=false;
    private int generation=0;
    private TextView feedback;
    private EditText command;
    private String lastResult="";
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private GradientDrawable background(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(18));return d;}
    @Override protected void onServiceConnected(){
        super.onServiceConnected();instance=this;wm=getSystemService(WindowManager.class);showBubble();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e){} // no unsolicited collection
    @Override public void onInterrupt(){cancel();}
    @Override public void onDestroy(){cancel();remove(panel);remove(bubble);if(instance==this)instance=null;super.onDestroy();}
    private void remove(View v){if(v!=null&&wm!=null)try{wm.removeView(v);}catch(Exception ignored){}}
    private Button button(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextColor(0xfff3f7ff);b.setTextSize(14);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff29425c));return b;}
    private WindowManager.LayoutParams params(int w,int h,int flags){return new WindowManager.LayoutParams(w,h,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,flags,PixelFormat.TRANSLUCENT);}
    private void showBubble(){
        if(bubble!=null)return;
        Button b=button("AI");b.setContentDescription("打开玄止 AI 指令面板");b.setTextSize(16);b.setBackground(background(0xee244768));
        WindowManager.LayoutParams p=params(dp(54),dp(54),WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);p.gravity=Gravity.RIGHT|Gravity.CENTER_VERTICAL;p.x=dp(5);
        try{wm.addView(b,p);bubble=b;b.setOnClickListener(v->showPanel());}catch(Exception ignored){}
    }
    private void showPanel(){
        if(panel!=null||executing)return;
        if(bubble!=null)bubble.setVisibility(View.GONE);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(12),dp(12),dp(12),dp(12));root.setBackground(background(0xff101c2b));
        TextView title=new TextView(this);title.setText("玄止 AI · 一步一确认");title.setTextSize(20);title.setTextColor(Color.WHITE);root.addView(title);
        command=new EditText(this);command.setTextColor(Color.WHITE);command.setHintTextColor(0xffaabbcc);command.setHint("例如：点击 搜索");command.setText(queued);command.setSingleLine(false);command.setMaxLines(3);root.addView(command,new LinearLayout.LayoutParams(-1,-2));
        feedback=new TextView(this);feedback.setTextColor(0xffcfdaea);feedback.setTextSize(13);feedback.setText(lastResult.isEmpty()?"点击、输入、滑动、返回、打开应用。执行前请确认内容。":lastResult);feedback.setTextIsSelectable(true);
        ScrollView sc=new ScrollView(this);sc.addView(feedback);root.addView(sc,new LinearLayout.LayoutParams(-1,dp(140)));
        Button read=button("读取当前屏幕（仅本机）"),run=button("确认执行一步"),clear=button("停止 / 清除指令"),hide=button("收起"),off=button("关闭手机控制权限");
        root.addView(read);root.addView(run);root.addView(clear);root.addView(hide);root.addView(off);
        read.setOnClickListener(v->{queued=command.getText().toString();closePanel();int id=++generation;executing=true;ui.postDelayed(()->{if(id!=generation)return;lastResult=describe();executing=false;showPanel();},400);});
        run.setOnClickListener(v->{String q=command.getText().toString().trim();if(q.isEmpty())return;queued=q;closePanel();int id=++generation;executing=true;ui.postDelayed(()->{if(id!=generation)return;lastResult=execute(q);queued="";executing=false;Toast.makeText(this,lastResult,Toast.LENGTH_LONG).show();},400);});
        clear.setOnClickListener(v->{cancel();if(command!=null)command.setText("");if(feedback!=null)feedback.setText("已停止，已清除指令。");});
        hide.setOnClickListener(v->{queued=command.getText().toString();closePanel();});
        off.setOnClickListener(v->{cancel();closePanel();disableSelf();});
        WindowManager.LayoutParams p=params(Math.min(dp(350),getResources().getDisplayMetrics().widthPixels-dp(12)),-2,WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);p.gravity=Gravity.RIGHT|Gravity.CENTER_VERTICAL;p.softInputMode=WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        try{wm.addView(root,p);panel=root;}catch(Exception e){if(bubble!=null)bubble.setVisibility(View.VISIBLE);}
    }
    private void closePanel(){remove(panel);panel=null;command=null;feedback=null;if(bubble!=null)bubble.setVisibility(View.VISIBLE);}
    void cancel(){generation++;executing=false;queued="";lastResult="";ui.removeCallbacksAndMessages(null);}
    private AccessibilityNodeInfo root(){
        List<AccessibilityWindowInfo> wins=getWindows();
        if(wins!=null)for(AccessibilityWindowInfo w:wins){
            if(w.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION||!w.isActive()&&!w.isFocused())continue;
            AccessibilityNodeInfo r=w.getRoot();if(r!=null&&!getPackageName().contentEquals(r.getPackageName()==null?"":r.getPackageName()))return r;
        }
        AccessibilityNodeInfo r=getRootInActiveWindow();
        if(r==null||r.getPackageName()==null||getPackageName().contentEquals(r.getPackageName()))return null;
        return r;
    }
    private boolean protectedWindow(AccessibilityNodeInfo r){
        if(r==null||r.getPackageName()==null)return true;
        String p=r.getPackageName().toString().toLowerCase(Locale.ROOT);
        return p.contains("systemui")||p.contains("permissioncontroller")||p.contains("packageinstaller")||p.contains("settings")||p.contains("bank")||p.contains("alipay")||p.contains("wallet")||p.contains("securitycenter");
    }
    private static String label(AccessibilityNodeInfo n){
        if(n.isPassword()||n.isEditable()||!n.isVisibleToUser())return "";
        CharSequence t=n.getText(),d=n.getContentDescription();String v=t!=null?t.toString():d!=null?d.toString():"";
        return v.trim().replace('\n',' ');
    }
    private static boolean risky(String s){String x=s.toLowerCase(Locale.ROOT);for(String w:new String[]{"支付","付款","转账","购买","下单","发送","发表","发布","删除","清除","授权","允许","安装","卸载","验证码","密码","确认交易","提交订单","pay","send","delete","purchase","transfer","allow","install","password","permission"})if(x.contains(w))return true;return false;}
    private void collect(AccessibilityNodeInfo n,List<AccessibilityNodeInfo> out,int depth){
        if(n==null||depth>20||out.size()>=250)return;
        out.add(n);if(n.isPassword())return;
        for(int i=0;i<n.getChildCount()&&out.size()<250;i++)collect(n.getChild(i),out,depth+1);
    }
    private String describe(){
        AccessibilityNodeInfo r=root();if(protectedWindow(r))return "当前界面不可读取，或属于受保护的系统/金融应用。";
        List<AccessibilityNodeInfo> nodes=new ArrayList<>();collect(r,nodes,0);LinkedHashSet<String> texts=new LinkedHashSet<>();
        for(AccessibilityNodeInfo n:nodes){String t=label(n);if(!t.isEmpty())texts.add(t.substring(0,Math.min(90,t.length())));if(texts.size()>=35)break;}
        StringBuilder b=new StringBuilder("当前应用："+r.getPackageName()+"\n");
        for(String t:texts)b.append("• ").append(t).append('\n');
        return b.toString();
    }
    private String execute(String q){
        if(q.startsWith("打开"))return launch(q.substring(2).trim());
        if(q.equals("返回"))return performGlobalAction(GLOBAL_ACTION_BACK)?"已返回":"返回失败";
        if(q.equals("桌面")||q.equals("回桌面"))return performGlobalAction(GLOBAL_ACTION_HOME)?"已回桌面":"失败";
        if(q.equals("读取屏幕"))return describe();
        AccessibilityNodeInfo r=root();if(protectedWindow(r))return "当前应用不允许自动操作，请手动处理。";
        List<AccessibilityNodeInfo> nodes=new ArrayList<>();collect(r,nodes,0);
        if(q.startsWith("点击")){
            String target=q.substring(2).trim();
            if(target.isEmpty()||risky(target))return "该操作请手动完成。";
            ArrayList<AccessibilityNodeInfo> matches=new ArrayList<>();
            for(AccessibilityNodeInfo n:nodes)if(target.equals(label(n)))matches.add(n);
            if(matches.size()!=1)return matches.isEmpty()?"未找到同名控件，请先读取屏幕。":"有多个同名控件，请手动选择。";
            AccessibilityNodeInfo n=matches.get(0);
            for(int j=0;j<6&&n!=null;j++,n=n.getParent()){
                if(n.isPassword()||risky(label(n)))return "该控件请手动操作。";
                if(n.isClickable()&&n.isEnabled())return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)?"已点击 "+target:"点击失败";
            }
            return "该控件不支持点击。";
        }
        if(q.startsWith("输入")){
            String value=q.substring(2).trim();if(value.isEmpty()||value.length()>500)return "请输入 1–500 字符。";
            AccessibilityNodeInfo chosen=null;
            for(AccessibilityNodeInfo n:nodes)if(n.isEditable()&&n.isFocused()&&n.isVisibleToUser()&&!n.isPassword()&&n.isEnabled()){chosen=n;break;}
            if(chosen==null)return "请先手动点选一个非密码输入框。";
            Bundle args=new Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);
            return chosen.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)?"已填写，未自动发送":"输入失败";
        }
        if(q.equals("向上滑")||q.equals("向下滑")){
            int action=q.equals("向上滑")?AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
            for(AccessibilityNodeInfo n:nodes)if(n.isScrollable()&&n.isVisibleToUser()&&n.performAction(action))return "已滚动";
            Rect rect=new Rect();r.getBoundsInScreen(rect);if(rect.isEmpty())return "无法滚动";
            float x=rect.centerX(),y1=rect.top+rect.height()*.72f,y2=rect.top+rect.height()*.30f;
            if(q.equals("向下滑")){float z=y1;y1=y2;y2=z;}
            Path path=new Path();path.moveTo(x,y1);path.lineTo(x,y2);
            boolean ok=dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path,0,350)).build(),null,null);
            return ok?"已提交滑动":"滑动失败";
        }
        return "暂不支持该指令。可用：打开、点击、输入、向上滑、向下滑、返回、桌面、读取屏幕。";
    }
    String launch(String name){
        if(name.isEmpty())return "请输入应用名称";
        PackageManager pm=getPackageManager();Intent query=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        ArrayList<ResolveInfo> match=new ArrayList<>();
        for(ResolveInfo ri:pm.queryIntentActivities(query,0)){String text=ri.loadLabel(pm).toString();if(text.equalsIgnoreCase(name)||ri.activityInfo.packageName.equals(name))match.add(ri);}
        if(match.size()!=1)return match.isEmpty()?"未找到应用："+name:"同名应用，请使用包名";
        ResolveInfo ri=match.get(0);Intent launch=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(ri.activityInfo.packageName,ri.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try{startActivity(launch);return "已打开 "+name;}catch(Exception e){return "无法打开应用";}
    }
}
