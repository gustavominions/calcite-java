package calcite.runtime;

import calcite.game.*;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.DataInputStream;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual fireball and zero-damage snowball collisions dispatch #25 with the current shooter. */
public final class ChicoryResidentProjectileDamageFixture {
    private static final UUID FIRE_VICTIM=new UUID(36,1),SHOOTER=new UUID(36,2),SNOW_VICTIM=new UUID(36,3),
            FIREBALL=new UUID(36,4),SNOWBALL=new UUID(36,5),PLAYER=new UUID(36,6);
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void check(boolean yes){if(!yes)throw new AssertionError();}
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos c){return c.equals(CHUNK);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag mob(UUID id,String type,double x,double z,float health){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+type),"UUID",LiveItemEntities.uuidTag(id),
                "Pos",vec(x,65,z),"Health",new FloatTag(health),"NoAI",new ByteTag((byte)1),
                "OnGround",new ByteTag((byte)1),"Fire",new ShortTag((short)0)));
    }
    private static CompoundTag projectile(UUID id,UUID owner,boolean fire,double z){
        var fields=new HashMap<String,NbtCodec.Tag>();
        fields.put("id",new StringTag(fire?"minecraft:small_fireball":"minecraft:snowball"));
        fields.put("UUID",LiveItemEntities.uuidTag(id));fields.put("Owner",LiveItemEntities.uuidTag(owner));
        fields.put("Pos",vec(3,65.5,z));fields.put("Motion",vec(7,0,0));fields.put("LeftOwner",new ByteTag((byte)1));
        if(fire)fields.put("acceleration_power",new DoubleTag(0));
        else{
            fields.put("NoGravity",new ByteTag((byte)1));
            fields.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:snowball"),"count",new IntTag(1))));
        }
        return new CompoundTag(fields);
    }

    public static void run()throws Exception{
        var root=Files.createTempDirectory("wasm-projectile-damage-");
        try{
            var store=new ItemEntityAnvil(root.resolve("entities"));var seq=new AtomicInteger();
            store.initializeIfAbsent(CHUNK,List.of(mob(FIRE_VICTIM,"pig",8,8,10),mob(SHOOTER,"zombie",4,2,20),
                    mob(SNOW_VICTIM,"pig",8,12,10),projectile(FIREBALL,SHOOTER,true,8),projectile(SNOWBALL,PLAYER,false,12)),0,()->{});
            var items=new LiveItemEntities(new World(),store,seq::incrementAndGet,UUID::randomUUID);items.activate(CHUNK);
            var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/projectile-damage.hex")).replaceAll("\\s",""));
            var runtime=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("editor",17,1,ChicoryEndpoint.module("editor",wasm)),
                    new CalciteV1CohortRuntime.Module("observer",49,1,ChicoryEndpoint.module("observer",wasm))),
                    root.resolve("plugin"),(tick,players)->true,name->null);
            String path=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
            var registry=path==null?null:PinnedVanillaRegistrySnapshot.load(Path.of(path));
            int fire=registry==null?81:registry.networkId("minecraft:damage_type","minecraft:fireball").orElseThrow();
            int thrown=registry==null?82:registry.networkId("minecraft:damage_type","minecraft:thrown").orElseThrow();
            runtime.bindPluginDamageTypes(name->switch(name){case "minecraft:fireball"->fire;case "minecraft:thrown"->thrown;default->-1;});
            var world=new PreparedCohortService.TicketedWorld(){
                public TicketedStockLevel level(){throw new AssertionError("no terrain query");}
                public Optional<LiveItemEntities> liveItems(String name){return name.equals("minecraft:overworld")?Optional.of(items):Optional.empty();}
                public void tick(){}public void close(){}
            };
            var feet=new Vec3(4,65,15);
            var motion=new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(feet,ZERO,true,false,false,false,null,false),
                    new AuthoritativeMovement.Angles(0,0),new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,
                    AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                    feet,feet,ZERO,0,0,0,false,0,true,false);
            var player=new PreparedCohortService.Player(PLAYER,"thrower",100,"minecraft:overworld",motion,0,20,5,0,20);
            try{
                runtime.worldOpened(world);runtime.beforeTick(1);runtime.continuePlaying(1,List.of(player));
                items.followSnowballs(PLAYER,100,motion);
                items.tick(List.of(CHUNK),1,2);
                check(items.mobTarget(1).orElseThrow().health()==10);
                check(items.mobTarget(3).orElseThrow().health()==8);
                check(items.entityState(3).orElseThrow().velocity().x()==.125);
                check(items.blazeFireballViews().isEmpty()&&items.snowballViews().isEmpty());
                check(items.pluginEntityNbt(4,FIREBALL)==null&&items.pluginEntityNbt(5,SNOWBALL)==null);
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
                check(frames.get("f").equals(new CompoundTag(Map.of("entity",new LongTag(0x0200000180000001L),
                        "source",new LongTag(CalciteV1.Handle.make(6,fire,17).raw()),"attacker",new LongTag(0x0200000180000002L),
                        "amount",new FloatTag(5),"knockback",new DoubleTag(.4F)))));
                boolean edit=plugin.equals("observer");
                check(frames.get("s").equals(new CompoundTag(Map.of("entity",new LongTag(0x0200000180000003L),
                        "source",new LongTag(CalciteV1.Handle.make(6,thrown,17).raw()),"attacker",new LongTag(0x0200000100000001L),
                        "amount",new FloatTag(edit?2:0),"knockback",new DoubleTag(edit?.125:.4F)))));
            }
            items.flush(1,()->{});
            var saved=store.read(CHUNK).entities().stream().filter(e->FIRE_VICTIM.equals(EntityUuids.read(e.children().get("UUID")))).findFirst().orElseThrow();
            check(saved.children().get("Health").equals(new FloatTag(10))&&saved.children().get("Fire").equals(new ShortTag((short)0)));
            check(EntityUuids.read(saved.children().get("last_hurt_by_player"))==null);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory projectile damage: real resident-owned fireball veto without ignition and player snowball zero-to-positive edit");
    }
}
