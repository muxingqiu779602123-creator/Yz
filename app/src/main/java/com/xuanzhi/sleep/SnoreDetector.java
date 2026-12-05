package com.xuanzhi.sleep;

/** Experimental acoustic heuristic, not a trained or clinically validated classifier. */
final class SnoreDetector {
    static final int RATE=16000, FRAME=4000, FFT=1024;
    final double[] re=new double[FFT],im=new double[FFT];
    double floor=-58;
    private int frames;
    final int sensitivity;
    SnoreDetector(int s){sensitivity=s;}
    static final class Result{
        final boolean candidate;final double db,lowRatio;
        Result(boolean c,double d,double r){candidate=c;db=d;lowRatio=r;}
    }
    Result analyze(short[] a){
        double sum=0,mean=0;
        for(short x:a)mean+=x;mean/=a.length;
        for(short x:a){double v=(x-mean)/32768.0;sum+=v*v;}
        double db=10*Math.log10(Math.max(1e-10,sum/a.length));
        double low=0,total=0,peak=0;
        // Three overlapping spectral samples, DC removed and Hann-windowed.
        for(int offset:new int[]{0,1488,2976}){
            for(int i=0;i<FFT;i++){re[i]=(a[offset+i]-mean)/32768.0*(0.5-0.5*Math.cos(2*Math.PI*i/(FFT-1)));im[i]=0;}
            fft();
            double lo=0,all=0,p=0;
            for(int k=5;k<=256;k++){
                double power=re[k]*re[k]+im[k]*im[k];
                all+=power;if(k<=64){lo+=power;if(power>p)p=power;}
            }
            low+=lo;total+=all;peak+=p;
        }
        double ratio=low/Math.max(1e-12,total);
        double concentration=peak/Math.max(1e-12,low);
        double margin=sensitivity==2?5:sensitivity==0?12:8;
        double absolute=sensitivity==2?-53:sensitivity==0?-40:-47;
        // Low-frequency, structured sound rising above the background.
        boolean yes=frames>=8&&db>Math.max(absolute,floor+margin)&&ratio>(sensitivity==2?.48:.60)&&concentration>.075;
        if(frames<8){floor=frames==0?Math.min(-42,db):Math.min(floor,db);}
        else if(!yes){double clamped=Math.max(-85,Math.min(-33,db));floor+=(clamped-floor)*(clamped<floor?.06:.007);}
        frames++;
        return new Result(yes,db,ratio);
    }
    private void fft(){
        for(int i=1,j=0;i<FFT;i++){
            int b=FFT>>1;for(;(j&b)!=0;b>>=1)j^=b;j^=b;
            if(i<j){double t=re[i];re[i]=re[j];re[j]=t;t=im[i];im[i]=im[j];im[j]=t;}
        }
        for(int len=2;len<=FFT;len<<=1){
            double angle=-2*Math.PI/len,cr=Math.cos(angle),ci=Math.sin(angle);
            for(int i=0;i<FFT;i+=len){double wr=1,wi=0;
                for(int j=0;j<len/2;j++){
                    int u=i+j,v=u+len/2;double r=re[v]*wr-im[v]*wi,q=re[v]*wi+im[v]*wr;
                    re[v]=re[u]-r;im[v]=im[u]-q;re[u]+=r;im[u]+=q;
                    double t=wr*cr-wi*ci;wi=wr*ci+wi*cr;wr=t;
                }
            }
        }
    }
}
