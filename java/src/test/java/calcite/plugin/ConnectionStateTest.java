package calcite.plugin;

import java.util.Arrays;

public final class ConnectionStateTest {
    private static final long A=CalciteV1.Handle.make(9,1,1).raw(), B=CalciteV1.Handle.make(9,2,1).raw();
    private static final long CURRENT=CalciteV1AdmissionView.CURRENT_CONNECTION;
    private static final CalciteV1.ContextToken T=CalciteV1.ContextToken.make(CalciteV1.Scope.NET,false,2,1);
    private static final byte[] EMPTY=new byte[0];
    private static CalciteV1Core loan(String plugin,CalciteV1AdmissionView.Net view){
        return new CalciteV1Core(new CalciteV1.Invocation(T,0,1),plugin,EMPTY,EMPTY,null,null,null,null,
                new CalciteV1AdmissionView(null,view));
    }
    private static void eq(int want,int got){if(want!=got)throw new AssertionError(want+" != "+got);}
    private static final CalciteV1.ContextToken R=CalciteV1.ContextToken.make(CalciteV1.Scope.REGION,false,3,1);
    private static CalciteV1PlayerView.Player player(CalciteV1AdmissionView.Net net){
        var id=new CalciteV1PlayerView.Identity(CalciteV1AdmissionView.kindOf(net.liveConnection(),1),
                "p"+new CalciteV1.Handle(net.liveConnection()).index(),new java.util.UUID(0,net.liveConnection()));
        return new CalciteV1PlayerView.Player(id,1,0,0,0,0,0,new CalciteV1PlayerView.WireName(EMPTY,0),0,
                0,0,0,"",false,20,5,0,net);
    }
    private static CalciteV1Core region(String plugin,CalciteV1ConnectionPosts posts,CalciteV1AdmissionView.Net... nets){
        var players=Arrays.stream(nets).map(ConnectionStateTest::player).toList();
        var view=new CalciteV1PlayerView(players,java.util.List.of(),null,null,null,null);
        var core=new CalciteV1Core(new CalciteV1.Invocation(R,0,1),plugin,EMPTY,EMPTY,null,null,null,view);
        core.bindConnectionPosts(posts);
        return core;
    }
    private static void regionPosts(){
        var as=new CalciteV1AdmissionView.ConnectionState(A);
        var bs=new CalciteV1AdmissionView.ConnectionState(B);
        var a=new CalciteV1AdmissionView.Net(A,4).withState(as);
        var b=new CalciteV1AdmissionView.Net(B,4).withState(bs);
        var posts=new CalciteV1ConnectionPosts();
        byte[] out={0},in={1};
        try(var one=region("one",posts,a,b);var two=region("two",posts,a,b)){
            eq(-3,one.connectionStateWrite(R,CURRENT,in,0,1));
            eq(0,one.connectionStateWrite(R,A,in,0,1));in[0]=2;
            eq(0,one.connectionStateWrite(R,B,in,0,1));
            eq(1,one.connectionStateRead(R,A,out,0,1));eq(1,out[0]);
            eq(1,one.connectionStateRead(R,B,out,0,1));eq(2,out[0]);
            eq(0,two.connectionStateRead(R,A,out,0,1));
            eq(0,two.connectionStateWrite(R,A,in,0,1));
            one.finishConnectionState(true);two.finishConnectionState(true);
        }
        try(var one=region("one",posts,a,b)){
            eq(0,one.connectionStateRead(R,A,out,0,1));
            in[0]=3;eq(0,one.connectionStateWrite(R,A,in,0,1));one.finishConnectionState(true);
        }
        try(var one=region("one",posts,a,b)){
            in[0]=4;eq(0,one.connectionStateWrite(R,A,in,0,1));
            byte[] max=new byte[262145];
            eq(-1,one.connectionStateWrite(R,A,max,0,max.length));
            for(int i=0;i<31;i++)eq(0,one.connectionStateWrite(R,B,max,0,262144));
            eq(-15,one.connectionStateWrite(R,B,max,0,262144));
            one.finishConnectionState(false);
        }
        bs.close(); // a replacement at the same slot must not see a queued write
        long replacement=CalciteV1.Handle.make(9,2,2).raw();
        var fresh=new CalciteV1AdmissionView.Net(replacement,4).withState(new CalciteV1AdmissionView.ConnectionState(replacement));
        posts.drain("one"::equals); // the second plugin was disabled before the turn
        try(var one=region("one",posts,a,fresh);var two=region("two",posts,a,fresh)){
            eq(1,one.connectionStateRead(R,A,out,0,1));eq(3,out[0]);
            eq(-3,one.connectionStateRead(R,B,out,0,1));eq(0,one.connectionStateRead(R,replacement,out,0,1));
            eq(0,two.connectionStateRead(R,A,out,0,1));
            eq(0,one.connectionStateWrite(R,A,EMPTY,0,0));one.finishConnectionState(true);
            eq(1,one.connectionStateRead(R,A,out,0,1));
            posts.drain(id->true);eq(0,one.connectionStateRead(R,A,out,0,1));
        }
    }
    public static void main(String[] args){
        regionPosts();
        var state=new CalciteV1AdmissionView.ConnectionState(A);
        var a=new CalciteV1AdmissionView.Net(A,3).withState(state);
        byte[] input={1,2,3};
        try(var one=loan("one",a);var two=loan("two",a)){
            eq(0,one.connectionStateRead(T,CURRENT,EMPTY,0,0));
            eq(0,one.connectionStateWrite(T,A,input,0,3));input[0]=0;
            eq(3,one.connectionStateRead(T,CURRENT,EMPTY,0,0));
            byte[] out=new byte[3];eq(3,one.dispatch(135,T,out,0,3));
            if(!Arrays.equals(out,new byte[]{1,2,3}))throw new AssertionError("aliased write");
            eq(0,two.connectionStateRead(T,A,out,0,3));
            one.finishConnectionState(true);
            eq(0,two.connectionStateRead(T,A,out,0,3));
            eq(-3,two.connectionStateWrite(T,B,input,0,3));
            eq(-1,two.connectionStateWrite(T,A,input,1,3));
            eq(-2,two.connectionStateWrite(T,0,input,0,3));
        }
        try(var one=loan("one",a)){
            byte[] maximum=new byte[262145];
            eq(-1,one.connectionStateWrite(T,A,maximum,0,maximum.length));
            for(int i=0;i<31;i++)eq(0,one.connectionStateWrite(T,A,maximum,0,262144));
            eq(-15,one.connectionStateWrite(T,A,maximum,0,262144));
            one.finishConnectionState(false);
        }
        try(var one=loan("one",a)){
            eq(3,one.connectionStateRead(T,A,EMPTY,0,0));
            eq(0,one.connectionStateWrite(T,A,EMPTY,0,0));one.finishConnectionState(true);
        }
        try(var one=loan("one",a)){
            eq(0,one.connectionStateRead(T,A,EMPTY,0,0));
            eq(0,one.connectionStateWrite(T,A,input,0,3));state.close();
            eq(-3,one.connectionStateRead(T,A,EMPTY,0,0));
            one.finishConnectionState(true);
            eq(-3,one.connectionStateWrite(T,A,input,0,3));
        }
        try(var one=loan("one",new CalciteV1AdmissionView.Net(B,3))){
            eq(CalciteV1.UNSUPPORTED,one.connectionStateRead(T,B,EMPTY,0,0));
        }
        System.out.println("ConnectionStateTest: per-plugin isolation, staged commit/rollback, retained results, quotas, clear and close");
    }
}
