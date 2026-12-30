package com.xgimi.dynamicengine;
import java.io.*; import java.net.*; import java.nio.charset.StandardCharsets; import java.util.*; import java.util.concurrent.*;
import android.content.*;
/** Runs the real service against the simulated projector: "scenario" checks it, "serve" keeps it open for the browser. */
public final class Desktop {
  static final int PORT=Integer.getInteger("port",18787); static int pass,fail;
  static void ok(String n,boolean c){ if(c)pass++; else{fail++;} System.out.println((c?"ok    ":"FAIL  ")+n); }
  static DynamicEngineService svc;
  /** An invented measurement. Without one the laser stays full. */
  static final String CAL="gamma 2.21\nred 0.7215 0.2788\ngreen 0.1125 0.8253\nblue 0.1365 0.0462\n300 0.3127 0.3290 20\n200 0.3130 0.3270 14.4\n100 0.3150 0.3230 8.2\n50 0.3190 0.3150 4.9\n25 0.3260 0.3040 3.1\n";
  static boolean curvesFitTheLaser(){ return Arrays.deepEquals(FakeProjectorHal.lut,LaserCalibration.parse(CAL).compensation(FakeProjectorHal.laser).rgb); }
  static void onMain(Runnable r) throws Exception { android.os.Handler.MAIN.submit(r).get(); }
  /** A new process: Android knows how the earlier ones ended. */
  static void process(List<RunLog.End> ends) throws Exception { onMain(()->RunLog.processStarted(new Context(){},ends,0,0)); }
  static void start() throws Exception { process(Collections.emptyList()); service(); }
  static void service() throws Exception { onMain(()->{ svc=new DynamicEngineService(); svc.onCreate(); svc.onStartCommand(new Intent().setAction(DynamicEngineService.ACTION_START),0,1); }); }
  static void destroy() throws Exception { onMain(()->svc.onDestroy()); }
  static String http(String m,String path,String body) throws Exception { HttpURLConnection c=(HttpURLConnection)new URL("http://127.0.0.1:"+PORT+path).openConnection(); c.setRequestMethod(m); if(body!=null){c.setDoOutput(true);c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));} int code=c.getResponseCode(); InputStream in=code<400?c.getInputStream():c.getErrorStream(); return code+" "+new String(in.readAllBytes(),StandardCharsets.UTF_8); }
  static DynamicEngineService.TelemetrySnapshot t(){return DynamicEngineService.TELEMETRY.get();}
  static boolean until(long ms,Callable<Boolean> c) throws Exception { long end=System.nanoTime()+ms*1000000L; while(System.nanoTime()<end){ if(c.call())return true; Thread.sleep(5);} return c.call(); }
  /** Switches like the page does and returns how long the projector took to confirm. */
  static long sw(boolean on) throws Exception { long t0=System.nanoTime(); String r=http("POST","/api/dynamics","{\"on\":"+on+"}"); long rev=Long.parseLong(r.replaceAll(".*\"revision\":(\\d+).*","$1")); EngineMode want=on?EngineMode.DYNAMICS:EngineMode.REFERENCE; boolean c=until(6000,()->t().mode==want&&t().revision>=rev&&t().outputWritten); long ms=(System.nanoTime()-t0)/1000000; if(!c)System.out.println("  not confirmed: mode "+t().mode+" rev "+t().revision+"/"+rev+" written "+t().outputWritten); return c?ms:-1; }
  static String remove(boolean u) throws Exception { return http("POST","/api/remove","{\"uninstall\":"+u+"}"); }
  static FakePrefs prefs(){return FakePrefs.of("dynamic_engine_prefs");}
  static int writes(){return FakeProjectorHal.laserWrites+FakeProjectorHal.dbleWrites+FakeProjectorHal.toneWrites;}

  public static void main(String[] a) throws Exception {
    prefs().edit().putInt("web_ui_port",PORT).commit();
    if(a.length>0&&a[0].equals("serve")){serve(a);return;}
    Thread limit=new Thread(()->{ try{Thread.sleep(60000);}catch(InterruptedException e){return;} System.out.println("FAIL  not finished after 60 s, is port "+PORT+" free?"); Runtime.getRuntime().halt(1); }); limit.setDaemon(true); limit.start();
    FakeProjectorHal.dble.put("3S",1); FakeProjectorHal.dble.put("5S",1); FakeProjectorHal.tone.put("3S",1); Scenes.name="cellar"; prefs().edit().putString("laser_calibration",CAL).commit();
    start(); Thread.sleep(300);
    switch(a.length>1?a[1]:"A"){case "B":partB();return;case "C":partC();return;case "D":partD();return;case "E":partE();return;case "F":partF();return;case "G":partG();return;case "H":partH();return;case "I":partI();return;}
    ok("fresh start: engine off, projector and picture untouched",!t().serviceRunning&&writes()==0&&Scenes.opened==0);
    http("POST","/api/dynamics","{\"on\":false}"); Thread.sleep(300); ok("switching off with the engine off does nothing",writes()==0&&!svcEnabled());
    long ms=sw(true); ok("on: confirmed after "+ms+" ms",ms>=0);
    ok("on: native DBLE and tone mapping off",FakeProjectorHal.dble()==0&&FakeProjectorHal.tone()==0);
    until(8000,()->FakeProjectorHal.laser<120); ok("on: dark scene dims the laser to "+FakeProjectorHal.laser,FakeProjectorHal.laser<120); ok("and the curves are those of that level",until(1000,Desktop::curvesFitTheLaser));
    http("POST","/api/config","{\"laserCalibration\":\"\"}"); ok("measurement deleted: full laser, straight curves",until(2000,()->FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity())); http("POST","/api/config","{\"laserCalibration\":\""+CAL.replace("\n","\\n")+"\"}"); ok("measured again: dims again",until(3000,()->FakeProjectorHal.laser<120));
    ms=sw(false); ok("off: confirmed after "+ms+" ms",ms>=0);
    ok("off: laser "+FakeProjectorHal.laser+", identity LUT, DBLE still off",FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.dble()==0);
    boolean still=true; String[] sc={"day","black","stars","cellar"}; for(String s:sc){Scenes.name=s; for(int i=0;i<60;i++){Thread.sleep(10); still&=FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.gate;}}
    ok("off: nothing moves over four scenes, black included",still);
    int seen=Scenes.opened+Scenes.read; Thread.sleep(1000); ok("off: nothing reads the picture",Scenes.opened+Scenes.read==seen&&!t().vssOpen);
    http("POST","/api/config","{\"sdrDimmingFloor\":50}"); Thread.sleep(300); ok("off: a changed setting does not switch it on",t().mode==EngineMode.REFERENCE&&FakeProjectorHal.laser==300);
    FakeProjectorHal.slider=4; until(3000,()->FakeProjectorHal.laser==400); ok("off: follows the brightness slider to "+FakeProjectorHal.laser,FakeProjectorHal.laser==400); FakeProjectorHal.slider=3; until(3000,()->FakeProjectorHal.laser==300);
    http("POST","/api/config","{\"sdrDimmingFloor\":25}");
    ms=sw(true); until(150,()->FakeProjectorHal.laser<300); int first=FakeProjectorHal.laser; /* the write may still be on its way */ ok("on again: confirmed after "+ms+" ms, first level "+first,ms>=0&&first<300);
    DynamicEngineService.toggleDynamics(); until(2000,()->t().mode==EngineMode.REFERENCE); ok("remote: double MUTE switches off",t().mode==EngineMode.REFERENCE); DynamicEngineService.toggleDynamics(); until(2000,()->t().mode==EngineMode.DYNAMICS); ok("remote: and on",t().mode==EngineMode.DYNAMICS);

    finish(); }
  static void partB() throws Exception { long ms; sw(false); Thread.sleep(200); sw(true); sw(false);
    http("POST","/api/config","{\"bypass\":true}"); until(2000,()->t().mode==EngineMode.STOCK&&FakeProjectorHal.dble()==1); ok("stock mode runs native DBLE",FakeProjectorHal.dble()==1&&FakeProjectorHal.laser==300);
    int seen=Scenes.opened+Scenes.read; Thread.sleep(600); ok("stock mode does not read the picture",Scenes.opened+Scenes.read==seen);
    ms=sw(false); ok("off out of stock mode: DBLE off, full laser ("+ms+" ms)",FakeProjectorHal.dble()==0&&FakeProjectorHal.laser==300);
    http("POST","/api/measure","{\"laser\":100,\"compensated\":false}"); until(2000,()->t().mode==EngineMode.MEASURE&&t().outputWritten); ok("measuring from off holds 100",FakeProjectorHal.laser==100&&FakeProjectorHal.lutIdentity());
    sw(true); until(4000,()->t().vssOpen); http("POST","/api/measure","{\"laser\":100,\"compensated\":false}"); until(2000,()->t().mode==EngineMode.MEASURE&&t().outputWritten); seen=Scenes.opened+Scenes.read; Thread.sleep(600); ok("measuring does not read the picture",Scenes.opened+Scenes.read==seen&&!t().vssOpen); http("POST","/api/measure","{\"off\":true}"); sw(false); http("POST","/api/measure","{\"laser\":100,\"compensated\":false}"); until(2000,()->t().mode==EngineMode.MEASURE&&t().outputWritten);
    int w=writes(); DynamicEngineService.toggleDynamics(); Thread.sleep(300); ok("the remote cannot disturb a measurement",t().mode==EngineMode.MEASURE&&writes()==w);
    http("POST","/api/measure","{\"off\":true}"); until(2000,()->FakeProjectorHal.laser==300); ok("after measuring it is off as before",t().mode==EngineMode.REFERENCE&&FakeProjectorHal.laser==300);

    Random rnd=new Random(7); boolean last=false; for(int i=0;i<40;i++){last=rnd.nextBoolean(); http("POST","/api/dynamics","{\"on\":"+last+"}"); Thread.sleep(rnd.nextInt(120));} EngineMode want=last?EngineMode.DYNAMICS:EngineMode.REFERENCE; until(3000,()->t().mode==want&&t().outputWritten); ok("40 fast switches end where the last one said ("+want+")",t().mode==want&&(last?FakeProjectorHal.laser<300:FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()));

    Scenes.name="black"; sw(true); until(6000,()->!FakeProjectorHal.gate); ok("black picture switches the laser off",!FakeProjectorHal.gate); ms=sw(false); ok("off during black opens the laser at once ("+ms+" ms)",FakeProjectorHal.gate&&FakeProjectorHal.laser==300);
    sw(true); until(6000,()->!FakeProjectorHal.gate);
    String r=remove(false); ok("end during black: "+r,r.contains("\"complete\":true")&&r.contains("\"dialog\":\"none\""));
    ok("ended: laser open at 300, identity LUT, DBLE and tone mapping as before",FakeProjectorHal.gate&&FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.dble()==1&&FakeProjectorHal.tone()==1&&Context.started.isEmpty());
    w=writes(); DynamicEngineService.toggleDynamics(); http("POST","/api/config","{\"bypass\":true}"); http("POST","/api/config","{\"bypass\":false}"); http("POST","/api/config","{\"hdr10UseNativeDtm\":true}"); http("POST","/api/config","{\"hdr10UseNativeDtm\":false}"); http("POST","/api/config","{\"subtitleMaskPct\":12}"); Thread.sleep(800);
    ok("ended: remote, stock mode and settings write nothing any more",writes()==w&&!t().serviceRunning&&FakeProjectorHal.dble()==1);
    FakeProjectorHal.slider=5; FakeProjectorHal.laser=500; r=remove(false); ok("ending again leaves a newly chosen brightness alone: laser "+FakeProjectorHal.laser,FakeProjectorHal.laser==500&&r.contains("\"part\":\"laser\",\"state\":\"unchanged\"")); FakeProjectorHal.slider=3; FakeProjectorHal.laser=300;

    finish(); }
  static void partC() throws Exception { String r;
    Scenes.name="cellar"; sw(true); FakeProjectorHal.pictureMode=5; until(4000,()->FakeProjectorHal.dble()==0); FakeProjectorHal.ignoreDble=true; r=remove(true); ok("a refused DBLE write stops the removal: "+r,r.contains("\"complete\":false")&&r.contains("\"dialog\":\"none\"")&&Context.started.isEmpty());
    FakeProjectorHal.ignoreDble=false; r=remove(true); ok("the other picture mode is named: "+r,r.contains("\"state\":\"other_mode\",\"detail\":\"3 on\"")&&FakeProjectorHal.dble()==1&&Context.started.isEmpty());
    FakeProjectorHal.pictureMode=3; r=remove(true); ok("in that mode it completes and asks: "+Context.started,r.contains("\"dialog\":\"requested\"")&&FakeProjectorHal.dble()==1&&Context.started.toString().contains("DELETE package:com.xgimi.dynamicengine")); Context.started.clear();

    sw(true); until(8000,()->FakeProjectorHal.laser<120); FakeProjectorHal.dead=true; r=remove(true); ok("projector services gone: reported, not claimed: "+r,r.contains("\"complete\":false")&&Context.started.isEmpty());
    FakeProjectorHal.dead=false; r=remove(true); ok("services back: everything restored: "+r,r.contains("\"complete\":true")&&FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.dble()==1&&FakeProjectorHal.tone()==1);

    finish(); }
  static void partD() throws Exception { String r;
    destroy(); prefs().edit().putBoolean("hw_dirty_session",true).putInt("hw_saved_ceiling_laser",300).putString("hw_originals","dble 3 SDR 1\n").commit(); FakeProjectorHal.laser=40; FakeProjectorHal.dble.put("3S",0); FakeProjectorHal.lut=new char[][]{new char[256],new char[256],new char[256]}; start(); ok("a killed app that comes back with the engine off opens the laser by itself",FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.dble()==1); Thread.sleep(300);
    r=remove(true); ok("after a killed app: "+r,r.contains("\"complete\":true")&&FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.dble()==1);

    Scenes.name="cellar"; sw(true); until(8000,()->FakeProjectorHal.laser<120); Scenes.blocked=true; until(9000,()->!t().vssOpen&&FakeProjectorHal.laser==300); ok("no capture (HDCP): back to full laser",!t().vssOpen&&FakeProjectorHal.laser==300&&until(1000,FakeProjectorHal::lutIdentity));
    Thread.sleep(7000); int asked=Scenes.opened; Thread.sleep(4000); ok("a refused picture is asked for less and less often: "+asked+" and then "+(Scenes.opened-asked),asked>=3&&asked<=5&&Scenes.opened-asked<=1);
    Scenes.blocked=false; sw(false); sw(true); until(4000,()->t().vssOpen&&FakeProjectorHal.laser<120); ok("switching off and on asks at once: dims again to "+FakeProjectorHal.laser,t().vssOpen&&FakeProjectorHal.laser<120);
    // Killed from outside it carries on, after a crash it waits for someone to switch it on
    long now=System.currentTimeMillis(); RunLog.End killed=new RunLog.End(now,10,0,125,"stopped"), crash=new RunLog.End(now+1000,5,11,125,"");
    process(List.of(killed)); destroy(); service(); r=http("GET","/api/status",null); ok("closed by the projector: carries on and says why",until(3000,()->t().mode==EngineMode.DYNAMICS)&&r.contains("stopped from outside")&&r.contains("\"crash\":false")&&r.contains("before that: On, reading the picture"));
    destroy(); FakeProjectorHal.laser=40; prefs().edit().putBoolean("hw_dirty_session",true).putInt("hw_saved_ceiling_laser",300).commit(); process(List.of(crash,killed)); service(); Thread.sleep(500); r=http("GET","/api/status",null); ok("after a crash: engine off, full laser, says why",!svcEnabled()&&!t().serviceRunning&&FakeProjectorHal.laser==300&&r.contains("It crashed.")&&r.contains("\"crash\":true"));
    sw(true); destroy(); process(List.of(crash,killed)); service(); ok("the same crash does not switch it off twice",until(3000,()->t().mode==EngineMode.DYNAMICS)&&svcEnabled());
    FakePrefs log=FakePrefs.of("run_log"); destroy(); FakeProjectorHal.laser=40; prefs().edit().putBoolean("hw_dirty_session",true).putInt("hw_saved_ceiling_laser",300).commit(); log.edit().putString("state","crashed").commit();
    /* the crash before lies a second ahead, as after a clock set back */ RunLog.End own=new RunLog.End(System.currentTimeMillis(),2,9,125,""); process(List.of(own)); service(); Thread.sleep(500); r=http("GET","/api/status",null); ok("ended itself after an error: engine off, full laser, called a crash",!svcEnabled()&&!t().serviceRunning&&FakeProjectorHal.laser==300&&r.contains("It crashed.")&&!r.contains("no clear reason"));
    destroy(); process(List.of(own)); service(); r=http("GET","/api/status",null); ok("and still called one at the start after that",r.contains("It crashed.")&&!r.contains("no clear reason")); sw(true);
    until(4000,()->log.getString("state","").equals("On, reading the picture")); process(List.of()); destroy(); service(); r=http("GET","/api/status",null); ok("Android keeps no record: still told",r.contains("did not record why")&&until(3000,()->t().mode==EngineMode.DYNAMICS));
    destroy(); log.edit().putString("state",RunLog.OPENING).commit(); process(List.of()); service(); r=http("GET","/api/status",null); ok("gone while opening the picture access: treated as a crash",r.contains("It crashed.")&&!svcEnabled()); sw(true); until(8000,()->FakeProjectorHal.laser<120);
    destroy(); ok("service destroyed: projector as before",FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.dble()==1&&FakeProjectorHal.tone()==1&&FakeProjectorHal.gate);
    finish(); }
  /** What the page may call confirmed, and what must be written again. */
  static void partE() throws Exception { char[][] foreign={new char[256],new char[256],new char[256]}; Scenes.name="white";
    FakeProjectorHal.dead=true; http("POST","/api/dynamics","{\"on\":false}"); http("POST","/api/dynamics","{\"on\":true}"); Thread.sleep(900); ok("services not up yet: running, not confirmed",t().serviceRunning&&!t().outputWritten&&t().lightPct<0);
    FakeProjectorHal.dead=false; ok("services up late: confirmed",until(4000,()->t().outputWritten)); Scenes.name="day"; Thread.sleep(1500); ok("the laser never went above its ceiling: "+FakeProjectorHal.highestLaser,FakeProjectorHal.highestLaser<=300);
    http("POST","/api/config","{\"blockNativeDble\":false}"); FakeProjectorHal.dble.put("3S",1); long ms=sw(false); ok("off switches native DBLE off even if the expert page lets it run",ms>=0&&FakeProjectorHal.dble()==0); http("POST","/api/config","{\"blockNativeDble\":true}");
    FakeProjectorHal.ignoreDble=true; FakeProjectorHal.dble.put("3S",1); until(2000,()->!t().outputWritten); boolean claimed=false; for(int i=0;i<150;i++){Thread.sleep(10); claimed|=t().outputWritten;} ok("native DBLE that stays on is never confirmed as off",!claimed); FakeProjectorHal.ignoreDble=false; ok("once it is off, off is confirmed",until(4000,()->t().outputWritten)&&FakeProjectorHal.dble()==0);
    FakeProjectorHal.life++; FakeProjectorHal.dead=true; ok("services gone: no longer confirmed",until(2000,()->!t().outputWritten)); FakeProjectorHal.laser=1000; FakeProjectorHal.lut=foreign; FakeProjectorHal.dead=false; ok("services back without our values: written again",until(4000,()->t().outputWritten)&&FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity());
    FakeProjectorHal.pictureMode=5; FakeProjectorHal.lut=foreign; ok("another picture mode with its own curve: written again",until(4000,()->FakeProjectorHal.lutIdentity()&&t().outputWritten)); FakeProjectorHal.pictureMode=3;
    Scenes.name="black"; sw(true); until(6000,()->!FakeProjectorHal.gate); FakeProjectorHal.gateStuck=true; http("POST","/api/dynamics","{\"on\":false}"); until(2000,()->t().mode==EngineMode.REFERENCE); claimed=false; for(int i=0;i<100;i++){Thread.sleep(10); claimed|=t().outputWritten;} ok("a laser that does not open is never confirmed",!claimed&&!FakeProjectorHal.gate); FakeProjectorHal.gateStuck=false; ok("once it opens, off is confirmed",until(4000,()->t().outputWritten)&&FakeProjectorHal.gate);
    finish(); }
  /** Giving back when the projector answers late, not at all, or two clients talk at once. */
  static void partF() throws Exception { String r;
    FakeProjectorHal.tvDead=true; http("POST","/api/dynamics","{\"on\":true}"); Thread.sleep(1200); ok("picture mode unknown: DBLE is not touched",FakeProjectorHal.dbleWrites==0); FakeProjectorHal.tvDead=false; ok("known: DBLE off",until(4000,()->FakeProjectorHal.dble()==0));
    FakeProjectorHal.tvDead=true; r=remove(true); ok("picture mode unknown while giving back: reported, not claimed: "+r,r.contains("\"complete\":false")&&r.contains("\"part\":\"dble\",\"state\":\"failed\"")); FakeProjectorHal.tvDead=false; r=remove(false); ok("and given back on the next try",r.contains("\"complete\":true")&&FakeProjectorHal.dble()==1&&FakeProjectorHal.tone()==1);
    FakeProjectorHal.tone.put("3H",1); sw(true); FakeProjectorHal.hdrType=1; until(4000,()->FakeProjectorHal.tone()==0); FakeProjectorHal.hdrType=0; until(4000,()->!t().isHdr); r=remove(false); ok("tone mapping changed during HDR is named with its value: "+r,r.contains("\"detail\":\"HDR on\"")&&r.contains("\"complete\":false")); FakeProjectorHal.hdrType=1; r=remove(false); ok("and given back once HDR plays",r.contains("\"complete\":true")&&FakeProjectorHal.tone()==1); FakeProjectorHal.hdrType=0;
    sw(true); FakeProjectorHal.crash=true; Thread.sleep(500); ok("a crash gives laser and LUT back",FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()); ok("after five crashes DBLE and tone mapping are back too",until(14000,()->FakeProjectorHal.dble()==1&&FakeProjectorHal.tone()==1)); FakeProjectorHal.crash=false; ok("and it starts again",sw(true)>=0);
    ExecutorService two=Executors.newFixedThreadPool(2); int lost=0,awake=0; for(int i=0;i<60;i++){ boolean on=i%2==0; int v=i%3; Future<?> x=two.submit(()->http("POST","/api/dynamics","{\"on\":"+on+"}")), y=two.submit(()->http("POST","/api/config","{\"subtitleMaskPct\":"+v+"}")); x.get(); y.get(); if(prefs().getBoolean("dynamics_on",true)!=on)lost++; } ok("a setting saved at the same moment never undoes the switch: lost "+lost+" of 60",lost==0);
    for(int i=0;i<8;i++){ sw(true); Future<?> x=two.submit(()->remove(false)); for(int k=0;!x.isDone();k++)http("POST","/api/config","{\"subtitleMaskPct\":"+k%3+"}"); if(svcEnabled())awake++; } ok("nor does it wake the app after ending: "+awake+" of 8",awake==0);
    finish(); }
  /** What stays on screen while the projector refuses one part of the light, and right after it takes it again. */
  static void partG() throws Exception { FakeProjectorHal.gate=false; FakeProjectorHal.gateStuck=true; http("POST","/api/dynamics","{\"on\":true}"); Thread.sleep(700); FakeProjectorHal.gateStuck=false; ok("a laser that does not open at the start is opened later",until(1500,()->FakeProjectorHal.gate&&t().outputWritten));
    until(4000,()->FakeProjectorHal.laser<120&&curvesFitTheLaser()); int dark=FakeProjectorHal.laser; FakeProjectorHal.noLut=true; Scenes.name="white"; until(4000,()->FakeProjectorHal.lutRefused>2); int moved=0; for(int i=0;i<200;i++){Thread.sleep(3); if(FakeProjectorHal.laser!=dark)moved++;} ok("curves refused: the laser waits at "+dark+" and it is not confirmed",moved==0&&curvesFitTheLaser()&&!t().outputWritten);
    http("POST","/api/config","{\"bypass\":true}"); until(2000,()->t().mode==EngineMode.STOCK); Thread.sleep(300); ok("stock mode with refused curves is not confirmed",!t().outputWritten&&FakeProjectorHal.dble()==0); FakeProjectorHal.noLut=false; ok("and is handed over once they are taken",until(2000,()->t().outputWritten)&&FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.dble()==1);
    http("POST","/api/config","{\"bypass\":false}"); until(4000,()->FakeProjectorHal.laser==300&&t().outputWritten); FakeProjectorHal.noLaser=true; Scenes.name="cellar"; Thread.sleep(900); char[][] before=FakeProjectorHal.lut; int changed=0; for(int i=0;i<200;i++){Thread.sleep(3); if(FakeProjectorHal.lut!=before)changed++;} ok("level refused: the curves stay as they were",changed==0&&FakeProjectorHal.lutIdentity()&&!t().outputWritten); FakeProjectorHal.noLaser=false; ok("and both come once it is taken",until(4000,()->FakeProjectorHal.laser<120&&curvesFitTheLaser()&&t().outputWritten));
    FakeProjectorHal.hdrType=1; int apart=0; for(int i=0;i<1500;i++){Thread.sleep(1); if(FakeProjectorHal.laser<300&&FakeProjectorHal.lutIdentity())apart++;} ok("HDR begins: laser and curves change together, apart for "+apart+" ms",apart<40&&FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()); FakeProjectorHal.hdrType=0; until(4000,()->FakeProjectorHal.laser<120);
    FakeProjectorHal.gateStuck=true; Scenes.name="black"; until(3000,()->t().laserBlanked); FakeProjectorHal.gateStuck=false; ok("a laser that does not go off on black goes off later",until(1000,()->!FakeProjectorHal.gate));
    Scenes.name="title"; until(1500,()->FakeProjectorHal.gate); ok("a small bright title after black has its full light at once: "+FakeProjectorHal.laser,FakeProjectorHal.laser>=270);
    for(int i=95;i>0;i-=5)Scenes.cache.put("dim"+i,Scenes.draw("dim"+i)); Scenes.name="dim95"; until(4000,()->FakeProjectorHal.laser==300&&curvesFitTheLaser()); for(int i=90;i>0;i-=5){Scenes.name="dim"+i; Thread.sleep(80);} int start=FakeProjectorHal.laser,wrong=0,longest=0; Scenes.name="black";
    for(long t0=System.nanoTime();FakeProjectorHal.gate&&System.nanoTime()-t0<4e9;){long a=System.nanoTime(); Thread.sleep(1); wrong=curvesFitTheLaser()?0:wrong+(int)((System.nanoTime()-a)/1000); longest=Math.max(longest,wrong);} ok("faded to black from "+start+": the light sinks with its own curves, apart for "+longest/1000+" ms",start>100&&!FakeProjectorHal.gate&&longest<200_000);
    finish(); }
  static void dimmed() throws Exception { http("POST","/api/config","{\"laserCalibration\":\""+CAL.replace("\n","\\n")+"\"}"); sw(true); Scenes.name="cellar"; until(4000,()->FakeProjectorHal.laser<120&&curvesFitTheLaser()&&t().outputWritten); }
  /** Switching over, starting and ending while the projector refuses or its signal cannot be read. */
  static void partH() throws Exception { dimmed();
    FakeProjectorHal.noLut=true; http("POST","/api/dynamics","{\"on\":false}"); until(2000,()->t().mode==EngineMode.REFERENCE); Thread.sleep(200); int apart=0; for(int i=0;i<200;i++){Thread.sleep(3); if(!curvesFitTheLaser())apart++;} ok("switched off while the curves are refused: the old light stays whole",apart==0&&!t().outputWritten);
    FakeProjectorHal.noLut=false; ok("and full laser follows once they are taken",until(2000,()->t().outputWritten)&&FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()); sw(true); until(4000,()->FakeProjectorHal.laser<120&&curvesFitTheLaser());
    Scenes.name="cellar"; until(4000,()->FakeProjectorHal.gate); FakeProjectorHal.hdrType=1; until(3000,()->t().isHdr); FakeProjectorHal.tvDead=true; Thread.sleep(4500); ok("HDR that cannot be read any more keeps full laser and straight curves",FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()); FakeProjectorHal.tvDead=false; FakeProjectorHal.hdrType=0; ok("and SDR dims again",until(5000,()->FakeProjectorHal.laser<120&&curvesFitTheLaser()));
    FakeProjectorHal.noLut=true; new Thread(()->{FakeProjectorHal.sleep(400); FakeProjectorHal.noLut=false;}).start(); destroy(); ok("ended while the curves are refused for a moment: given back",FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&!prefs().getBoolean("hw_dirty_session",true));
    FakeProjectorHal.hdrType=1; FakeProjectorHal.tvDead=true; FakeProjectorHal.gate=false; service(); ok("killed during black and the TV service is late: the laser goes on",until(400,()->FakeProjectorHal.gate)); int dimmed=0; for(int i=0;i<250;i++){Thread.sleep(10); if(FakeProjectorHal.laser<300||!FakeProjectorHal.lutIdentity())dimmed++;} ok("started with HDR before anyone can say so: nothing is dimmed",dimmed==0); FakeProjectorHal.tvDead=false; ok("and it stays so once HDR is known",until(3000,()->t().isHdr&&t().outputWritten)&&FakeProjectorHal.laser==300); FakeProjectorHal.hdrType=0; until(5000,()->FakeProjectorHal.laser<120&&curvesFitTheLaser());
    FakeProjectorHal.noLut=true; destroy(); ok("ended while the curves are refused: remembered for the next start",prefs().getBoolean("hw_dirty_session",false)); FakeProjectorHal.noLut=false; service(); until(4000,()->FakeProjectorHal.laser<120&&curvesFitTheLaser()); destroy(); ok("then everything is given back",!prefs().getBoolean("hw_dirty_session",true)&&FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.gate);
    finish(); }
  /** A projector whose services start again by themselves. */
  static void partI() throws Exception { dimmed();
    int dark=FakeProjectorHal.laser; FakeProjectorHal.lutDead=true; Thread.sleep(700); Scenes.name="white"; int moved=0; for(int i=0;i<400;i++){Thread.sleep(3); if(FakeProjectorHal.laser!=dark)moved++;} ok("only the service for the curves gone: the light on the screen stays at "+dark,moved==0&&curvesFitTheLaser()&&!t().outputWritten);
    FakeProjectorHal.lutDead=false; ok("and follows once it is back",until(2500,()->FakeProjectorHal.laser==300&&t().outputWritten)); Scenes.name="black"; until(4000,()->!FakeProjectorHal.gate); FakeProjectorHal.lutDead=true; Thread.sleep(700); Scenes.name="white"; ok("a picture after black is seen even then",until(2000,()->FakeProjectorHal.gate)&&curvesFitTheLaser());
    FakeProjectorHal.lutDead=false; Scenes.name="cellar"; until(4000,()->FakeProjectorHal.laser<120&&curvesFitTheLaser());
    FakeProjectorHal.lutDead=true; Thread.sleep(700); FakeProjectorHal.noLut=true; FakeProjectorHal.lutDead=false; moved=0; for(int i=0;i<300;i++){Thread.sleep(3); if(!curvesFitTheLaser())moved++;} ok("it is back but still refuses: the light stays whole",moved==0&&FakeProjectorHal.laser<120&&!t().outputWritten); FakeProjectorHal.noLut=false; until(2000,()->t().outputWritten);
    boolean wokeRight=true; for(int i=0;i<3;i++){ Scenes.name="black"; until(4000,()->!FakeProjectorHal.gate); int seen=Scenes.read; until(500,()->Scenes.read>seen); Scenes.name="cellar"; int next=Scenes.read; until(500,()->Scenes.read>next); FakeProjectorHal.life++; FakeProjectorHal.reboot(); FakeProjectorHal.gate=false; wokeRight&=until(2000,()->FakeProjectorHal.gate&&FakeProjectorHal.laser<120&&curvesFitTheLaser()); } ok("services restarted while the first picture after black is read: written again",wokeRight);
    http("POST","/api/config","{\"bypass\":true}"); until(3000,()->t().mode==EngineMode.STOCK&&t().outputWritten); FakeProjectorHal.life++; FakeProjectorHal.gate=false; ok("services restarted in stock mode with the laser off: it goes on",until(2500,()->FakeProjectorHal.gate&&t().outputWritten)); FakeProjectorHal.lutDead=true; Thread.sleep(700); http("POST","/api/config","{\"bypass\":false}"); until(2000,()->t().mode==EngineMode.DYNAMICS); FakeProjectorHal.lutDead=false; ok("stock mode left while the curves are gone: tone mapping goes off all the same",until(4000,()->FakeProjectorHal.laser<120&&curvesFitTheLaser()&&t().outputWritten)&&FakeProjectorHal.tone()==0&&FakeProjectorHal.dble()==0);
    FakeProjectorHal.life++; FakeProjectorHal.lut=new char[][]{FakeProjectorHal.id(),FakeProjectorHal.id(),FakeProjectorHal.id()}; ok("curves gone after a restart in an unchanged scene: written again",until(1500,Desktop::curvesFitTheLaser)); until(2000,()->t().outputWritten);
    FakeProjectorHal.life++; FakeProjectorHal.gate=false; ok("services came back with the laser off: it goes on",until(2500,()->FakeProjectorHal.gate&&t().outputWritten));
    Scenes.name="black"; until(4000,()->!FakeProjectorHal.gate); FakeProjectorHal.life++; FakeProjectorHal.gate=true; ok("services came back with the laser on during black: it goes off again",until(2500,()->!FakeProjectorHal.gate&&t().outputWritten));
    Scenes.name="cellar"; until(4000,()->FakeProjectorHal.gate&&curvesFitTheLaser()); FakeProjectorHal.life++; destroy(); ok("ended right after a restart: given back",FakeProjectorHal.laser==300&&FakeProjectorHal.lutIdentity()&&FakeProjectorHal.gate);
    FakeProjectorHal.dble.put("3S",1); service(); until(4000,()->FakeProjectorHal.dble()==0&&FakeProjectorHal.laser<120); FakeProjectorHal.tvLife++; destroy(); ok("ended right after a restart of only the TV service: DBLE is given back too",FakeProjectorHal.dble()==1&&FakeProjectorHal.laser==300);
    finish(); }
  static void finish(){ System.out.println(pass+" ok, "+fail+" failed"); Runtime.getRuntime().halt(fail>0?1:0); }
  static boolean svcEnabled(){return prefs().getBoolean("enabled",false);}

  /** As if the projector had ended the app just now for this reason and started it again. */
  static void newProcess(int reason) { try { process(List.of(new RunLog.End(System.currentTimeMillis(),reason,0,125,""))); destroy(); service(); } catch(Exception e){ throw new IllegalStateException(e); } }
  static void serve(String[] a) throws Exception {
    start(); System.out.println("http://127.0.0.1:"+PORT+"/");
    com.sun.net.httpserver.HttpServer c=com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1",PORT+1),0);
    c.createContext("/",x->{ String q=x.getRequestURI().getQuery(); if(q!=null)for(String kv:q.split("&")){String[] p=kv.split("=",2);switch(p[0]){case "scene":Scenes.name=p[1];break;case "kept":Anchor.kept=p[1].equals("1");break;case "blocked":Scenes.blocked=p[1].equals("1");break;case "slider":FakeProjectorHal.slider=Integer.parseInt(p[1]);FakeProjectorHal.laser=FakeProjectorHal.slider*100;break;case "dble":FakeProjectorHal.dble.put(FakeProjectorHal.key(),Integer.parseInt(p[1]));break;case "ignoreDble":FakeProjectorHal.ignoreDble=p[1].equals("1");break;case "mode":FakeProjectorHal.pictureMode=Integer.parseInt(p[1]);break;case "hdr":FakeProjectorHal.hdrType=Integer.parseInt(p[1]);break;case "dead":FakeProjectorHal.dead=p[1].equals("1");break;case "end":newProcess(Integer.parseInt(p[1]));break;case "slow":FakeProjectorHal.slow=p[1].equals("1");break;}} byte[] b=("laser="+FakeProjectorHal.laser+" lutIdentity="+FakeProjectorHal.lutIdentity()+" dble="+FakeProjectorHal.dble()+" started="+Context.started).getBytes(); x.sendResponseHeaders(200,b.length); x.getResponseBody().write(b); x.close(); });
    c.start(); Thread.sleep(Long.MAX_VALUE);
  }
}
