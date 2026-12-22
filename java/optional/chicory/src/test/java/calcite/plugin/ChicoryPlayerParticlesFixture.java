package calcite.plugin;

import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.PlayParticlePackets;
import java.nio.file.*;
import java.util.*;

public final class ChicoryPlayerParticlesFixture {
    private static final UUID PLAYER=new UUID(2,3);
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static CalciteV1PlayerView.Player player(long index,long world,long region,UUID uuid) {
        var id=new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,index,1).raw(),"player"+index,uuid);
        return new CalciteV1PlayerView.Player(id,world,0,10,0,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),
                0,region,0,0,"",false);
    }
    public static void run()throws Exception {
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-particles.hex")).replaceAll("\\s",""));
        var root=Files.createTempDirectory("wasm-player-particles");
        var packets=new ArrayList<byte[]>();
        var broadcasts=new ArrayList<byte[]>();
        var sink=new calcite.runtime.PreparedCohortService.PluginWorldMessages(){
            public boolean send(UUID uuid,byte[] bytes){check(uuid.equals(PLAYER));packets.add(bytes);return true;}
            public void particles(String dimension,double x,double y,double z,byte[] bytes){
                check(dimension.equals("minecraft:overworld")&&x==1024.75&&y==-11.25&&z==8.125);
                broadcasts.add(bytes);
            }
        };
        var delivery=new CalciteV1PlayerMessages(()->sink);
        var permissions=new CalciteV1PermissionService(h->null,null);
        long world=CalciteV1.Handle.make(3,0,1).raw(),from=CalciteV1.Handle.make(3,1,1).raw();
        var p=player(1,world,2,PLAYER);var foreign=player(2,world,7,new UUID(0,7));
        var view=new CalciteV1PlayerView(List.of(p,foreign),List.of(),null,List.of(),null,null);
        var region=CalciteV1AdmissionView.Region.forOwner(2,world);
        var directory=new CalciteV1WorldView(List.of(new CalciteV1WorldView.Entry(0,world,"minecraft:overworld"),
                new CalciteV1WorldView.Entry(1,from,"minecraft:the_nether")),Map.of(),null);
        var blocks=new CalciteV1WorldBlocks(id->null,()->directory);
        try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(permissions,data,
                new CalciteV1GlobalTaskService(16),null,null,blocks,null,null,null,delivery))){
            check(host.loadTrusted("particles",1,1,ChicoryEndpoint.module("particles",wasm),0).status()==0);
            host.start(0);
            host.changedWorld(region,view,p.identity().handle(),from,world,0);
            check(packets.size()==1&&broadcasts.size()==1);
            var update=PlayParticlePackets.decode(packets.getFirst());
            var particle=new PlayParticlePackets.Particle(PlayParticlePackets.Type.FLAME,PlayParticlePackets.Simple.INSTANCE);
            var expected=new PlayParticlePackets.Update(particle,false,false,1024.75,-11.25,8.125,-0.25f,0.5f,1.5f,
                    0.75f,0.75f,0.75f,0,PlayParticlePackets.Randomization.DEFAULT);
            check(update.equals(expected)&&Arrays.equals(expected.encode(),packets.getFirst())&&Arrays.equals(packets.getFirst(),broadcasts.getFirst()));
            host.changedWorld(region,view,p.identity().handle(),from,world,1); // guest rejects its second call
            check(packets.size()==1&&broadcasts.size()==1);
            host.changedWorld(region,view,p.identity().handle(),from,world,2);
            check(packets.size()==2&&broadcasts.size()==2&&Arrays.equals(packets.getFirst(),packets.getLast()));
        }finally{try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
        System.out.println("Chicory player particles: directed and world packets, rollback, foreign recipients and invalid options passed");
    }
}
