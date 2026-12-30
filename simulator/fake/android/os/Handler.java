package android.os;
import java.util.concurrent.*;
public class Handler { public static final ScheduledExecutorService MAIN=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"main-looper");return t;});
  public Handler(Looper l){} public final boolean post(Runnable r){MAIN.execute(()->{try{r.run();}catch(Throwable t){t.printStackTrace();}});return true;}
  public final boolean postDelayed(Runnable r,long ms){MAIN.schedule(r,ms,TimeUnit.MILLISECONDS);return true;} public final void removeCallbacks(Runnable r){} }
