package calcite.plugin;

import calcite.game.Vec3;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.runtime.PreparedCohortService;
import calcite.wire.*;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;

public final class ChicoryStockSoundFixture {
    private static final UUID TARGET=new UUID(20,1),NEAR=new UUID(20,2),EDGE=new UUID(20,3),OTHER=new UUID(20,4);
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final Vec3 AT=new Vec3(-0.1875,64.25,2.5);
    private record Peer(UUID uuid,String world,Vec3 pos){}
    private record Frame(UUID id,PlaySoundPackets.At sound){}
    private static void check(boolean condition){if(!condition)throw new AssertionError();}
    private static CalciteV1PlayerView.Player player(long index,long world,long region,UUID uuid){
        var id=new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,index,1).raw(),"p"+index,uuid);
        return new CalciteV1PlayerView.Player(id,world,0,64,0,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),0,region,0,0,"",false);
    }
    public static void run()throws Exception{
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-sound.hex")).replaceAll("\\s",""));
        var root=Files.createTempDirectory("wasm-player-sound");long world=CalciteV1.Handle.make(3,0,1).raw(),nether=CalciteV1.Handle.make(3,1,1).raw();
        var near=new Peer(NEAR,OVER,new Vec3(AT.x()+31.999,AT.y(),AT.z()));
        var online=new ArrayList<>(List.of(new Peer(TARGET,OVER,new Vec3(400,80,16)),near,
                new Peer(EDGE,OVER,new Vec3(AT.x()+32,AT.y(),AT.z())),new Peer(OTHER,NETHER,AT)));
        var frames=new ArrayList<Frame>();long[] draws={0};
        var sink=new PreparedCohortService.PluginSoundMessages(){
            public boolean send(UUID id,byte[] b){throw new AssertionError();}
            public void particles(String dim,double x,double y,double z,byte[] b){throw new AssertionError();}
            public boolean hasSoundWorld(String dimension){return OVER.equals(dimension)||NETHER.equals(dimension);}
            public void sound(PreparedCohortService.PluginSound fx){
                try{fx.deliver(online,p->fx.receives(p.uuid(),p.world(),p.pos()),(p,b)->{
                    try{frames.add(new Frame(p.uuid(),(PlaySoundPackets.At)PlaySoundPackets.decode(b)));}
                    catch(ProtocolException bad){throw new UncheckedIOException(bad);}
                },()->++draws[0]);}catch(ProtocolException bad){throw new UncheckedIOException(bad);}
            }
        };
        var target=player(1,world,2,TARGET);var foreign=player(2,world,9,new UUID(0,9));
        var view=new CalciteV1PlayerView(List.of(target,foreign),List.of(),null,List.of(),null,null);
        var region=CalciteV1AdmissionView.Region.forOwner(2,world);
        var directory=new CalciteV1WorldView(List.of(new CalciteV1WorldView.Entry(0,world,OVER),
                new CalciteV1WorldView.Entry(1,nether,NETHER)),Map.of(),null);
        var blocks=new CalciteV1WorldBlocks(id->null,()->directory);
        try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h->null,null),data,
                new CalciteV1GlobalTaskService(16),null,null,blocks,null,null,null,new CalciteV1PlayerMessages(()->sink)))){
            check(host.loadTrusted("sounds",1,1,ChicoryEndpoint.module("sounds",wasm),0).status()==0);
            host.start(0);
            host.changedWorld(region,view,target.identity().handle(),nether,world,0);
            check(frames.size()==2&&draws[0]==2);
            var sound=new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId("minecraft:entity.cat.ambient"));
            var src=PlaySoundPackets.Source.MASTER;var pos=new PlaySoundPackets.Position(-1,514,20);
            check(frames.getFirst().equals(new Frame(TARGET,new PlaySoundPackets.At(sound,src,pos,0,.5f,1))));
            check(frames.get(1).equals(new Frame(NEAR,new PlaySoundPackets.At(sound,src,pos,2,1.25f,2))));
            host.changedWorld(region,view,target.identity().handle(),nether,world,1); // staged sounds discarded
            check(frames.size()==2&&draws[0]==2);
            online.clear();
            host.changedWorld(region,view,target.identity().handle(),nether,world,2);
            check(frames.size()==2&&draws[0]==3); // no stale directed draw, empty broadcast still draws
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory stock sounds: master packets, precise range, target, RNG draws and rollback passed");
    }
}
