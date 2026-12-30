package com.xgimi.dynamicengine;
import android.os.*; import java.util.*; import java.util.concurrent.*;
/** The projector as the app sees it over Binder: state that a restart keeps, and state that it does not. */
public final class FakeProjectorHal {
  public static volatile int slider=3, pictureMode=3, iris=40, gamma=4, hdrType=0; public static volatile boolean gate=true;
  public static volatile int laser=300; public static volatile char[][] lut={id(),id(),id()};
  public static volatile boolean dead, tvDead, lutDead, ignoreDble, gateStuck, noLaser, noLut, crash, slow; public static volatile int dbleWrites, laserWrites, lutRefused, toneWrites, highestLaser;
  /** Counts service restarts: a connection from an earlier life never comes back, as with a real binder. */
  public static volatile int life, tvLife;
  static final Map<String,Integer> dble=new ConcurrentHashMap<>(), tone=new ConcurrentHashMap<>();
  static char[] id(){char[] c=new char[256];for(int i=0;i<256;i++)c[i]=(char)Math.round(i*4095/255.0);return c;}
  static String key(){return pictureMode+(hdrType>0?"H":"S");}
  static int dble(){return dble.getOrDefault(key(),0);} static int tone(){return tone.getOrDefault(key(),0);}
  static boolean lutIdentity(){ char[] ref=DynamicLutSolver.buildIdentityLut(); return Arrays.equals(lut[0],ref)&&Arrays.equals(lut[1],ref)&&Arrays.equals(lut[2],ref);}
  /** What a power cycle does. */
  static void reboot(){laser=slider*100;lut=new char[][]{id(),id(),id()};gate=true;}
  /** As in Android: a dead service still looks alive until a call has failed, or at once with a death notice. */
  public static IBinder service(String name){ boolean isTv=name.contains("IGmTvManager"), isLut=!isTv&&!name.contains("xgimi"); final int born=life, tvBorn=tvLife; return new IBinder(){ volatile boolean told,seen; boolean gone(){return dead||born!=life||isTv&&(tvDead||tvBorn!=tvLife)||lutDead&&isLut;} public void linkToDeath(DeathRecipient r,int f) throws RemoteException{ if(gone())throw new RemoteException(); told=true; } public boolean isBinderAlive(){ if(crash&&loopAsks())throw new IllegalStateException("simulated crash"); return !(gone()&&(told||seen));} public boolean transact(int c,Parcel d,Parcel r,int f){ if(gone()){seen=true;return false;} d.rewind(); boolean ok=name.contains("IDisplayManager")?dm(c,d,r):isTv?tv(c,d,r):name.contains("Factory")&&name.contains("xgimi")?fac(c,d,r):lut(c,d,r); r.rewind(); return ok; } }; }
  /** Only the control loop itself fails, not the restore that follows. */
  static boolean loopAsks(){return StackWalker.getInstance().walk(s->s.skip(2).limit(2).map(f->f.getMethodName()).collect(java.util.stream.Collectors.joining(","))).equals("isDisplayReady,runControlLoopBody");}
  static void sleep(long ms){try{Thread.sleep(ms);}catch(InterruptedException e){Thread.currentThread().interrupt();}}
  static synchronized boolean dm(int c,Parcel d,Parcel r){ switch(c){
    case 5: r.writeByte((byte)0); return true; case 26: r.writeBoolean(false); return true;
    case 27: if(gateStuck)return false; gate=d.readBoolean(); return true; case 28: r.writeBoolean(gate); return true;
    case 116: { if(noLaser)return false; for(int i=0;i<6;i++)d.readInt(); int lvl=d.readInt(); laser=Math.max(3,Math.min(1000,lvl)); laserWrites++; highestLaser=Math.max(highestLaser,laser); r.writeBoolean(true); sleep(slow?48:20); return true; }
    case 117: { r.writeBoolean(true); r.writeInt(1); int st=r.dataPosition(); r.writeInt(64); r.writeInt(1); r.writeInt(12); r.writeInt(slider); r.writeInt((int)Math.round(laser*1.15)); r.writeInt(0); r.writeInt(1000); return true; }
    case 172: { int t=d.readInt(); dbleWrites++; if(!ignoreDble)dble.put(key(),t); r.writeBoolean(true); return true; }
    case 174: r.writeInt(dble()); return true; case 175: r.writeInt(2); return true; } return false; }
  static boolean tv(int c,Parcel d,Parcel r){ switch(c){ case 34: r.writeInt(pictureMode);return true; case 78: r.writeInt(hdrType);return true; case 115: r.writeBoolean(true);return true; case 116: r.writeInt(gamma);return true;
    case 174: d.readInt(); tone.put(key(),d.readInt()); toneWrites++; r.writeBoolean(true); return true; case 175: r.writeInt(tone()); return true; case 199: iris=d.readInt(); r.writeInt(0); return true; case 200: r.writeInt(iris); return true;
    case 76: r.writeInt(120);return true; case 77: r.writeInt(10);return true; case 75: r.writeInt(1); return true; } return false; }
  /** The laser currents of one real unit; mute = a projector that does not tell them. */
  public static volatile boolean mute; public static int[] currents(int level){ return new int[]{(int)Math.round(251+.501*level),(int)Math.round(113+.426*level),(int)Math.round(147+.487*level)}; }
  static boolean fac(int c,Parcel d,Parcel r){ if(c!=128||mute)return false; int[] i=currents(laser); r.writeBoolean(true); r.writeInt(1); r.writeInt(16); for(int x:i)r.writeInt(x); return true; }
  static boolean lut(int c,Parcel d,Parcel r){ if(noLut)lutRefused++; if(c!=13||noLut)return false; lut=new char[][]{d.chars.get(0),d.chars.get(1),d.chars.get(2)}; sleep(slow?8:3); return true; }
}
