package com.xuanzhi.agent;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.net.*;
import java.io.*;
import java.util.*;

public class MainActivity extends Activity {
    private EditText task,endpoint,token;
    private TextView status,result;
    private Button ai;
    private int requestGeneration;
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private TextView text(String t,int size,int color){TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(color);v.setPadding(0,dp(5),0,dp(5));return v;}
    private GradientDrawable bg(int color){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(16));return d;}
    private Button button(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextColor(Color.WHITE);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff29496d));b.setMinHeight(dp(50));return b;}
    private EditText input(String hint){EditText e=new EditText(this);e.setHint(hint);e.setTextColor(Color.WHITE);e.setHintTextColor(0xff91a8c3);return e;}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setBackgroundColor(0xff0e1724);LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(20),dp(20),dp(20),dp(20));sc.addView(root);setContentView(sc);
        root.addView(text("玄止 AI",34,Color.WHITE));root.addView(text("小米手机 · 智能操作助手 V1.0",15,0xffa8c9f2));
        status=text("",15,0xff9bd9b7);root.addView(status);
        Button enable=button("开启无障碍手机控制");root.addView(enable);enable.setOnClickListener(v->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        root.addView(text("输入操作指令",20,Color.WHITE));task=input("例如：打开 高德地图");task.setMinLines(2);root.addView(task,new LinearLayout.LayoutParams(-1,-2));
        Button voice=button("按键语音输入");root.addView(voice);voice.setOnClickListener(v->voice());
        Button apps=button("选择并打开应用");root.addView(apps);apps.setOnClickListener(v->chooseApp());
        Button execute=button("准备执行 / 打开应用");root.addView(execute);execute.setOnClickListener(v->prepare());
        result=text("支持：打开 应用名、点击 控件文字、输入 内容、向上滑、向下滑、返回、桌面、读取屏幕。跨应用动作需在悬浮 AI 面板中确认。",14,0xffc2d0e1);root.addView(result);
        Button cancel=button("紧急停止并清除任务");root.addView(cancel);cancel.setOnClickListener(v->{requestGeneration++;if(ControlService.instance!=null)ControlService.instance.cancel();ControlService.queued="";task.setText("");result.setText("已取消未执行的任务。");ai.setEnabled(true);});
        root.addView(text("可选：云端 AI 指令解析",20,Color.WHITE));
        root.addView(text("需要自行部署 HTTPS AI 中转服务（源码附带示例）。只发送你输入的指令，不发送屏幕内容。未配置时，本地操作仍可用。",13,0xffaabbd1));
        endpoint=input("https://你的服务/plan");endpoint.setSingleLine(true);endpoint.setText(getPreferences(0).getString("endpoint",""));root.addView(endpoint);
        token=input("中转服务访问令牌（仅本次运行）");token.setSingleLine(true);token.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);root.addView(token);
        ai=button("AI 解析为单步指令");root.addView(ai);ai.setOnClickListener(v->plan());
        root.addView(text("隐私：不自动截屏、不后台读取、不自动发送消息、不处理支付或密码。关闭无障碍即可停止控制。语音识别由手机已安装的语音服务提供，可能联网。",12,0xff8fa4ba));
    }
    @Override protected void onResume(){super.onResume();status.setText(ControlService.instance==null?"控制权限：未启用":"控制权限：已启用 · 屏幕边缘有 AI 按钮");}
    private void voice(){
        Intent i=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE,"zh-CN").putExtra(RecognizerIntent.EXTRA_PROMPT,"说出你的指令");
        try{startActivityForResult(i,91);}catch(Exception e){result.setText("手机未提供可用的语音识别服务，请使用文字输入。");}
    }
    @Override protected void onActivityResult(int req,int code,Intent data){super.onActivityResult(req,code,data);if(req==91&&code==RESULT_OK&&data!=null){ArrayList<String> a=data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);if(a!=null&&!a.isEmpty())task.setText(a.get(0));}}
    private void chooseApp(){
        PackageManager pm=getPackageManager();List<ResolveInfo> list=pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0);
        list.sort(Comparator.comparing(x->x.loadLabel(pm).toString()));String[] names=new String[list.size()];for(int i=0;i<names.length;i++)names[i]=list.get(i).loadLabel(pm).toString();
        new AlertDialog.Builder(this).setTitle("选择应用").setItems(names,(d,n)->{
            ResolveInfo ri=list.get(n);try{startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(ri.activityInfo.packageName,ri.activityInfo.name));}catch(Exception e){result.setText("应用无法打开");}
        }).setNegativeButton("取消",null).show();
    }
    private void prepare(){
        String q=task.getText().toString().trim();if(q.isEmpty())return;
        ControlService s=ControlService.instance;if(s==null){result.setText("请先开启无障碍权限。");return;}
        if(q.startsWith("打开")){new AlertDialog.Builder(this).setTitle("确认打开应用").setMessage(q).setPositiveButton("打开",(d,w)->result.setText(s.launch(q.substring(2).trim()))).setNegativeButton("取消",null).show();return;}
        ControlService.queued=q;result.setText("已准备指令："+q+"\n切换到目标应用，再点击屏幕边缘 AI 按钮，核对后确认执行。");
    }
    private void plan(){
        String q=task.getText().toString().trim(),url=endpoint.getText().toString().trim(),secret=token.getText().toString();
        if(q.isEmpty()||!url.startsWith("https://")||secret.isEmpty()){result.setText("请输入任务、HTTPS 中转地址和令牌。");return;}
        new AlertDialog.Builder(this).setTitle("确认发送给云端").setMessage("仅发送以下任务文字给你配置的中转服务，不上传屏幕：\n\n"+q).setNegativeButton("取消",null).setPositiveButton("发送",(d,w)->{
            getPreferences(0).edit().putString("endpoint",url).apply();int id=++requestGeneration;ai.setEnabled(false);result.setText("正在解析任务…");
            new Thread(()->{
                String answer;boolean ok=false;HttpURLConnection c=null;
                try{
                    c=(HttpURLConnection)new URL(url).openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(12000);c.setReadTimeout(25000);c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");c.setRequestProperty("Authorization","Bearer "+secret);
                    byte[] bytes=new JSONObject().put("task",q).toString().getBytes("UTF-8");try(OutputStream o=c.getOutputStream()){o.write(bytes);}
                    if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());
                    ByteArrayOutputStream out=new ByteArrayOutputStream();try(InputStream in=c.getInputStream()){byte[] buf=new byte[4096];int n;while((n=in.read(buf))!=-1){out.write(buf,0,n);if(out.size()>32768)throw new IOException("响应过长");}}
                    answer=new JSONObject(out.toString("UTF-8")).getString("command").trim();
                    if(answer.isEmpty()||answer.length()>520||answer.contains("\n"))throw new IOException("无有效单步指令");
                    ok=true;
                }catch(Exception e){answer="AI 服务不可用："+e.getClass().getSimpleName();}finally{if(c!=null)c.disconnect();}
                final String response=answer;final boolean valid=ok;
                runOnUiThread(()->{if(id!=requestGeneration||isDestroyed())return;ai.setEnabled(true);if(valid){task.setText(response);result.setText("AI 建议："+response+"\n请核对内容，再手动准备执行。");}else result.setText(response);});
            }).start();
        }).show();
    }
    @Override protected void onDestroy(){requestGeneration++;super.onDestroy();}
}
