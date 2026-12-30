package com.mediatek.VSSCapture;
/** Pictures as the vendor's class hands them out: RGBA 1920x1080, every 79 ms, scenes of 4 s, one of them black, one with small highlights. */
public class VSSCapture {
  int n; public int initMtvSS(){return 0;} public int disConnectEx(int s){return 0;} public int connectEx(int s){return 0;} public int regVssFrameCbHandler(){return 0;} public int setDumpFormat(int f){return 0;} public int setCrop(int a,int b,int c,int d){return 0;} public int setMonOutOutputWindow(int w,int h){return 0;} public int setTrigger(){return 0;}
  public int getframeBuffer(byte[] b){ android.os.SystemClock.sleep(79); int scene=(n++/50)%6; for(int i=0;i<b.length;i+=4){ int x=(i>>2)%1920,y=(i>>2)/1920,v=scene==0?0:scene==1?30+x/60:scene==2?200+x/40:scene==3?((x/8+y/8+n)%97==0?250:12):scene==4?(y<140||y>940?0:60+(x+n*4)%80):(x*7+y*13+n*31)&255; b[i]=(byte)v; b[i+1]=(byte)v; b[i+2]=(byte)(v*3/4); b[i+3]=(byte)255; } return 0; }
}
