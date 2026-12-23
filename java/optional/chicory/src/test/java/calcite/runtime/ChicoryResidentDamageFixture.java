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

/** Actual resident melee, prior damage/cooldown and the plugin's accepted pre-armor increment. */
public final class ChicoryResidentDamageFixture {
    private static final UUID ID=new UUID(35,1),ATTACKER=new UUID(35,2);
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0),AT=new Vec3(8.5,65,8.5),FROM=new Vec3(7.5,65,8.5);
    private static void check(boolean yes){if(!yes)throw new AssertionError();}
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos c){return c.equals(CHUNK);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static Runnable strike(LiveItemEntities items,float amount)throws Exception{
        return items.prepareMobStrike(items.mobTarget(1).orElseThrow(),amount,FROM,ATTACKER);
    }
    private static void health(LiveItemEntities items,float expected){check(items.mobTarget(1).orElseThrow().health()==expected);}
    private static int damageId()throws Exception{
        String path=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        // The unit owner may publish an arbitrary ID. When the actual pinned export is available,
        // exercise its real numeric damage type index instead.
        return path==null?93:PinnedVanillaRegistrySnapshot.load(Path.of(path)).networkId("minecraft:damage_type","minecraft:player_attack").orElseThrow();
    }
    public static void run()throws Exception {
        var root=Files.createTempDirectory("wasm-resident-damage-");
        try{
            var store=new ItemEntityAnvil(root.resolve("entities"));var seq=new AtomicInteger();
            var row=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"UUID",LiveItemEntities.uuidTag(ID),
                    "Pos",new ListTag(6,List.of(new DoubleTag(AT.x()),new DoubleTag(AT.y()),new DoubleTag(AT.z()))),
                    "NoAI",new ByteTag((byte)1),"Health",new FloatTag(10),"OnGround",new ByteTag((byte)1)));
            store.initializeIfAbsent(CHUNK,List.of(row),0,()->{});
            var items=new LiveItemEntities(new World(),store,seq::incrementAndGet,UUID::randomUUID);items.activate(CHUNK);
            var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/entity-damage.hex")).replaceAll("\\s",""));
            var runtime=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("editor",17,1,ChicoryEndpoint.module("editor",wasm)),
                    new CalciteV1CohortRuntime.Module("observer",49,1,ChicoryEndpoint.module("observer",wasm))),
                    root.resolve("plugin"),(tick,players)->true,name->null);
            var world=new PreparedCohortService.TicketedWorld(){
                public TicketedStockLevel level(){throw new AssertionError("no terrain query");}
                public Optional<LiveItemEntities> liveItems(String name){return name.equals("minecraft:overworld")?Optional.of(items):Optional.empty();}
                public void tick(){}public void close(){}
            };
            int damageId=damageId();runtime.bindPluginDamageTypes(name->{check(name.equals("minecraft:player_attack"));return damageId;});
            var movement=new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(FROM,ZERO,true,false,false,false,null,false),
                    new AuthoritativeMovement.Angles(0,0),new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,
                    AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                    FROM,FROM,ZERO,0,0,0,false,0,true,false);
            var player=new PreparedCohortService.Player(ATTACKER,"attacker",100,"minecraft:overworld",movement,0,20,5,0,20);
            try{
                runtime.worldOpened(world);runtime.beforeTick(1);runtime.continuePlaying(1,List.of(player));
                check(strike(items,3)==null);health(items,10);
                check(items.entityState(1).orElseThrow().velocity().equals(ZERO));
                Objects.requireNonNull(strike(items,3)).run();health(items,9);
                check(items.entityState(1).orElseThrow().velocity().x()==.25);
                check(strike(items,2)==null); // original incoming 3, not edited 1
                Objects.requireNonNull(strike(items,5)).run();health(items,8.5F);
                check(items.entityState(1).orElseThrow().velocity().x()==.625);
                check(strike(items,4)==null); // original incoming 5, not accepted increment .5
            }finally{runtime.stopped();}
            for(var plugin:List.of("editor","observer")){
                var fields=new HashMap<String,CompoundTag>();
                try(var in=new DataInputStream(Files.newInputStream(root.resolve("plugin").resolve(plugin).resolve("records-v1.bin")))){
                    check(in.readInt()==0x434a5031&&in.readInt()==3);
                    for(int i=0;i<3;i++){
                        check(in.readUnsignedByte()==0);in.readUTF();var key=in.readUTF();
                        fields.put(key,(CompoundTag)NbtCodec.readNetwork(in.readNBytes(in.readInt())));
                    }
                    check(in.read()==-1);
                }
                boolean edit=plugin.equals("observer");
                for(int i=0;i<3;i++){
                    float amount=i==0?3:i==1?(edit?1:3):(edit?.5F:2);
                    double push=i==0?.4F:i==1?(edit?.25:.4F):(edit?.5:0.0);
                    var expected=new CompoundTag(Map.of("entity",new LongTag(0x0200000180000001L),
                            "source",new LongTag(CalciteV1.Handle.make(6,damageId,17).raw()),
                            "attacker",new LongTag(0x0200000100000001L),
                            "amount",new FloatTag(amount),"knockback",new DoubleTag(push)));
                    check(fields.get(Character.toString('a'+i)).equals(expected));
                }
            }
            Objects.requireNonNull(strike(items,7)).run();health(items,6.5F);
            items.flush(1,()->{});
            check(store.read(CHUNK).entities().getFirst().children().get("Health").equals(new FloatTag(6.5F)));
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory entity damage: real stock resident veto, pre-armor increment/knockback edits, original cooldown, observer, effective damage ID and detach");
    }
}
