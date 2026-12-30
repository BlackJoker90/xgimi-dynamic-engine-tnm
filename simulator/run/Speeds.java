package com.xgimi.dynamicengine;
import java.util.*;
/** Response of the real engine to dark -> bright -> dark, for each speed setting. */
public final class Speeds {
  static final String CAL="gamma 2.21\nrot 0.7215 0.2788\ngruen 0.1125 0.8253\nblau 0.1365 0.0462\n300 0.3127 0.3290 20\n200 0.3130 0.3270 14.4\n100 0.3150 0.3230 8.2\n50 0.3190 0.3150 4.9\n25 0.3260 0.3040 3.1\n";
  public static void main(String[] a){ for(boolean cal:new boolean[]{false,true})for(int up=0;up<3;up++)for(int dn=0;dn<3;dn++){ if(up!=dn)continue; run(cal,up,dn,true); run(cal,up,dn,false);} }
  static void run(boolean cal,int up,int dn,boolean cut){ ConfigStore.Settings c=new ConfigStore.Settings(); c.brightenSpeed=up; c.dimSpeed=dn; if(cal)c.laserCalibration=CAL; JointLaserGammaEngine e=new JointLaserGammaEngine(); VssLumaCapture v=new VssLumaCapture(); FrameMetrics m=new FrameMetrics(); byte[] A=Scenes.draw("keller"),B=Scenes.draw("raum"); byte[] mix=new byte[A.length]; long t=1000; double[] r=new double[0]; StringBuilder u=new StringBuilder(),d=new StringBuilder(); double lo=0,hi=0; long tu=-1,td=-1; double[] ups=new double[200],dns=new double[300];
    for(int k=0;k<120;k++){step(e,v,m,A,t+=80,c);} lo=last;
    for(int k=0;k<ups.length;k++){ byte[] f=B; if(!cut&&k<25){blend(A,B,(k+1)/25.0,mix);f=mix;} step(e,v,m,f,t+=80,c); ups[k]=last; } hi=last; 
    for(int k=0;k<dns.length;k++){ byte[] f=A; if(!cut&&k<25){blend(B,A,(k+1)/25.0,mix);f=mix;} step(e,v,m,f,t+=80,c); dns[k]=last; } double end=last;
    for(int k=0;k<ups.length&&tu<0;k++)if(ups[k]>=lo+.9*(hi-lo))tu=(k+1)*80; for(int k=0;k<dns.length&&td<0;k++)if(dns[k]<=hi-.9*(hi-end))td=(k+1)*80;
    System.out.printf(Locale.US,"cal=%b speed=%d cut=%b lo=%.3f hi=%.3f end=%.3f  t90up=%d ms  t90down=%d ms  up[80,160,320,640,1000]=%s%n",cal,up,cut,lo,hi,end,tu,td,Arrays.toString(new double[]{r(ups[0]),r(ups[1]),r(ups[3]),r(ups[7]),r(ups[12])})); }
  static double r(double x){return Math.round(x*1000)/1000.0;} static double last;
  static void blend(byte[] a,byte[] b,double q,byte[] o){ for(int i=0;i<o.length;i++)o[i]=(byte)Math.round((a[i]&255)*(1-q)+(b[i]&255)*q); }
  static void step(JointLaserGammaEngine e,VssLumaCapture v,FrameMetrics m,byte[] f,long t,ConfigStore.Settings c){ v.analyzeFrameForTest(f,m,true,14,true,16,2000,26,0,false,170); m.timestampMs=t; JointLaserGammaEngine.StepResult s=e.step(m,t,false,0,300,c); last=s.appliedOpticalRatio; }
}
