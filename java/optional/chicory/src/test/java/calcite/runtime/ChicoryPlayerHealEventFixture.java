package calcite.runtime;

import calcite.game.*;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.DataInputStream;
import java.nio.file.*;
import java.util.*;

/** Real stock player's effects, food, peaceful heals and the live pre-heal Wasm event. */
public final class ChicoryPlayerHealEventFixture {
    private static final UUID ID=new UUID(38,1);
    private static final Vec3 ZERO=new Vec3(0,0,0),AT=new Vec3(2.5,65,2.5);
    private static void check(boolean yes){if(!yes)throw new AssertionError();}
    private static PreparedCohortService.Player player(StockPlayVitals vitals,int selected){
        var profile=new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,AuthoritativeMovement.Abilities.SURVIVAL,
                AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER);
        var motion=new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(AT,ZERO,true,false,false,false,null,false),
                new AuthoritativeMovement.Angles(0,0),profile,AT,AT,ZERO,0,0,0,false,0,true,false);
        var status=vitals.status();
        return new PreparedCohortService.Player(ID,"healed",100,"minecraft:overworld",motion,status.experience().level(),
                status.food(),status.saturation(),selected,status.health());
    }
    private static void tick(CalciteV1CohortRuntime runtime,StockPlayVitals vitals,int tick,int difficulty)throws Exception{
        runtime.beforeTick(tick);vitals.tick(difficulty,true);
        runtime.continuePlaying(tick,List.of(player(vitals,0)));
    }
    public static void run()throws Exception{
        var root=Files.createTempDirectory("wasm-player-heal-event");
        try{
            var saved=new CompoundTag(Map.of("Health",new FloatTag(10),"foodLevel",new IntTag(17),
                    "foodSaturationLevel",new FloatTag(0),"active_effects",new ListTag(10,List.of(
                    new MobEffects.Active(MobEffects.Kind.REGENERATION,2,31).saved()))));
            var vitals=new StockPlayVitals(saved);
            var inventory=new StockPlayInventoryOwner(new CompoundTag(Map.of()),0,()->true);
            var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-heal-event.hex")).replaceAll("\\s",""));
            var runtime=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("editor",17,1,ChicoryEndpoint.module("editor",wasm)),
                    new CalciteV1CohortRuntime.Module("observer",49,1,ChicoryEndpoint.module("observer",wasm))),
                    root,(tick,players)->true);
            runtime.bindPluginPlayers(new PreparedCohortService.PluginPlayers(){
                public Optional<CompoundTag> playerNbt(UUID id,int entity,String dimension)throws java.io.IOException{
                    check(id.equals(ID)&&entity==100&&dimension.equals("minecraft:overworld"));
                    return Optional.of(StockPlayerSlots.write(vitals.snapshot(),PreparedWorldPlay.pluginReadInventory(inventory),inventory.selected()));
                }
                public Optional<List<Optional<Stack>>> inventory(UUID id){throw new AssertionError("eager inventory");}
                public Optional<PlayJoinPackets.Abilities> abilities(UUID id){throw new AssertionError();}
                public boolean abilities(UUID id,PlayJoinPackets.Abilities abilities){throw new AssertionError();}
                public boolean mode(UUID id,PlayJoinPackets.GameMode mode){throw new AssertionError();}
            });
            vitals.bindGameHeal(runtime::listensForPlayerHeal,(amount,reason)->{
                try{return runtime.playerHeal(player(vitals,inventory.selected()),amount,reason);}
                catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
            });
            try{
                runtime.beforeTick(0);runtime.continuePlaying(0,List.of(player(vitals,0)));
                tick(runtime,vitals,1,2);check(vitals.health()==10);
                tick(runtime,vitals,2,2);check(vitals.health()==12);
                vitals.effects().instant(new MobEffects.Active(MobEffects.Kind.INSTANT_HEALTH,1,0));check(vitals.health()==15);
                vitals.status().setFood(20,6);
                for(int i=3;i<=12;i++)tick(runtime,vitals,i,2);
                check(vitals.health()==17);
                vitals.status().setFood(17,0);
                for(int i=13;i<=20;i++)tick(runtime,vitals,i,0);
                check(vitals.health()==19);
                // API-originated healing and a full-health game heal do not recursively call handlers.
                vitals.pluginHeal(1);check(vitals.health()==20);
                vitals.effects().instant(new MobEffects.Active(MobEffects.Kind.INSTANT_HEALTH,1,0));check(vitals.health()==20);
            }finally{runtime.stopped();}
            for(var plugin:List.of("editor","observer")){
                var fields=new HashMap<String,CompoundTag>();
                try(var in=new DataInputStream(Files.newInputStream(root.resolve(plugin).resolve("records-v1.bin")))){
                    check(in.readInt()==0x434a5031&&in.readInt()==10);
                    for(int i=0;i<10;i++){
                        check(in.readUnsignedByte()==0);in.readUTF();var key=in.readUTF();
                        fields.put(key,(CompoundTag)NbtCodec.readNetwork(in.readNBytes(in.readInt())));
                    }
                    check(in.read()==-1);
                }
                boolean edit=plugin.equals("observer");
                var reasons=List.of("regen","regen","magic","eating","peaceful");
                float[] health={10,10,12,15,17};
                for(int i=0;i<5;i++){
                    float amount=i==0?1:i==2?(edit?3:4):(edit?2:1);
                    check(fields.get(Character.toString('a'+i)).equals(new CompoundTag(Map.of(
                            "entity",new LongTag(0x0200000100000001L),"amount",new FloatTag(amount),"reason",new StringTag(reasons.get(i))))));
                    check(fields.get(Character.toString('A'+i)).children().get("Health").equals(new FloatTag(health[i])));
                }
                // The source's food_step/peaceful_step update food/timer/exhaustion before asking.
                var eating=fields.get("D").children();
                check(eating.get("foodTickTimer").equals(new IntTag(0))&&eating.get("foodExhaustionLevel").equals(new FloatTag(6)));
                var peaceful=fields.get("E").children();
                check(peaceful.get("foodLevel").equals(new IntTag(18))&&peaceful.get("foodSaturationLevel").equals(new FloatTag(1)));
            }
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory player heal event: regen, magic, eating, peaceful and live pre-heal food fields; API/full-health nonrecursion");
    }
}
