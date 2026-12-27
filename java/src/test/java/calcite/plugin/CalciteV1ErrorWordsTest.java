package calcite.plugin;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** CAL-2904: actual shared ABI dispatcher and explicitly admitted cohort module owner. */
public final class CalciteV1ErrorWordsTest {
    private static final int LAST_ERROR=3, TAKE=135, LOG=4;
    private static final byte[] FLOOD=new byte[70_000];

    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].startsWith("--bench")){bench(args[0].equals("--bench-read"));return;}
        direct();
        activeOwner();
        System.out.println("ABI error words: exact function/status, success and stale-context isolation, retained bytes, new invocation reset, active callback/load diagnostics and checked backend stop reason.");
    }

    private static void direct(){
        var token=CalciteV1.ContextToken.make(CalciteV1.Scope.REGION,false,1,7);
        var stale=CalciteV1.ContextToken.make(CalciteV1.Scope.REGION,false,2,7);
        try(var core=new CalciteV1Core(new CalciteV1.Invocation(token,0,1),"words",new byte[0])){
            var memory=new byte[256];
            eq("",read(core,token));
            eq(CalciteV1.MISSING_CAPABILITY,core.dispatch(34,token,memory,0,1));
            eq("player_set_game_mode: missing_capability",read(core,token));
            eq(0,core.dispatch(LOG,token,memory,2,0,0));
            eq("player_set_game_mode: missing_capability",read(core,token));
            int oldLength=core.dispatch(LAST_ERROR,token,memory,0,0);
            eq("player_set_game_mode: missing_capability".getBytes(StandardCharsets.UTF_8).length,oldLength);
            eq(-15,core.dispatch(LOG,token,FLOOD,2,0,FLOOD.length));
            eq(oldLength,core.dispatch(TAKE,token,memory,0,memory.length));
            eq("player_set_game_mode: missing_capability",new String(memory,0,oldLength,StandardCharsets.UTF_8));
            eq("log: budget_exceeded",read(core,token));
            eq(CalciteV1.STALE_CONTEXT,core.dispatch(LOG,stale,memory,2,0,0));
            eq("log: budget_exceeded",read(core,token));
            eq(CalciteV1.UNSUPPORTED,core.dispatch(999,token,memory));
            eq("unknown: unsupported",read(core,token));
            core.lastError("local host detail");
            eq(0,core.dispatch(LOG,token,memory,2,0,0));
            eq("local host detail",read(core,token));
            eq(CalciteV1.UNSUPPORTED,core.dispatch(999,token,memory));
            eq("unknown: unsupported",read(core,token));
            core.lastError("fresh host detail");
            eq(0,core.dispatch(LOG,token,memory,2,0,0));
            eq("fresh host detail",read(core,token));
            eq(-1,core.dispatch(LAST_ERROR,token,memory,memory.length,256));
            eq("last_error: bad_argument",read(core,token));
        }
        try(var next=new CalciteV1Core(new CalciteV1.Invocation(stale,0,1),"words",new byte[0])){
            eq("",read(next,stale));
        }
    }

    private static void activeOwner()throws Exception{
        var root=Files.createTempDirectory("calcite-error-words-owner");
        var captured=new ByteArrayOutputStream();
        PrintStream original=System.err;
        var observed=new ArrayList<String>();
        var calls=new int[1];
        try(var console=new PrintStream(captured,true,StandardCharsets.UTF_8);
            var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
                public UUID player(long handle){return null;}
                public String world(long handle){return null;}
            });
            var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(
                    new CalciteV1PermissionService(h->null,null),data,new CalciteV1GlobalTaskService(1)))){
            System.setErr(console);
            // A refused load and an independently admitted ordinary live module.
            eq(-15,host.loadTrusted("badload",0,1,()->new CalciteV1PluginRuntime.Module(){
                public int abiVersion(){return 0x10001;}
                public int onLoad(CalciteV1.ContextToken t,CalciteV1Core core){return core.dispatch(LOG,t,FLOOD,2,0,FLOOD.length);}
                public int onCall(CalciteV1.ContextToken t,int kind,long target,int len,CalciteV1Core core){throw new AssertionError("refused load ran");}
                public void close(){}
            },0).status());
            eq(0,host.loadTrusted("words",1,1,()->new CalciteV1PluginRuntime.Module(){
                public int abiVersion(){return 0x10001;}
                public int onLoad(CalciteV1.ContextToken t,CalciteV1Core core){
                    eq("",read(core,t));
                    return core.dispatch(74,t,new byte[8],39,1,0);
                }
                public int onCall(CalciteV1.ContextToken t,int kind,long target,int len,CalciteV1Core core)throws Exception{
                    int n=++calls[0];
                    observed.add(read(core,t));
                    if(n==1){
                        int status=core.dispatch(LOG,t,FLOOD,2,0,FLOOD.length);
                        observed.add(read(core,t));
                        return status;
                    }
                    throw new IOException("fixture: backend stopped for its actual reason");
                }
                public void close(){}
            },0).status());
            host.start(0);
            var first=host.tick(1,1);
            eq(1,first.size());eq(-15,first.getFirst().status());
            var second=host.tick(2,2);
            eq(1,second.size());eq(-19,second.getFirst().status());
            require(second.getFirst().fault().orElseThrow().contains("fixture: backend stopped for its actual reason"),
                    "checked backend cause lost");
            eq(List.of("","log: budget_exceeded",""),observed);
            require(captured.toString(StandardCharsets.UTF_8).contains("plugin badload load returned -15: log: budget_exceeded"),
                    "load reason absent from actual module owner log");
            require(captured.toString(StandardCharsets.UTF_8).contains("plugin words callback returned -15: log: budget_exceeded"),
                    "callback reason absent from actual module owner log");
        }finally{
            System.setErr(original);
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static volatile long sink;
    // Separate allocation/wall comparison of the real refusal path. No Wasm or server performance claim.
    private static void bench(boolean readEach){
        var token=CalciteV1.ContextToken.make(CalciteV1.Scope.REGION,false,1,7);
        try(var core=new CalciteV1Core(new CalciteV1.Invocation(token,0,1),"words",new byte[0])){
            byte[] memory=new byte[256];long[] args={0,1},output={0,memory.length};
            for(int i=0;i<10;i++)loop(core,token,memory,args,output,20_000,readEach);
            var mx=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
            if(!mx.isThreadAllocatedMemoryEnabled())mx.setThreadAllocatedMemoryEnabled(true);
            long thread=Thread.currentThread().threadId(),alloc=mx.getThreadAllocatedBytes(thread),start=System.nanoTime();
            loop(core,token,memory,args,output,500_000,readEach);
            long elapsed=System.nanoTime()-start,bytes=mx.getThreadAllocatedBytes(thread)-alloc;
            eq("player_set_game_mode: missing_capability",read(core,token));
            System.out.printf(java.util.Locale.ROOT,"refusals=500000 read-each=%s allocation=%d elapsed-ms=%.3f checksum=%d%n",readEach,bytes,elapsed/1e6,sink);
        }
    }
    private static void loop(CalciteV1Core core,CalciteV1.ContextToken token,byte[] memory,long[] args,long[] out,int count,boolean readEach){
        long sum=0;
        for(int i=0;i<count;i++){
            int status=core.dispatch(34,token,memory,args);if(status!=CalciteV1.MISSING_CAPABILITY)throw new AssertionError(status);
            sum+=status;
            if(readEach){int n=core.dispatch(LAST_ERROR,token,memory,out);sum+=n+memory[0]+memory[n-1];}
        }
        sink=sum;
    }

    private static String read(CalciteV1Core core,CalciteV1.ContextToken t){
        var bytes=new byte[256];int n=core.dispatch(LAST_ERROR,t,bytes,0,bytes.length);
        require(n>=0&&n<=bytes.length,"last_error read returned "+n);
        return new String(bytes,0,n,StandardCharsets.UTF_8);
    }
    private static void eq(Object expected,Object actual){
        if(!java.util.Objects.equals(expected,actual))throw new AssertionError("wanted "+expected+", got "+actual);
    }
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
}
