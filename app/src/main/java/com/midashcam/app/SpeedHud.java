package com.midashcam.app;
import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Large, high contrast numeric speed readout; no network or location persistence. */
final class SpeedHud extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private String value="--",detail="GPS 未定位";
    SpeedHud(Context c){super(c);setContentDescription("GPS速度");}
    void show(String speed,String message){if(value.equals(speed)&&detail.equals(message))return;value=speed;detail=message;setContentDescription(speed+" 公里每小时 "+message);invalidate();}
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);float d=getResources().getDisplayMetrics().density;
        p.setTextAlign(Paint.Align.CENTER);p.setColor(Color.WHITE);p.setShadowLayer(3*d,0,d,0xff000000);
        p.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD));p.setTextSize(50*d);
        c.drawText(value,getWidth()/2f,53*d,p);
        p.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));p.setTextSize(15*d);c.drawText("公里/小时",getWidth()/2f,75*d,p);
        p.setTextSize(11*d);c.drawText(detail,getWidth()/2f,93*d,p);
    }
}
