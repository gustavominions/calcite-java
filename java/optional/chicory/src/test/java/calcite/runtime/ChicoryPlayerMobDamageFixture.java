package calcite.runtime;

import calcite.game.*;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.DataInputStream;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual zombie turns feed a stock player damage owner; Wasm sees its live, pre-hit facts. */
public final class ChicoryPlayerMobDamageFixture {
    private static final UUID PLAYER=new UUID(37,10);
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void check(boolean yes){if(!yes)throw new AssertionError();}
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World,MovementCollisionWorld.Geometry{
        public boolean available(ChunkPos c){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
        public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot s,Aabb b,MovementCollisionWorld.Query q){return List.of();}
        public boolean isAir(AuthoritativeMovement.Snapshot s,calcite.game.BlockPos p){return true;}
    }
    private static CompoundTag zombie(int id,double damage){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:zombie"),"UUID",LiveItemEntities.uuidTag(new UUID(37,id)),
                "Pos",new ListTag(6,List.of(new DoubleTag(.5),new DoubleTag(64),new DoubleTag(.5))),
                "Health",new FloatTag(20),"attributes",new ListTag(10,List.of(new CompoundTag(Map.of(
                        "id",new StringTag("minecraft:attack_damage"),"base",new DoubleTag(damage)))))));
    }
    public static void run()throws Exception {
        var empty=new CompoundTag(Map.of());
        var worn=new StockPlayInventoryOwner(empty,0,()->true);
        var helmet=new Stack(StockItemData.id("minecraft:iron_helmet"),1,List.of());
        worn.inventory().setSlot(103,0,helmet);
        var guarded=new StockPlayVitals(empty);
        var offered=guarded.mobMeleeOffer(12);
        check(guarded.editedMobMelee(offered,0,worn,true).accepted()&&guarded.health()==20);
        check(worn.inventory().slot(103,0).equals(helmet)&&guarded.mobMeleeOffer(11)==null);
        var next=guarded.mobMeleeOffer(13);
        check(next.portion()==1&&guarded.editedMobMelee(next,1,worn,true).accepted());
        var item=worn.inventory().slot(103,0);
        check(ScalarItemStacks.builtin().effective(item,ScalarItemStacks.Component.DAMAGE).equals(new ScalarItemStacks.NumberValue(1)));
        check(guarded.health()==20-CombatRules.afterArmor(1,2,0));
        String path=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(path==null){System.out.println("Chicory player mob damage requires CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(path));
        int kind=registry.networkId("minecraft:damage_type","minecraft:mob_attack").orElseThrow();
        var root=Files.createTempDirectory("wasm-player-mob-damage");
        try{
            var store=new ItemEntityAnvil(root.resolve("entities"));var seq=new AtomicInteger();
            store.initializeIfAbsent(CHUNK,List.of(zombie(1,3),zombie(2,3),zombie(3,2),zombie(4,5),zombie(5,4)),0,()->{});
            var terrain=new Terrain();var items=new LiveItemEntities(terrain,store,seq::incrementAndGet,UUID::randomUUID);items.activate(CHUNK);
            var motion=new AuthoritativeMovement(new MovementCollisionWorld(terrain),new Vec3(1.7,64,.5),new AuthoritativeMovement.Angles(0,0));
            motion.markLoaded();
            var inventory=new StockPlayInventoryOwner(empty,0,()->true);inventory.ingress().attach();
            var vitals=new StockPlayVitals(empty);
            var engine=new LiveMobDamage();engine.bindPlayer(PLAYER);
            check(engine.tick(items,motion,vitals,inventory,registry,100,2,true,packet->{}).isEmpty());
            var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-mob-damage.hex")).replaceAll("\\s",""));
            var runtime=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("editor",17,1,ChicoryEndpoint.module("editor",wasm)),
                    new CalciteV1CohortRuntime.Module("observer",49,1,ChicoryEndpoint.module("observer",wasm))),
                    root.resolve("plugin"),(tick,players)->true,name->null);
            runtime.bindPluginDamageTypes(name->registry.networkId("minecraft:damage_type",name).orElse(-1));
            runtime.bindPluginPlayers(new PreparedCohortService.PluginPlayers(){
                public Optional<CompoundTag> playerNbt(UUID id,int entity,String dimension)throws java.io.IOException{
                    check(PLAYER.equals(id)&&entity==100&&dimension.equals("minecraft:overworld"));
                    return Optional.of(StockPlayerSlots.write(vitals.snapshot(),PreparedWorldPlay.pluginReadInventory(inventory),inventory.selected()));
                }
                public Optional<List<Optional<Stack>>> inventory(UUID id){throw new AssertionError("unrequested inventory");}
                public Optional<PlayJoinPackets.Abilities> abilities(UUID id){throw new AssertionError();}
                public boolean abilities(UUID id,PlayJoinPackets.Abilities a){throw new AssertionError();}
                public boolean mode(UUID id,PlayJoinPackets.GameMode m){throw new AssertionError();}
            });
            var world=new PreparedCohortService.TicketedWorld(){
                public TicketedStockLevel level(){throw new AssertionError("no terrain query");}
                public Optional<LiveItemEntities> liveItems(String name){return name.equals("minecraft:overworld")?Optional.of(items):Optional.empty();}
                public void tick(){}public void close(){}
            };
            var player=new PreparedCohortService.Player(PLAYER,"victim",100,"minecraft:overworld",motion.snapshot(),0,20,5,0,20);
            try{
                runtime.worldOpened(world);runtime.beforeTick(1);runtime.continuePlaying(1,List.of(player));
                items.followSnowballs(PLAYER,100,motion.snapshot());items.tick(List.of(CHUNK),1,2);
                check(items.mobAttacks().stream().map(LiveResidentMobs.Attack::damage).toList().equals(List.of(3F,3F,2F,5F,4F)));
                var tracked=new ArrayList<byte[]>();var packets=engine.tick(items,motion,vitals,inventory,registry,100,2,true,tracked::add);
                check(vitals.health()==18.5F&&Math.abs(motion.snapshot().physics().velocity().x()-.625)<1e-12);
                var damage=new ArrayList<PlayCombatPackets.Damage>();
                for(var packet:packets)try{if(PlayCombatPackets.decode(packet) instanceof PlayCombatPackets.Damage dealt)damage.add(dealt);}
                catch(java.io.IOException unrelated){}
                check(damage.size()==2&&damage.get(0).cause().orElseThrow()==2&&damage.get(1).cause().orElseThrow()==4&&tracked.size()==1);
                check(vitals.snapshot().children().get("HurtTime").equals(new ShortTag((short)10)));
            }finally{runtime.stopped();}
            for(var plugin:List.of("editor","observer")){
                var frames=new HashMap<String,CompoundTag>();
                try(var in=new DataInputStream(Files.newInputStream(root.resolve("plugin").resolve(plugin).resolve("records-v1.bin")))){
                    check(in.readInt()==0x434a5031&&in.readInt()==3);
                    for(int n=0;n<3;n++){
                        check(in.readUnsignedByte()==0);in.readUTF();var key=in.readUTF();
                        frames.put(key,(CompoundTag)NbtCodec.readNetwork(in.readNBytes(in.readInt())));
                    }
                    check(in.read()==-1);
                }
                boolean edit=plugin.equals("observer");int[] attackers={1,2,4};
                for(int i=0;i<3;i++){
                    float amount=i==0?3:i==1?(edit?1:3):(edit?.5F:2);
                    double push=i==0?.4F:i==1?(edit?.25:.4F):(edit?.5:0.0);
                    check(frames.get(Character.toString('a'+i)).equals(new CompoundTag(Map.of(
                            "entity",new LongTag(0x0200000100000001L),"source",new LongTag(CalciteV1.Handle.make(6,kind,17).raw()),
                            "attacker",new LongTag(CalciteV1.Handle.make(2,0x80000000L|attackers[i],1).raw()),
                            "amount",new FloatTag(amount),"knockback",new DoubleTag(push)))));
                }
            }
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory player mob damage: actual five zombie attacks, veto, current player NBT, edited cooldown increment, observer and real damage packets");
    }
}
