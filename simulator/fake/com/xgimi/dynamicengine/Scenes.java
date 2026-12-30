package com.xgimi.dynamicengine;
import java.util.*;
/** Synthetic 1920x1080 RGBA film scenes with 2.39:1 bars. */
final class Scenes {
  static volatile String name="film"; static volatile boolean blocked; static volatile int opened,read; static final Map<String,byte[]> cache=new HashMap<>();
  static final String[] FILM={"day","room","night","window","day2","cellar","black","stars"}; static final int[] MS={6000,8000,9000,6000,5000,9000,2500,7000};
  static String now(){ if(!"film".equals(name))return name; int total=0;for(int m:MS)total+=m; long t=(System.nanoTime()/1000000L)%total; for(int i=0;i<MS.length;i++){ if(t<MS[i])return FILM[i]; t-=MS[i]; } return FILM[0]; }
  static void fill(byte[] b){ read++; if(blocked) throw new IllegalStateException("capture blocked"); byte[] s; synchronized(cache){ s=cache.computeIfAbsent(now(),Scenes::draw);} System.arraycopy(s,0,b,0,b.length); }
  static byte[] draw(String n){ byte[] b=new byte[1920*1080*4]; Random rnd=new Random(n.hashCode()); double base,peak;
    switch(n){case "day":base=.55;peak=1;break;case "day2":base=.45;peak=.92;break;case "room":base=.12;peak=.55;break;case "night":base=.05;peak=.35;break;case "window":base=.10;peak=1;break;case "cellar":base=.03;peak=.18;break;case "stars":base=.004;peak=.7;break;case "grey50":base=peak=.5;break;case "white":base=peak=1;break;default:base=peak=n.startsWith("dim")?Integer.parseInt(n.substring(3))/100.0:0;}
    int blobs=n.equals("stars")?300:14; double[][] bl=new double[blobs][]; for(int i=0;i<blobs;i++)bl[i]=new double[]{rnd.nextInt(1920),140+rnd.nextInt(800),n.equals("stars")?2:60+rnd.nextInt(240),rnd.nextDouble()};
    boolean flat=n.equals("white")||n.equals("grey50")||n.startsWith("dim");
    for(int y=0;y<1080;y++)for(int x=0;x<1920;x++){ double v; if(!flat&&(y<138||y>=942))v=0; else { v=base*(0.6+0.8*x/1920.0); if(flat)v=base; else for(double[] o:bl){double dx=x-o[0],dy=y-o[1],q=(dx*dx+dy*dy)/(o[2]*o[2]);if(q<1)v=Math.max(v,base+(peak-base)*o[3]*(1-q*.6));} } int c=(int)Math.round(255*Math.min(1,v)); int p=(y*1920+x)*4; b[p]=(byte)c;b[p+1]=(byte)c;b[p+2]=(byte)c;b[p+3]=(byte)255; }
    if(n.equals("window"))for(int y=300;y<560;y++)for(int x=1200;x<1420;x++){int p=(y*1920+x)*4;b[p]=b[p+1]=b[p+2]=(byte)250;}
    if(n.equals("title"))for(int y=495;y<510;y++)Arrays.fill(b,(y*1920+400)*4,(y*1920+1100)*4,(byte)255);
    return b; }
}
