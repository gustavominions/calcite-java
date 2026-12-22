package calcite.runtime;

import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

/** Real Wasm imports, stock vitals, health packets and a reopened player save. */
public final class ChicoryPlayerFoodFixture {
    private static final UUID ID=new UUID(18,1);
    private static final long WORLD=CalciteV1.Handle.make(3,0,1).raw();
    private static void check(boolean value){if(!value)throw new AssertionError();}
    private static CalciteV1PlayerView.Player player(int slot,long region,int food,float saturation){
        var id=new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,slot,1).raw(),"p"+slot,slot==1?ID:new UUID(18,slot));
        return new CalciteV1PlayerView.Player(id,WORLD,0,64,0,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),
                0,region,0,0,"",false,food,saturation,0);
    }

    public static void run()throws Exception {
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-food.hex")).replaceAll("\\s",""));
        var root=Files.createTempDirectory("wasm-player-food");
        try {
            for(boolean grant:List.of(false,true)) {
                var vitals=new StockPlayVitals(new CompoundTag(Map.of("foodExhaustionLevel",new FloatTag(1.75f),
                        "foodTickTimer",new IntTag(37))));
                var health=new ArrayList<byte[]>();var acks=new ArrayList<byte[]>();
                var owner=new PreparedCohortService.PluginFoodPlayers(){
                    public Optional<PlayJoinPackets.Abilities> abilities(UUID p){throw new AssertionError();}
                    public Optional<List<Optional<ScalarItemStacks.Stack>>> inventory(UUID p){throw new AssertionError();}
                    public boolean mode(UUID p,PlayJoinPackets.GameMode mode){throw new AssertionError();}
                    public boolean abilities(UUID p,PlayJoinPackets.Abilities value){throw new AssertionError();}
                    public void food(UUID p,int food,float saturation){
                        check(p.equals(ID));vitals.setPluginFood(food,saturation).ifPresent(health::add);
                    }
                };
                var messages=new CalciteV1PlayerMessages(()->(p,b)->{check(p.equals(ID));acks.add(b);return true;},
                        new CalciteV1PlayerControls(()->owner));
                var perms=new CalciteV1PermissionService(h->null,null);
                try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
                    public UUID player(long h){return null;}public String world(long h){return null;}
                });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(perms,data,
                        new CalciteV1GlobalTaskService(16),null,null,null,null,null,null,messages))) {
                    check(host.loadTrusted("food",grant?5:1,1,ChicoryEndpoint.module("food",wasm),0).status()==0);
                    host.start(0);
                    for(int i=0;i<3;i++) {
                        var p=player(1,3,vitals.status().food(),vitals.status().saturation());
                        var view=new CalciteV1PlayerView(List.of(p,player(2,4,8,3)),List.of(),null,List.of(),null,null);
                        host.changedWorld(CalciteV1AdmissionView.Region.forOwner(3,WORLD),view,p.identity().handle(),
                                CalciteV1.Handle.make(3,1,1).raw(),WORLD,i);
                        int applied=grant?(i==2?2:1):0;
                        check(health.size()==applied&&acks.size()==(grant?applied:i+1));
                        check(vitals.status().food()==20-applied);
                        if(applied>0){
                            var want=new PlayRespawnPackets.Health(20,20-applied,0.375f);
                            check(PlayRespawnPackets.readHealth(health.getLast()).equals(want));
                            check(vitals.status().pollHealth(false).isEmpty());
                        }
                    }
                    for(byte[] ack:acks)check(PlayChatPresentation.decodeSystem(ack).content().equals(new StringTag("ok")));
                }
                if(grant){
                    check(vitals.setPluginFood(18,0.375f).isEmpty());
                    var changed=vitals.setPluginFood(18,0.5f).orElseThrow();
                    check(PlayRespawnPackets.readHealth(changed).equals(new PlayRespawnPackets.Health(20,18,0.5f)));
                    check(vitals.status().pollHealth(false).isEmpty());
                    var saveRoot=root.resolve("players");
                    var base=new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION)));
                    new PlayerSaveFiles(saveRoot,Clock.systemUTC()).save(ID,StockPlayVitals.merge(base,vitals.snapshot()));
                    var loaded=new StockPlayVitals(new PlayerSaveFiles(saveRoot,Clock.systemUTC()).load(ID).orElseThrow().data());
                    check(loaded.status().food()==18&&loaded.status().saturation()==0.5f);
                    check(loaded.status().foodTimer()==37&&loaded.status().exhaustion()==1.75f);
                }
            }
        } finally {try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory player food: missing grant, scope, projected read, rollback, stock packets and save passed");
    }
}
