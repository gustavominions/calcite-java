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
    public static void main(String[] args){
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
