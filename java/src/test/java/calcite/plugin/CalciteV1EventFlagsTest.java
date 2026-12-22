package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.world.BlockPos;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static calcite.plugin.CalciteV1.*;
import static calcite.plugin.CalciteV1Core.*;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;
import static calcite.wire.NbtCodec.*;

public final class CalciteV1EventFlagsTest {
    private static void eq(int expected,int actual) {
        if(expected!=actual) throw new AssertionError("expected "+expected+", got "+actual);
    }
    private static void flags(CalciteV1Core core, ContextToken token, int expect) {
        byte[] out={(byte)0xfe, -1, -1, -1, -1, (byte)0xfd};
        eq(0,core.eventFlags(token,out,1));
        eq(expect,ByteBuffer.wrap(out,1,4).order(ByteOrder.LITTLE_ENDIAN).getInt());
        eq((byte)0xfe,out[0]); eq((byte)0xfd,out[5]);
    }
    private static CalciteV1Core loan(Scope scope, long caps, CalciteV1Core.EventState state) {
        return CalciteV1Core.serviceLoan(new Invocation(token(scope),caps,1),"guest",state.input(),new byte[0],
                null,null,null,null,null,null,null,false,state);
    }
    private static ContextToken token(Scope scope) { return ContextToken.make(scope,false,1,0); }

    private static void builtIn(int id, Scope scope, boolean cancellable, Set<String> fixed, long caps,
                                int normalExpected) {
        var normalPlan=new CalciteV1EventRegistration.Plan("normal",Map.of((long)id,2),0);
        var watchPlan=new CalciteV1EventRegistration.Plan("watch",Map.of((long)id,8),0);
        var hooks=CalciteV1EventRegistration.activeBuiltIns(List.of(normalPlan,watchPlan),Set.of("watch","normal"));
        var seen=new int[1];
        var t=token(scope);
        var live=new CalciteV1LiveEvents((route,actual,input,state)->{
            try(var core=loan(actual,caps,state)){
                boolean observer=route.priority()==OBSERVE;
                int expected=observer && (normalExpected & EVENT_FLAG_CANCELLABLE)!=0 ? EVENT_FLAG_CANCELLED
                        : observer ? 0 : normalExpected;
                flags(core,t,expected);
                int res=core.dispatch(75,t,new byte[0],1);
                eq((expected & EVENT_FLAG_CANCELLABLE)!=0 ? 0 : -10,res);
                flags(core,t,res==0 ? expected | EVENT_FLAG_CANCELLED : expected);
                if(id==11 && !observer) {
                    var key="command".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    eq(caps==0 ? MISSING_CAPABILITY : -1,core.dispatch(77,t,key,0,key.length,0,0));
                }
            }
            seen[0]++;
            return new CalciteV1LiveEvents.Return(CalciteV1LiveEvents.End.RETURNED,0);
        },CalciteV1LiveEvents.basicValues(),hooks);
        live.dispatch(id,scope,new byte[]{10,0},false,cancellable,fixed,CalciteV1LiveEventLoans.entity(h->null));
        eq(2,seen[0]);
    }

    private static void blockPhases(){
        var t=token(Scope.REGION);
        var input=new CalciteV1BlockBreak.Input(new BlockPos(1,2,3),5,2,List.of());
        for (var phase:CalciteV1BlockBreak.Phase.values()) {
            for(boolean grantXp:List.of(false,true)) for(boolean writable:List.of(false,true)) {
                var state=new CalciteV1BlockBreak.State(1,input,phase,false,writable,null,grantXp);
                boolean cancel=phase==CalciteV1BlockBreak.Phase.PROJECTED && writable;
                boolean drops=writable && !phase.fixedDrops;
                boolean xp=writable && !phase.fixedXp && grantXp;
                int expected=(cancel?1:0) | (drops||xp?2:0);
                try(var core=loan(Scope.REGION,0,state)){
                    flags(core,t,expected);
                    // A malformed replacement fails as an argument only when the field isn't fixed.
                    for(String name:List.of("drops","xp")){
                        var key=name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        eq((name.equals("xp")?xp:drops) ? -1 : -10,core.dispatch(77,t,key,0,key.length,0,0));
                    }
                    eq(cancel?0:-10,core.dispatch(75,t,new byte[0],1));
                    flags(core,t,expected|(cancel?4:0));
                }
            }
        }
    }

    private static void custom(boolean mutable) throws Exception {
        var def=new CalciteV1CustomEvents.Definition("owner","changed",
                List.of(new CalciteV1CustomEvents.Field("n","i32",mutable)),true,false);
        var t=token(Scope.GLOBAL);
        var fire=new CalciteV1CustomEvents.Fire(new CalciteV1CustomEvents.Snapshot(List.of(def)),
                Map.of(65536L,List.of(new CalciteV1EventRegistration.Route("a",NORMAL,65536),
                        new CalciteV1EventRegistration.Route("b",OBSERVE,65536))),(route,state)->{
            try(var core=loan(Scope.GLOBAL,0,state)){
                if(route.priority()==NORMAL) {
                    flags(core,t,mutable?3:1); eq(0,core.dispatch(75,t,new byte[0],1));
                } else flags(core,t,4);
                return 0;
            }
        });
        int[] status={-1};
        byte[] answer=fire.fire("owner",65536,NbtCodec.writeNetwork(new CompoundTag(Map.of("n",new IntTag(1)))),status);
        eq(0,status[0]); eq(1,answer[0]);
    }

    public static void main(String[] args) throws Exception {
        builtIn(0,Scope.NET,true,Set.of(),0,2);
        builtIn(11,Scope.GLOBAL,true,Set.of(),0,1);
        builtIn(11,Scope.GLOBAL,true,Set.of(),1L<<12,3);
        builtIn(14,Scope.REGION,false,Set.of("xp","drops"),0,0);
        builtIn(14,Scope.REGION,false,Set.of("drops"),0,2);
        builtIn(39,Scope.GLOBAL,true,Set.of(),0,0);
        blockPhases();
        custom(false);custom(true);
        for (var scope:Scope.values()) {
            var t=token(scope); byte[] out={(byte)0xa1,(byte)0xb2,(byte)0xc3,(byte)0xd4};
            byte[] before=out.clone();
            try(var bare=new CalciteV1Core(new Invocation(t,0,1),"guest",new byte[0])){
                eq(scope==Scope.WORLDGEN||scope==Scope.STORAGE ? WRONG_SCOPE : WRONG_PHASE,bare.eventFlags(t,out,0));
                eq(STALE_CONTEXT,bare.eventFlags(new ContextToken(t.raw()+1),out,0));
                if(scope==Scope.NET) eq(-1,bare.eventFlags(t,out,1));
                eq(UNSUPPORTED,bare.dispatch(275,t,out,0));
            }
            if(!Arrays.equals(before,out)) throw new AssertionError("failed query changed memory");
        }
        System.out.println("event flags: active/observe, late rewards, permissions, custom fields and gate order passed");
    }
}
