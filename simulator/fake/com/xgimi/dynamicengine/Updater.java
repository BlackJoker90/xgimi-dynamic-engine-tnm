package com.xgimi.dynamicengine;
import android.content.Context; import java.io.*; import java.nio.charset.StandardCharsets;
/** Stands in for Android's installer. A good file reads "version" and its name; "how" is what the projector then does with it. */
final class Updater { enum State { NONE, INSTALLING, QUESTION, SAVED, FAILED }
  static volatile State state=State.NONE; static volatile String reason="", how="installs", next=""; static volatile boolean backBefore;
  static State state(){return state;} static String reason(){return reason;} static boolean allowed(Context c){return how.equals("installs")||how.equals("refuses");}
  static String receive(Context c,InputStream in,int length) throws IOException { state=State.NONE; byte[] b=in.readNBytes(length); if(b.length<length)throw new EOFException(); String s=new String(b,StandardCharsets.UTF_8);
    if(!s.startsWith("version "))throw new IllegalArgumentException("This is not an app file, or it is damaged."); return next=s.substring(8).trim(); }
  static void install(Context c){ backBefore=FakeProjectorHal.laser==FakeProjectorHal.slider*100&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.gate;
    switch(how){ case "asks":state=State.QUESTION;return; case "saves":state=State.SAVED;return; default:state=State.INSTALLING;
      new Thread(()->{ try{Thread.sleep(1500);}catch(InterruptedException e){return;} if(how.equals("refuses")){reason="The file is signed with another key than the installed app.";state=State.FAILED;Desktop.goOn();} else done(); }).start(); } }
  /** The new version takes over, like after a real update. */
  static void done(){ state=State.NONE; WebControlServer.VERSION=next; Desktop.newProcess(16); } }
