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
        return new CalciteV1CohortRuntime.Module(id,1L<<17,257,()->new CalciteV1PluginRuntime.Module(){
            public int abiVersion(){return 0x10001;}
            public void close(){}
            public int onLoad(CalciteV1.ContextToken t,CalciteV1Core api){return api.dispatch(129,t,name,0,name.length,16);}
            public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core api){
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
