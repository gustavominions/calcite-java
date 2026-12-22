package calcite.world;

import calcite.plugin.*;
import calcite.wire.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class PlayChannelFixture {
    static byte[] packet(String channel,byte[] bytes)throws ProtocolException{
        return ConfigurationPackets.writeCustomPayload(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,channel,bytes);
    }
    static CalciteV1CohortRuntime.Module module(String id){
        byte[] name=("lanes:"+id).getBytes(StandardCharsets.UTF_8);
        return new CalciteV1CohortRuntime.Module(id,1|(1L<<17),257,()->new CalciteV1PluginRuntime.Module(){
            final java.util.ArrayDeque<Long> pending=new java.util.ArrayDeque<>();
            public int abiVersion(){return 0x10001;}
            public void close(){}
            public int onLoad(CalciteV1.ContextToken t,CalciteV1Core api){
                if(id.equals("echo"))for(int event:new int[]{39,57})
                    if(api.dispatch(74,t,new byte[8],event,1,0)!=0)throw new AssertionError("event registration");
                return api.dispatch(129,t,name,0,name.length,16);
            }
            int post(CalciteV1Core api,CalciteV1.ContextToken t,long handle,int marker){
                byte[] m=Arrays.copyOf(name,name.length+1);m[name.length]=(byte)marker;
                int status=api.dispatch(130,t,m,handle,0,name.length,name.length,1);Arrays.fill(m,(byte)0);
                return status;
            }
            public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core api)throws Exception{
                if(kind==0){
                    if(target==39){
                        if(t.scope()!=CalciteV1.Scope.GLOBAL.code())throw new AssertionError("expected global tick");
                        while(!pending.isEmpty())if(post(api,t,pending.removeFirst(),3)!=0)throw new AssertionError("global post");
                    }else if(target==57&&t.scope()==CalciteV1.Scope.REGION.code()){
                        byte[] data=new byte[length],word=new byte[8];
                        if(api.dispatch(6,t,data,0,length)!=length)throw new AssertionError("region input");
                        var fields=((NbtCodec.CompoundTag)NbtCodec.readNetwork(data)).children();
                        long player=((NbtCodec.LongTag)fields.get("player")).value();
                        if(api.dispatch(38,t,word,player,0)!=0)throw new AssertionError("missing connection");
                        long handle=java.nio.ByteBuffer.wrap(word).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong();
                        if(post(api,t,CalciteV1AdmissionView.CURRENT_CONNECTION,0)!=-3||
                                post(api,t,handle,1)!=0||post(api,t,handle,2)!=0)throw new AssertionError("region posts");
                        // Enqueue succeeds; resolution is deferred and must reject a different generation.
                        var h=new CalciteV1.Handle(handle);
                        if(post(api,t,CalciteV1.Handle.make(9,h.index(),h.generation()+1).raw(),99)!=0)throw new AssertionError("deferred generation");
                        pending.add(handle);
                    }
                    return 0;
                }
                if(!id.equals("echo")||kind!=3||target!=0||t.scope()!=CalciteV1.Scope.NET.code())throw new AssertionError("wrong recipient");
                byte[] other="lanes:next".getBytes(StandardCharsets.UTF_8);
                if(api.dispatch(130,t,other,CalciteV1AdmissionView.CURRENT_CONNECTION,0,other.length,0,0)!=-10)
                    throw new AssertionError("foreign send");
                var out=Arrays.copyOf(name,name.length+length);
                if(api.dispatch(6,t,out,name.length,length)!=length)throw new AssertionError("payload length");
                return api.dispatch(130,t,out,CalciteV1AdmissionView.CURRENT_CONNECTION,0,name.length,name.length,length);
            }
        });
    }
}
