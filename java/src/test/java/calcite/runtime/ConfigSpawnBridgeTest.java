package calcite.runtime;

import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.PlayJoinPackets.*;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

public final class ConfigSpawnBridgeTest {
    private static final Result CLIENT=new Result(new LoginPackets.Profile(new UUID(1,2),"Example",List.of()),
            ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final Result FINAL_OPTIONS=new Result(CLIENT.profile(),CLIENT.clientInformation(),Optional.of("updated"),true);
    private static final Result OTHER=new Result(new LoginPackets.Profile(new UUID(1,3),"Other",List.of()),
            CLIENT.clientInformation(),CLIENT.clientBrand(),true);

    private static final class RealOwner implements ConfigSpawnBridge.Host {
        final PlayerPlacementTest.Fixture world = new PlayerPlacementTest.Fixture();
        Thread owner;
        int allocations,checks,requests;
        boolean allow=true,differentPosition;
        java.util.function.IntSupplier sharedIds;
        Result expectedFinal=FINAL_OPTIONS;
        PlayerPlacement last;
        void requireOwner() {
            if(owner==null)owner=Thread.currentThread();
            if(Thread.currentThread()!=owner||owner.isVirtual())throw new AssertionError("world callback on connection thread");
        }
        public PlayerPlacement begin(Result a)throws IOException {
            requireOwner();requests++;
            return last=PlayerPlacement.begin(a.profile().id(),
                    new PlayerPlacement.Settings(GameMode.SPECTATOR,false,0),world,id->null,()->0);
        }
        public void recheckAdmission(Result finale)throws IOException {
            requireOwner();checks++;
            if(!allow)throw new IOException("world admission refused at configuration acknowledgement");
            if(!finale.equals(expectedFinal))throw new AssertionError("ack's options were not passed through");
        }
        public int nextEntityId(){
            requireOwner();int previous=allocations++;
            return sharedIds==null?77+previous:sharedIds.getAsInt();
        }
        public PlayJoinBootstrap.Bootstrap bootstrap(Result finale,PlayerPlacement.Join placed){
            requireOwner();
            var prefix=JoinWirePrefix.of(placed,List.of(new JoinWirePrefix.Dimension("overworld",0,63,Difficulty.NORMAL,false,false)),
                    new JoinWirePrefix.Settings(false,10,8,4,false,false,false,true,false));
            var root=new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty());
            var p=placed.position();var r=placed.rotation();
            var tabs=new PlayRecipePackets.BookTab(false,false);
            return new PlayJoinBootstrap.Bootstrap(prefix,
                    new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(placed.entityId(),(byte)24),
                    new CommandTreePacket.Tree(List.of(root),0),
                    new PlayRecipePackets.BookSettings(tabs,tabs,tabs,tabs),
                    new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    new PlayJoinBootstrap.PlayerPosition(1,p.x()+(differentPosition?1:0),p.y(),p.z(),0,0,0,r.yaw(),r.pitch(),0),
                    new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag("test fixture, not a server"),Optional.empty()));
        }
    }
    private static void check(boolean b,String what){if(!b)throw new AssertionError(what);}
    private static void until(java.util.function.BooleanSupplier run)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!run.getAsBoolean()&&System.nanoTime()-end<0)Thread.sleep(2);
        check(run.getAsBoolean(),"timed out waiting for test handoff");
    }
    private static <T> T pump(Future<T> f,ExecutorService owner,ConfigSpawnBridge bridge)throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!f.isDone()&&System.nanoTime()-end<0){owner.submit((Runnable)bridge::tick).get(3,TimeUnit.SECONDS);Thread.sleep(2);}
        return f.get(3,TimeUnit.SECONDS);
    }
    private static void rejects(Future<?> f,Class<?> error)throws Exception{
        try{f.get(3,TimeUnit.SECONDS);throw new AssertionError("expected "+error.getSimpleName());}
        catch(ExecutionException e){check(error.isInstance(e.getCause()),e.toString());}
    }
    private static void scenario(boolean ack,boolean allow,boolean wrongPosition)throws Exception{
        var host=new RealOwner();host.allow=allow;host.differentPosition=wrongPosition;
        try(var owner=Executors.newSingleThreadExecutor();var net=Executors.newVirtualThreadPerTaskExecutor()){
            var bridge=new ConfigSpawnBridge(host,1,Duration.ofSeconds(4));
            var prepare=net.submit(()->bridge.prepare(CLIENT));
            until(()->bridge.pending()==1);
            rejects(net.submit(()->bridge.prepare(CLIENT)),IOException.class);
            rejects(net.submit(()->bridge.prepare(OTHER)),IOException.class);
            owner.submit((Runnable)bridge::tick).get();
            check(!prepare.isDone()&&host.allocations==0,"must not finish configuration before FULL and entities");
            owner.submit(()->{host.world.full=true;host.world.entities=true;}).get();
            var lease=pump(prepare,owner,bridge);
            owner.submit((Runnable)bridge::tick).get();
            check(host.allocations==0&&host.checks==0,"no commit or permission checks before ack");
            check(host.world.actions.stream().filter("keep 3"::equals).count()>=2,"ready spawn ticket renewed");
            if(ack){
                var done=net.submit(()->lease.admit(FINAL_OPTIONS));
                if(allow&&!wrongPosition){
                    var boot=pump(done,owner,bridge);
                    check(boot.prefix().login().entityId()==77&&boot.encode().size()==11,"authoritative bootstrap");
                    check(host.checks==1&&host.allocations==1,"one allocation");
                    rejects(net.submit(()->lease.admit(FINAL_OPTIONS)),IOException.class);
                }else{
                    try{pump(done,owner,bridge);throw new AssertionError("accepted rejected bootstrap");}
                    catch(ExecutionException e){check(e.getCause() instanceof IOException,e.toString());}
                    check(host.checks==1&&host.allocations==(wrongPosition?1:0),"allocation must follow late admission check");
                }
            }
            lease.close();
            owner.submit((Runnable)bridge::tick).get();
            check(bridge.pending()==0,"closed lease must be removed");
            if(!ack)check(owner.submit(()->host.last.state()).get()==PlayerPlacement.State.CANCELLED,"no ghost spawn");
            owner.submit(bridge::shutdownOnCoordinator).get();
            rejects(net.submit(()->bridge.prepare(CLIENT)),IOException.class);
        }
    }
    private static void timeoutAndClose() throws Exception{
        var host=new RealOwner();
        try(var owner=Executors.newSingleThreadExecutor();var net=Executors.newVirtualThreadPerTaskExecutor()){
            var shortWait=new ConfigSpawnBridge(host,1,Duration.ofMillis(100));
            var task=net.submit(()->shortWait.prepare(CLIENT));rejects(task,SocketTimeoutException.class);
            owner.submit((Runnable)shortWait::tick).get();
            check(shortWait.pending()==0 && host.allocations==0,"timeout released without allocation");
            var bridge=new ConfigSpawnBridge(host,1,Duration.ofSeconds(3));
            var blocked=net.submit(()->bridge.prepare(CLIENT));until(()->bridge.pending()==1);
            owner.submit(bridge::shutdownOnCoordinator).get();
            rejects(blocked,IOException.class);
            check(bridge.pending()==0,"shutdown drained waiters");
        }
    }
    private static void reorderedAck()throws Exception{
        var a=new RealOwner();var b=new RealOwner();var ids=new StockEntityIds();
        a.sharedIds=ids;b.sharedIds=ids;b.expectedFinal=OTHER;
        try(var owner=Executors.newSingleThreadExecutor();var net=Executors.newVirtualThreadPerTaskExecutor()){
            var first=new ConfigSpawnBridge(a,1,Duration.ofSeconds(8));
            var later=new ConfigSpawnBridge(b,1,Duration.ofSeconds(8));
            owner.submit(()->{a.world.full=a.world.entities=b.world.full=b.world.entities=true;}).get();
            var firstPrepare=net.submit(()->first.prepare(CLIENT));
            until(()->first.pending()==1);
            var firstLease=pump(firstPrepare,owner,first);
            var laterPrepare=net.submit(()->later.prepare(OTHER));
            until(()->later.pending()==1);
            var laterLease=pump(laterPrepare,owner,later);
            check(a.allocations==0&&b.allocations==0,"preparation must not allocate a join ID");
            // A accepted/ready first, but B acknowledges and commits first.
            var bAck=net.submit(()->laterLease.admit(OTHER));
            var bJoined=pump(bAck,owner,later);
            check(bJoined.prefix().login().entityId()==1&&a.allocations==0,"later socket committed first");
            var aAck=net.submit(()->firstLease.admit(FINAL_OPTIONS));
            var aJoined=pump(aAck,owner,first);
            check(aJoined.prefix().login().entityId()==2,"join ID must follow commit, not socket order");
            firstLease.close();laterLease.close();
            owner.submit(first::shutdownOnCoordinator).get();
            owner.submit(later::shutdownOnCoordinator).get();
        }
    }
    public static void main(String[] args)throws Exception{
        scenario(true,true,false);scenario(false,true,false);scenario(true,false,false);scenario(true,true,true);
        timeoutAndClose();reorderedAck();
        System.out.println("Spawn bridge: real owner thread, bounded reservations, late recheck, ACK ordering, validation, cancellation and shutdown passed");
    }
}
