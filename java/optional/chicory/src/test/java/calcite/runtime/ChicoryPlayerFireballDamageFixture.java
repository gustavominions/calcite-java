package calcite.runtime;

import calcite.game.*;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.DataInputStream;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual resident-owned projectiles hit a player, preserving the native fire and hurt ordering. */
public final class ChicoryPlayerFireballDamageFixture {
    private static final UUID PLAYER=new UUID(39,10),SHOOTER=new UUID(39,1);
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void check(boolean yes){if(!yes)throw new AssertionError();}
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World,MovementCollisionWorld.Geometry{
        public boolean available(ChunkPos c){return c.equals(CHUNK);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
        public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot s,Aabb b,MovementCollisionWorld.Query q){return List.of();}
        public boolean isAir(AuthoritativeMovement.Snapshot s,calcite.game.BlockPos p){return true;}
    }
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag projectile(int id,double x,double z,double vx,double vz){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:small_fireball"),"UUID",LiveItemEntities.uuidTag(new UUID(39,id)),
                "Owner",LiveItemEntities.uuidTag(SHOOTER),"Pos",vec(x,65.5,z),"Motion",vec(vx,0,vz),
                "LeftOwner",new ByteTag((byte)1),"acceleration_power",new DoubleTag(0)));
    }
    private static short fire(StockPlayVitals vitals){return ((ShortTag)vitals.snapshot().children().get("Fire")).value();}
    private static PlayCombatPackets.Damage readDamage(List<byte[]> packets)throws Exception{
        PlayCombatPackets.Damage damage=null;
        for(var packet:packets)try{
            if(PlayCombatPackets.decode(packet) instanceof PlayCombatPackets.Damage next){check(damage==null);damage=next;}
        }catch(java.io.IOException unrelated){}
        return Objects.requireNonNull(damage);
    }
    public static void run()throws Exception{
        String path=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(path==null){System.out.println("Chicory player fireball requires CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(path));
        int kind=registry.networkId("minecraft:damage_type","minecraft:fireball").orElseThrow();
        var root=Files.createTempDirectory("wasm-player-fireball-");
        try{
            var store=new ItemEntityAnvil(root.resolve("entities"));var seq=new AtomicInteger();
            var zombie=new CompoundTag(Map.of("id",new StringTag("minecraft:zombie"),"UUID",LiveItemEntities.uuidTag(SHOOTER),
                    "Pos",vec(4,65,2),"Health",new FloatTag(20),"NoAI",new ByteTag((byte)1)));
            // Four different arrival ticks, including an oblique trajectory which cannot be inferred from the hit face.
            store.initializeIfAbsent(CHUNK,List.of(zombie,projectile(2,3,8,7,0),projectile(3,0,5.66,4.3,1.29),
                    projectile(4,0,8,3,0),projectile(5,0,8,2.3,0)),0,()->{});
            var terrain=new Terrain();var items=new LiveItemEntities(terrain,store,seq::incrementAndGet,UUID::randomUUID);items.activate(CHUNK);
            var motion=new AuthoritativeMovement(new MovementCollisionWorld(terrain),new Vec3(8,65,8),new AuthoritativeMovement.Angles(0,0));
            motion.markLoaded();
            var empty=new CompoundTag(Map.of());var inventory=new StockPlayInventoryOwner(empty,0,()->true);inventory.ingress().attach();
            var helmet=new Stack(StockItemData.id("minecraft:iron_helmet"),1,List.of(new Change(Component.ENCHANTMENTS,
                    new EnchantmentValue(StockEnchantmentRegistry.builtin().index("minecraft:fire_protection"),2))));
            inventory.inventory().setSlot(103,0,helmet);
            var vitals=new StockPlayVitals(new CompoundTag(Map.of("Fire",new ShortTag((short)7),"TicksFrozen",new IntTag(20))));
            var engine=new LiveMobDamage();engine.bindPlayer(PLAYER);
            check(engine.tick(items,motion,vitals,inventory,registry,100,2,true,packet->{}).isEmpty());
            var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-fireball-damage.hex")).replaceAll("\\s",""));
            var runtime=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("editor",17,1,ChicoryEndpoint.module("editor",wasm)),
                    new CalciteV1CohortRuntime.Module("observer",49,1,ChicoryEndpoint.module("observer",wasm))),
                    root.resolve("plugin"),(tick,players)->true,name->null);
            // A fireball-only registry binding is sufficient to install the owner listener.
            runtime.bindPluginDamageTypes(name->name.equals("minecraft:fireball")?kind:-1);
            runtime.bindPluginPlayers(new PreparedCohortService.PluginPlayers(){
                public Optional<CompoundTag> playerNbt(UUID id,int entity,String dimension)throws java.io.IOException{
                    check(PLAYER.equals(id)&&entity==100&&dimension.equals("minecraft:overworld"));
                    check(fire(vitals)==100&&vitals.status().frozen()==0&&vitals.health()==20);
                    return Optional.of(StockPlayerSlots.write(vitals.snapshot(),PreparedWorldPlay.pluginReadInventory(inventory),inventory.selected()));
                }
                public Optional<List<Optional<Stack>>> inventory(UUID id){throw new AssertionError();}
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
            var tracked=new ArrayList<byte[]>();
            try{
                runtime.worldOpened(world);runtime.beforeTick(1);runtime.continuePlaying(1,List.of(player));
                items.followSnowballs(PLAYER,100,motion.snapshot());
                items.tick(List.of(CHUNK),1,2);
                check(items.mobAttacks().size()==1&&items.blazeFireballViews().size()==3);
                check(engine.tick(items,motion,vitals,inventory,registry,100,2,true,tracked::add).isEmpty());
                check(vitals.health()==20&&fire(vitals)==7&&vitals.status().frozen()==0&&tracked.isEmpty());
                check(inventory.inventory().slot(103,0).equals(helmet)&&motion.snapshot().physics().velocity().equals(ZERO));

                items.followSnowballs(PLAYER,100,motion.snapshot());items.tick(List.of(CHUNK),2,2);
                check(items.mobAttacks().size()==2&&items.blazeFireballViews().size()==2);
                var event=readDamage(engine.tick(items,motion,vitals,inventory,registry,100,2,true,tracked::add));
                check(event.damageType()==kind&&event.cause().orElseThrow()==1&&event.direct().orElseThrow()==3&&tracked.size()==1);
                float expected=20-CombatRules.afterProtection(CombatRules.afterArmor(2,2,0),4);
                check(vitals.health()==expected&&fire(vitals)==100);
                check(ScalarItemStacks.builtin().effective(inventory.inventory().slot(103,0),Component.DAMAGE).equals(new NumberValue(1)));
                var flight=items.mobAttacks().getLast().projectileMotion();
                var push=motion.snapshot().physics().velocity();
                double distance=Math.hypot(flight.x(),flight.z());
                check(Math.abs(push.x()-.25*flight.x()/distance)<1e-12&&Math.abs(push.z()-.25*flight.z()/distance)<1e-12);

                vitals.restoreFire(33);items.followSnowballs(PLAYER,100,motion.snapshot());items.tick(List.of(CHUNK),3,2);
                check(items.mobAttacks().size()==3&&items.blazeFireballViews().size()==1);
                check(engine.tick(items,motion,vitals,inventory,registry,100,2,true,tracked::add).isEmpty());
                check(vitals.health()==expected&&fire(vitals)==33&&tracked.size()==1);

                for(int i=0;i<20;i++)vitals.tick(2,false);
                var resistance=new MobEffects.Active(MobEffects.Kind.FIRE_RESISTANCE,new MobEffects.Details(100,0),List.of());
                vitals.effects().chain().add(resistance,null,vitals.effects());
                check(vitals.mobDamageOffer(5,LiveCombatEnchantments.Source.MOB_MELEE)!=null);
                check(vitals.mobDamageOffer(5,LiveCombatEnchantments.Source.FIREBALL)==null);
                items.followSnowballs(PLAYER,100,motion.snapshot());items.tick(List.of(CHUNK),4,2);
                check(items.mobAttacks().size()==4&&items.blazeFireballViews().isEmpty());
                check(engine.tick(items,motion,vitals,inventory,registry,100,2,true,tracked::add).isEmpty());
                check(vitals.health()==expected&&fire(vitals)==33&&tracked.size()==1);
            }finally{runtime.stopped();}
            for(var plugin:List.of("editor","observer")){
                var frames=new HashMap<String,CompoundTag>();
                try(var in=new DataInputStream(Files.newInputStream(root.resolve("plugin").resolve(plugin).resolve("records-v1.bin")))){
                    check(in.readInt()==0x434a5031&&in.readInt()==2);
                    for(int i=0;i<2;i++){
                        check(in.readUnsignedByte()==0);in.readUTF();var key=in.readUTF();
                        frames.put(key,(CompoundTag)NbtCodec.readNetwork(in.readNBytes(in.readInt())));
                    }
                    check(in.read()==-1);
                }
                for(var key:List.of("a","b")){
                    boolean edited=plugin.equals("observer")&&key.equals("b");
                    check(frames.get(key).equals(new CompoundTag(Map.of("entity",new LongTag(0x0200000100000001L),
                            "source",new LongTag(CalciteV1.Handle.make(6,kind,17).raw()),"attacker",new LongTag(0x0200000180000001L),
                            "amount",new FloatTag(edited?2:5),"knockback",new DoubleTag(edited?.25:.4F)))));
                }
            }
            items.flush(4,()->{});
            check(store.read(CHUNK).entities().stream().noneMatch(row->new StringTag("minecraft:small_fireball").equals(row.children().get("id"))));
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory player fireball: four real collisions, pre-hit ignition loan, veto restore, armor/fire protection, trajectory push, cooldown and resistance");
    }
}
