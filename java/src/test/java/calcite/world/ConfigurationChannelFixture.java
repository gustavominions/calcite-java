package calcite.world;

import calcite.plugin.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

final class ConfigurationChannelFixture {
    private static final long CAP=1L<<17,FEATURE=1L<<8;
    private record Message(String owner,int channel,byte[] payload){}
    private final ArrayBlockingQueue<Message> messages=new ArrayBlockingQueue<>(16);
    private final java.util.concurrent.atomic.AtomicBoolean releaseGlobal=new java.util.concurrent.atomic.AtomicBoolean();
    void releaseGlobal(){releaseGlobal.set(true);}
    private int reg(CalciteV1Core api,CalciteV1.ContextToken t,String name,int mask){
        var bytes=name.getBytes(StandardCharsets.UTF_8);
        return api.dispatch(129,t,bytes,0,bytes.length,mask);
    }
    private static int send(CalciteV1Core api,CalciteV1.ContextToken t,String channel,byte[] bytes){
        return send(api,t,CalciteV1AdmissionView.CURRENT_CONNECTION,channel,bytes);
    }
    private static int send(CalciteV1Core api,CalciteV1.ContextToken t,long handle,String channel,byte[] bytes){
        var id=channel.getBytes(StandardCharsets.UTF_8);var memory=Arrays.copyOf(id,id.length+bytes.length);
        System.arraycopy(bytes,0,memory,id.length,bytes.length);
        int status=api.dispatch(130,t,memory,handle,0,id.length,id.length,bytes.length);
        Arrays.fill(memory,(byte)0);
        return status;
    }
    private static void eq(int got,int want){if(got!=want)throw new AssertionError(got+" != "+want);}
    private CalciteV1CohortRuntime.Module mod(String owner,long grants,long features){
        return new CalciteV1CohortRuntime.Module(owner,grants,features,()->new CalciteV1PluginRuntime.Module(){
            long active,retired;
            public int abiVersion(){return 0x10001;}
            public void close(){}
            public int onLoad(CalciteV1.ContextToken t,CalciteV1Core api){
                if(grants==0){eq(reg(api,t,"bogus",8),CalciteV1.MISSING_CAPABILITY);return 0;}
                if(features==0){eq(reg(api,t,"bogus",8),CalciteV1.UNSUPPORTED);return 0;}
                if(owner.equals("aborted")){eq(reg(api,t,"lanes:beta",8),0);return -10;}
                if(owner.equals("alpha")){
                    for(String reserved:List.of("register",":unregister","minecraft:brand","velocity:player_info"))
                        eq(reg(api,t,reserved,8),-12);
                    eq(reg(api,t,"lanes:bad#id",8),-1);
                    eq(api.dispatch(129,t,new byte[]{(byte)255},0,1,8),-13);
                    eq(reg(api,t,"lanes:alpha",0),-1);
                    eq(reg(api,t,"lanes:alpha",1),-1);
                    for(int unsupported:new int[]{4,12,20,28})eq(reg(api,t,"lanes:alpha",unsupported),CalciteV1.UNSUPPORTED);
                    eq(reg(api,t,"lanes:alpha",24),0);eq(reg(api,t,"lanes:alpha",24),0);eq(reg(api,t,"lanes:alpha",8),-12);
                    eq(reg(api,t,"lanes:playonly",16),0);
                    eq(api.dispatch(74,t,new byte[8],39,1,0),0);
                    eq(api.dispatch(74,t,new byte[8],2,1,0),0);
                }else{
                    eq(reg(api,t,"lanes:alpha",8),-12);eq(reg(api,t,"lanes:beta",8),0);eq(reg(api,t,"lanes:play",16),0);
                }
                return 0;
            }
            public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core api)throws Exception{
                if(kind==0&&target==39){
                    if(releaseGlobal.getAndSet(false)){
                        eq(t.scope(),CalciteV1.Scope.GLOBAL.code());
                        if(retired!=0)eq(send(api,t,retired,"lanes:alpha",new byte[]{99}),0);
                        eq(send(api,t,active,"lanes:playonly",new byte[]{99}),0);
                        eq(send(api,t,active,"lanes:alpha",new byte[]{67}),0);
                        eq(send(api,t,active,"lanes:alpha",new byte[]{68}),0);
                    }
                    return 0;
                }
                if(kind==0 && target==2){
                    var frame=new byte[length];eq(api.dispatch(6,t,frame,0,length),length);
                    var fields=((calcite.wire.NbtCodec.CompoundTag)calcite.wire.NbtCodec.readNetwork(frame)).children();
                    retired=active;active=((calcite.wire.NbtCodec.LongTag)fields.get("connection")).value();
                    eq(send(api,t,"lanes:missing",new byte[0]),-9);
                    eq(send(api,t,"lanes:beta",new byte[0]),-10);
                    eq(send(api,t,"lanes:alpha",new byte[]{65}),0);
                    eq(send(api,t,"lanes:alpha",new byte[]{66}),0);return 0;
                }
                eq(kind,3);eq(t.scope(),CalciteV1.Scope.NET.code());eq(reg(api,t,"more",8),CalciteV1.WRONG_SCOPE);
                var bytes=new byte[length];eq(api.dispatch(6,t,bytes,0,length),length);
                if(owner.equals("beta"))eq(send(api,t,"lanes:play",bytes),CalciteV1.WRONG_PHASE);
                eq(send(api,t,"lanes:"+owner,bytes),0);
                if(Arrays.equals(bytes,new byte[]{99}))return -10;
                messages.add(new Message(owner,(int)target,bytes));return 0;
            }
        });
    }
    List<CalciteV1CohortRuntime.Module> modules(){
        return List.of(mod("denied",0,FEATURE),mod("unoffered",CAP,0),mod("aborted",CAP,FEATURE),
                mod("alpha",CAP|1,1|FEATURE),mod("beta",CAP,1|FEATURE));
    }
    void check(String owner,int index,byte[] bytes)throws Exception{
        var message=messages.poll(5,TimeUnit.SECONDS);
        if(message==null||!message.owner().equals(owner)||message.channel()!=index||!Arrays.equals(message.payload(),bytes))
            throw new AssertionError("wrong custom channel owner, index, or payload");
    }
}
