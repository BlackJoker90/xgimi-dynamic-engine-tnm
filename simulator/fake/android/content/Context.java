package android.content;
import java.io.*; import java.util.*;
public abstract class Context { public static final int MODE_PRIVATE=0; public static final String NSD_SERVICE="servicediscovery";
  public Context getApplicationContext(){return this;} public SharedPreferences getSharedPreferences(String n,int m){return FakePrefs.of(n);} public Object getSystemService(String n){return null;} public <T> T getSystemService(Class<T> c){return null;}
  public String getPackageName(){return "com.xgimi.dynamicengine";} public void startActivity(Intent i){ started.add(i.getAction()+" "+i.getDataString()); System.err.println("ACTIVITY "+i.getAction()+" "+i.getDataString()); }
  public static final List<String> started=Collections.synchronizedList(new ArrayList<>());
  public android.content.ComponentName startService(Intent i){return null;} public android.content.ComponentName startForegroundService(Intent i){return null;} public File getFilesDir(){return new File(".");} public ClassLoader getClassLoader(){return Context.class.getClassLoader();} public File getCodeCacheDir(){return new File(".");} }
