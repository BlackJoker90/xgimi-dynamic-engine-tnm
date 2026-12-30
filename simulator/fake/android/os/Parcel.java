package android.os;
import java.util.*;
/** Fake: a row of 32-bit slots, enough for the projector's transactions. */
public final class Parcel {
  private int[] a=new int[1024]; private int n=0,p=0; public Object extra; public final List<char[]> chars=new ArrayList<>();
  public static Parcel obtain(){return new Parcel();}
  public void recycle(){}
  public void writeInterfaceToken(String s){}
  public void writeInt(int v){a[p++]=v;n=Math.max(n,p);} public void writeBoolean(boolean b){writeInt(b?1:0);} public void writeByte(byte b){writeInt(b);}
  public void writeCharArray(char[] c){chars.add(c.clone());}
  public int readInt(){return p<n?a[p++]:0;} public boolean readBoolean(){return readInt()!=0;} public byte readByte(){return (byte)readInt();}
  public void readException(){}
  public int dataPosition(){return p*4;} public void setDataPosition(int b){p=b/4;}
  public void rewind(){p=0;}
}
