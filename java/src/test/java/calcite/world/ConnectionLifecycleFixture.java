package calcite.world;

import calcite.plugin.*;
import calcite.wire.NbtCodec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashSet;
import java.util.Set;

/** Runs inside real configuration and region callbacks of the prepared cohort. */
final class ConnectionLifecycleFixture {
    private final Set<Long> configuring=new HashSet<>(),joinedHandles=new HashSet<>(),retired=new HashSet<>();
    private final java.util.Map<Long,Long> present=new java.util.HashMap<>();
    private int joins;
    private volatile int postChecks;
    int postChecks(){return postChecks;}
    int joined(){return joins;}
    CalciteV1CohortRuntime.Module module(){
        return new CalciteV1CohortRuntime.Module("connection-test",1,1,()->new CalciteV1PluginRuntime.Module(){
            public int abiVersion(){return 0x10001;}
            public void close(){}
            public int onLoad(CalciteV1.ContextToken t,CalciteV1Core api){
                for(long event:new long[]{3,4,57}){
                    int status=api.dispatch(74,t,new byte[8],event,1,0);
                    if(status!=0)return status;
                }
                return 0;
            }
            public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core api)throws Exception{
                var frame=new byte[length];equal(api.dispatch(6,t,frame,0,length),length);
                var data=((NbtCodec.CompoundTag)NbtCodec.readNetwork(frame)).children();
                if(target==57 && t.scope()==CalciteV1.Scope.REGION.code()){
                    long player=((NbtCodec.LongTag)data.get("player")).value();
                    long handle=present.get(player);
                    var bytes=new byte[8];
                    equal(api.connectionStateRead(t,handle,bytes,0,8),8);
                    if(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getLong()!=~handle)
                        throw new AssertionError("deferred state not delivered to its connection");
                    postChecks++;
                }else if(target==57){
                    long handle=((NbtCodec.LongTag)data.get("connection")).value();
                    if(!configuring.add(handle))throw new AssertionError("reused configuration handle");
                    var bytes=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(handle).array();
                    equal(api.connectionStateWrite(t,handle,bytes,0,8),0);
                }else{
                    long player=((NbtCodec.LongTag)data.get("player")).value();
                    var bytes=new byte[8];
                    if(target==4){
                        equal(api.dispatch(38,t,bytes,player,0),-3);
                        long closed=present.remove(player);
                        equal(api.connectionStateRead(t,closed,bytes,0,8),-3);
                        equal(api.connectionStateWrite(t,closed,bytes,0,8),-3);
                        retired.add(closed);
                        return 0;
                    }
                    equal(api.dispatch(38,t,bytes,player,0),0);
                    long handle=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getLong();
                    if(!configuring.contains(handle)||!joinedHandles.add(handle))
                        throw new AssertionError("play received a missing or reused socket handle");
                    for(long old:retired)equal(api.connectionStateRead(t,old,bytes,0,8),-3);
                    present.put(player,handle);
                    equal(api.connectionStateRead(t,handle,bytes,0,8),8);
                    if(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getLong()!=handle)
                        throw new AssertionError("wrong connection state");
                    equal(api.connectionStateWrite(t,handle,bytes,0,0),0);
                    equal(api.connectionStateRead(t,handle,bytes,0,8),0);
                    ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putLong(~handle);
                    equal(api.connectionStateWrite(t,handle,bytes,0,8),0);
                    java.util.Arrays.fill(bytes,(byte)0);
                    equal(api.connectionStateRead(t,handle,bytes,0,8),8);
                    if(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getLong()!=~handle)
                        throw new AssertionError("missing shadow of final write");
                    equal(api.connectionInfo(t,CalciteV1AdmissionView.CURRENT_CONNECTION,bytes,0,8),-3);
                    int n=api.connectionInfo(t,handle,new byte[0],0,0);
                    if(n<=0)throw new AssertionError("no play snapshot: "+n);
                    var info=new byte[n];equal(api.dispatch(135,t,info,0,n),n);
                    var values=((NbtCodec.CompoundTag)NbtCodec.readNetwork(info)).children();
                    if(!values.get("state").equals(new NbtCodec.IntTag(4))||!values.get("handle").equals(new NbtCodec.LongTag(handle))
                            ||!values.get("translated").equals(new NbtCodec.ByteTag((byte)0)))throw new AssertionError("not a direct play snapshot");
                    joins++;
                }
                return 0;
            }
        });
    }
    private static void equal(int got,int want){if(got!=want)throw new AssertionError("got "+got+" expected "+want);}
}
