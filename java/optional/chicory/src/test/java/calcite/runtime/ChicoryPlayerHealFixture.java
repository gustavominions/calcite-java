package calcite.runtime;

import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

public final class ChicoryPlayerHealFixture {
    private static final UUID ID=new UUID(21,1);
    private static final long WORLD=CalciteV1.Handle.make(3,0,1).raw();
    private static void check(boolean value){if(!value)throw new AssertionError();}
    private static CalciteV1PlayerView.Player player(int slot,long region){
        var id=new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,slot,1).raw(),"p"+slot,slot==1?ID:new UUID(21,slot));
        return new CalciteV1PlayerView.Player(id,WORLD,0,64,0,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),
                0,region,0,0,"",false,20,5,0);
    }
    private static CompoundTag saved(float health,double cap){
        var attr=new CompoundTag(Map.of("id",new StringTag("max_health"),"base",new DoubleTag(cap)));
        return new CompoundTag(Map.of("Health",new FloatTag(health),"AbsorptionAmount",new FloatTag(2),
                "attributes",new ListTag(10,List.of(attr)),"DataVersion",new IntTag(PlayerSaveFiles.VERSION)));
    }
    public static void run()throws Exception{
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-heal.hex")).replaceAll("\\s",""));
        var root=Files.createTempDirectory("wasm-player-heal");
        try{
            for(boolean grant:List.of(false,true)){
                var original=saved(8,12);var vitals=new StockPlayVitals(original);
                var normal=new StockPlayVitals(null);check(normal.hasPluginHealthCap());
                var gear=new StockItemAttributes.Modifier(StockItemAttributes.typeId("minecraft:max_health"),"example:health",
                        2,StockItemAttributes.Operation.ADD_VALUE,StockItemAttributes.Slot.ANY,StockItemAttributes.Display.DEFAULT,null);
                var item=new ScalarItemStacks.Stack(1,1,List.of(new ScalarItemStacks.Change(ScalarItemStacks.Component.ATTRIBUTE_MODIFIERS,
                        new StockItemAttributes.Modifiers(List.of(gear)))));
                normal.bindEffects(1,packet->{},()->Map.of(calcite.game.PlayerInventory.Equipment.MAINHAND,item));
                check(!normal.hasPluginHealthCap());
                var modified=new CompoundTag(Map.of("id",new StringTag("minecraft:max_health"),"base",new DoubleTag(20),
                        "modifiers",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("example:hp"),
                        "amount",new DoubleTag(-4),"operation",new StringTag("add_value")))))));
                check(!new StockPlayVitals(new CompoundTag(Map.of("attributes",new ListTag(10,List.of(modified))))).hasPluginHealthCap());
                var unknown=new StockPlayVitals(saved(5,40));check(!unknown.hasPluginHealthCap());
                var acks=new ArrayList<byte[]>();vitals.status().pollHealth(true);
                var owner=new PreparedCohortService.PluginPlayers(){
                    public Optional<PlayJoinPackets.Abilities> abilities(UUID p){throw new AssertionError();}
                    public Optional<List<Optional<ScalarItemStacks.Stack>>> inventory(UUID p){throw new AssertionError();}
                    public boolean mode(UUID p,PlayJoinPackets.GameMode mode){throw new AssertionError();}
                    public boolean abilities(UUID p,PlayJoinPackets.Abilities value){throw new AssertionError();}
                    public Optional<PreparedCohortService.PluginHealing> healing(UUID p){
                        var v=p.equals(ID)?vitals:unknown;return v.hasPluginHealthCap()?Optional.of(v::pluginHeal):Optional.empty();
                    }
                };
                var messages=new CalciteV1PlayerMessages(()->(p,b)->{check(p.equals(ID));acks.add(b);return true;},
                        new CalciteV1PlayerControls(()->owner));
                try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
                    public UUID player(long h){return null;}public String world(long h){return null;}
                });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h->null,null),data,
                        new CalciteV1GlobalTaskService(16),null,null,null,null,null,null,messages))){
                    check(host.loadTrusted("heal",grant?5:1,1,ChicoryEndpoint.module("heal",wasm),0).status()==0);
                    host.start(0);var p=player(1,3);var view=new CalciteV1PlayerView(List.of(p,player(2,7),player(3,3)),List.of(),null,List.of(),null,null);
                    for(int i=0;i<4;i++){
                        host.changedWorld(CalciteV1AdmissionView.Region.forOwner(3,WORLD),view,p.identity().handle(),
                                CalciteV1.Handle.make(3,1,1).raw(),WORLD,i);
                        float wanted=grant?(i<=1?9.25f:12):8;
                        check(acks.size()==(grant&&i>0?i:i+1)&&vitals.health()==wanted&&vitals.status().absorption()==2);
                        var packet=vitals.tick(2,false);check(packet.isPresent()==(grant&&(i==0||i==2)));
                        if(packet.isPresent())check(PlayRespawnPackets.readHealth(packet.get()).equals(new PlayRespawnPackets.Health(wanted,20,5)));
                    }
                }
                if(grant){
                    var save=new PlayerSaveFiles(root.resolve("players"),Clock.systemUTC());
                    save.save(ID,StockPlayVitals.merge(original,vitals.snapshot()));
                    var reopen=new StockPlayVitals(save.load(ID).orElseThrow().data());check(reopen.health()==12&&reopen.hasPluginHealthCap());
                    var dead=new StockPlayVitals(saved(0,12));dead.pluginHeal(100);check(dead.health()==0);
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory player heal: world_write, region, effective stock cap, no resurrection, rollback, tick and save passed");
    }
}
