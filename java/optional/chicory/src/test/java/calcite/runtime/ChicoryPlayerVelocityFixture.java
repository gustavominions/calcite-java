package calcite.runtime;

import calcite.game.*;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class ChicoryPlayerVelocityFixture {
    private static final UUID ID=new UUID(22,1),OTHER=new UUID(22,2);
    private static final String DIM="minecraft:overworld";
    private static final long WORLD=CalciteV1.Handle.make(3,0,1).raw(),NETHER=CalciteV1.Handle.make(3,1,1).raw();
    private static final Vec3 ZERO=new Vec3(0,0,0),PUSH=new Vec3(10,-10,.125);
    private static void check(boolean v){if(!v)throw new AssertionError();}
    private static CalciteV1PlayerView.Player player(int n,UUID id,int region){
        return new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,n,1).raw(),"p"+n,id),
                WORLD,0,64,0,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),0,region,0,0,"",false);
    }
    private static CalciteV1PlayerView.EntityLoan loan(long raw,int region,UUID id){
        return new CalciteV1PlayerView.EntityLoan(region,WORLD,new CalciteV1EntitySnapshot(raw,1,id,0,64,0,0,0,0,0,0,20,0));
    }
    private static final AuthoritativeMovement.World GEOMETRY=new AuthoritativeMovement.World(){
        public AuthoritativeMovement.Physics simulate(AuthoritativeMovement.Snapshot p,Vec3 delta,boolean onGround){return p.physics();}
        public boolean boxFree(AuthoritativeMovement.Snapshot p,Aabb b){return true;}
        public boolean collidesWithAnythingNew(AuthoritativeMovement.Snapshot p,Aabb b,Vec3 dest){return false;}
        public boolean noBlocksAround(AuthoritativeMovement.Snapshot p){return true;}
    };
    public static void run()throws Exception{
        var root=Files.createTempDirectory("wasm-player-velocity");
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-velocity.hex")).replaceAll("\\s",""));
        var own=player(1,ID,3);var other=player(2,OTHER,8);
        var view=new CalciteV1PlayerView(List.of(own,other),List.of(),null,List.of(),null,null,raw->{
            if(raw==0x0200_0001_0000_0001L)return loan(raw,3,ID);
            if(raw==0x0200_0001_0000_0002L)return loan(raw,8,OTHER);
            if(raw==0x0200_0001_8000_0042L)return loan(raw,3,new UUID(0,42));
            return null;
        });
        var region=CalciteV1AdmissionView.Region.forOwner(3,WORLD);
        var names=new CalciteV1WorldView(List.of(new CalciteV1WorldView.Entry(0,WORLD,DIM),
                new CalciteV1WorldView.Entry(1,NETHER,"minecraft:the_nether")),Map.of(),null);
        var blocks=new CalciteV1WorldBlocks(id->null,()->names);
        try{
            for(boolean grant:List.of(false,true)){
                var motion=SavedPlayerPosition.stockJoinMotion(GEOMETRY,new Vec3(0,64,0),new AuthoritativeMovement.Angles(0,0),null);
                var frames=new ArrayList<byte[]>();var receipts=new ArrayList<byte[]>();int[] live={0};
                var owner=new PreparedCohortService.PluginPlayers(){
                    public Optional<PlayJoinPackets.Abilities> abilities(UUID p){throw new AssertionError();}
                    public Optional<List<Optional<ScalarItemStacks.Stack>>> inventory(UUID p){throw new AssertionError();}
                    public boolean mode(UUID p,PlayJoinPackets.GameMode m){throw new AssertionError();}
                    public boolean abilities(UUID p,PlayJoinPackets.Abilities a){throw new AssertionError();}
                    public Optional<PreparedCohortService.PluginVelocity> velocity(UUID who,String dim,PreparedCohortService.PluginRegionPoint point){
                        check(who.equals(ID)&&dim.equals(DIM));
                        // The second presence check is at commit, not at the ABI call.
                        return PreparedWorldPlay.pluginVelocityLease(motion,42,()->live[0]==0||live[0]++==1,point,frames::add);
                    }
                };
                if(grant){
                    var token=CalciteV1.ContextToken.make(CalciteV1.Scope.REGION,false,1,1);
                    var args=List.of(new CalciteV1HostServices.Argument("handle:entity",0x0200_0001_0000_0001L,new byte[0]),
                            new CalciteV1HostServices.Argument("layout:Vec3",0,new byte[24]));
                    try(var loan=new CalciteV1PlayerControls(()->owner).begin("motion",
                            new CalciteV1.Invocation(token,5,1),names,view,new CalciteV1AdmissionView(region,null))){
                        for(int i=0;i<8*1024*1024/(256+40);i++)check(loan.invoke(44,args).status()==0);
                        check(loan.invoke(44,args).status()==-15);
                        loan.finish(false);
                        check(frames.isEmpty());
                    }
                }
                var messages=new CalciteV1PlayerMessages(()->(id,b)->{check(id.equals(ID));receipts.add(b);return true;},
                        new CalciteV1PlayerControls(()->owner));
                try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
                    public UUID player(long h){return null;}public String world(long h){return null;}
                });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h->null,null),data,
                        new CalciteV1GlobalTaskService(16),null,null,blocks,null,null,null,messages))){
                    check(host.loadTrusted("motion",grant?5:1,1,ChicoryEndpoint.module("motion",wasm),0).status()==0);
                    host.start(0);
                    for(int i=0;i<4;i++){
                        live[0]=i==2?1:0;host.changedWorld(region,view,own.identity().handle(),NETHER,WORLD,i);
                        check(receipts.size()==(grant&&i>0?i:i+1));
                        check(frames.size()==(!grant?0:i==3?2:1));
                        check(motion.snapshot().physics().velocity().equals(grant&&i<3?PUSH:ZERO));
                        check(motion.snapshot().profile().body().impulseGrace()==(grant?10:0));
                    }
                    if(grant){
                        var first=(PlayEntityPackets.Velocity)PlayEntityPackets.read(frames.getFirst());
                        check(first.entity()==42&&!first.additive()&&first.motion().x()==10&&first.motion().y()==-10);
                        check(Math.abs(first.motion().z()-.125)<.001);
                        var last=(PlayEntityPackets.Velocity)PlayEntityPackets.read(frames.getLast());
                        check(last.entity()==42&&!last.additive()&&last.motion().equals(new PackedVelocity.Vec(0,0,0)));
                        motion.endServerTick(false);check(motion.snapshot().profile().body().impulseGrace()==10);
                        for(int i=0;i<11;i++)motion.endServerTick(true);check(motion.snapshot().profile().body().impulseGrace()==0);
                    }
                }
            }
            var saved=new CompoundTag(Map.of("Motion",new ListTag(6,List.of(new DoubleTag(1),new DoubleTag(2),new DoubleTag(3))),
                    "current_impulse_context_reset_grace_time",new DoubleTag(19.5)));
            var rejoined=SavedPlayerPosition.stockJoinMotion(GEOMETRY,ZERO,new AuthoritativeMovement.Angles(0,0),saved);
            check(rejoined.snapshot().physics().velocity().equals(new Vec3(1,2,3))&&rejoined.snapshot().profile().body().impulseGrace()==19);
            boolean[] local={true};var lease=PreparedWorldPlay.pluginVelocityLease(rejoined,7,()->true,(x,z)->local[0],packet->{}).orElseThrow();
            local[0]=false;lease.set(ZERO);check(rejoined.snapshot().physics().velocity().equals(new Vec3(1,2,3)));
            local[0]=true;lease.set(PUSH);check(rejoined.snapshot().profile().body().impulseGrace()==19&&rejoined.snapshot().physics().velocity().equals(PUSH));
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory entity velocity: owned player alias, bounds, directed motion, rollback, withdrawn owner and grace passed");
    }
}
