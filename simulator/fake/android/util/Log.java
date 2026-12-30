package android.util;
public final class Log { static int o(String l,String t,String m,Throwable e){System.err.println(l+"/"+t+": "+m);if(e!=null)e.printStackTrace();return 0;}
  public static int i(String t,String m){return 0;} public static int d(String t,String m){return 0;} public static int w(String t,String m){return o("W",t,m,null);} public static int w(String t,String m,Throwable e){return o("W",t,m,e);} public static int e(String t,String m){return o("E",t,m,null);} public static int e(String t,String m,Throwable e){return o("E",t,m,e);} }
