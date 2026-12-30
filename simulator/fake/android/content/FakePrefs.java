package android.content;
import java.util.*; import java.util.concurrent.*;
public final class FakePrefs implements SharedPreferences { static final Map<String,FakePrefs> ALL=new ConcurrentHashMap<>(); public final Map<String,Object> m=new ConcurrentHashMap<>();
 public static FakePrefs of(String n){return ALL.computeIfAbsent(n,k->new FakePrefs());}
 @SuppressWarnings("unchecked") <T> T g(String k,T d){Object o=m.get(k);return o==null?d:(T)o;}
 public String getString(String k,String d){return g(k,d);} public int getInt(String k,int d){return g(k,d);} public boolean getBoolean(String k,boolean d){return g(k,d);} public float getFloat(String k,float d){return g(k,d);} public long getLong(String k,long d){return g(k,d);} public boolean contains(String k){return m.containsKey(k);}
 public Editor edit(){return new E();} class E implements Editor { final Map<String,Object> c=new HashMap<>(); final Set<String> rm=new HashSet<>();
 public Editor putString(String k,String v){c.put(k,v);return this;} public Editor putInt(String k,int v){c.put(k,v);return this;} public Editor putBoolean(String k,boolean v){c.put(k,v);return this;} public Editor putFloat(String k,float v){c.put(k,v);return this;} public Editor putLong(String k,long v){c.put(k,v);return this;} public Editor remove(String k){rm.add(k);return this;} public Editor clear(){m.clear();return this;} public boolean commit(){m.keySet().removeAll(rm);m.putAll(c);return true;} public void apply(){commit();} } }
