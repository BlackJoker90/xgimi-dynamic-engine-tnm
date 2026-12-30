package android.os;
public interface IBinder { boolean transact(int code, Parcel d, Parcel r, int flags) throws RemoteException; boolean isBinderAlive(); }
