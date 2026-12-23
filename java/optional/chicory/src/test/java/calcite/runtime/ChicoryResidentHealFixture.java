package calcite.runtime;

import calcite.game.*;
import calcite.game.MobEffects.Kind;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.DataInputStream;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Real stock regeneration and instant-heal triggers reach a REGION Wasm callback. */
public final class ChicoryResidentHealFixture {
    private static final UUID ID=new UUID(33,1);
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

    public static void run()throws Exception {
        var root=Files.createTempDirectory("wasm-resident-heal-");
        try{
            var store=new ItemEntityAnvil(root.resolve("entities"));var seq=new AtomicInteger();
            var row=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"UUID",LiveItemEntities.uuidTag(ID),
                    "Pos",new ListTag(6,List.of(new DoubleTag(8.5),new DoubleTag(65),new DoubleTag(8.5))),
                    "NoAI",new ByteTag((byte)1),"Health",new FloatTag(5),
                    "active_effects",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:regeneration"),
                    "amplifier",new IntTag(31),"duration",new IntTag(6)))))));
            store.initializeIfAbsent(CHUNK,List.of(row),0,()->{});
            var items=new LiveItemEntities(new World(),store,seq::incrementAndGet,UUID::randomUUID);items.activate(CHUNK);
            var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/entity-heal.hex")).replaceAll("\\s",""));
            var modules=List.of(new CalciteV1CohortRuntime.Module("editor",17,1,ChicoryEndpoint.module("editor",wasm)),
                    new CalciteV1CohortRuntime.Module("rollback",1,1,ChicoryEndpoint.module("rollback",wasm)),
                    new CalciteV1CohortRuntime.Module("observer",49,1,ChicoryEndpoint.module("observer",wasm)));
            var runtime=new CalciteV1CohortRuntime(modules,root.resolve("plugin"),(tick,players)->true,name->null);
            var world=new PreparedCohortService.TicketedWorld(){
                public TicketedStockLevel level(){throw new AssertionError("no terrain query");}
                public Optional<LiveItemEntities> liveItems(String name){return name.equals("minecraft:overworld")?Optional.of(items):Optional.empty();}
                public void tick(){}public void close(){}
            };
            try{
                runtime.worldOpened(world);
                int tick=0;
                for(float expected:new float[]{5,7,9,10,10,10}){
                    runtime.beforeTick(++tick);items.tick(List.of(CHUNK),tick,2);
                    check(items.mobTarget(1).orElseThrow().health()==expected);runtime.continuePlaying(tick,List.of());
                }
                var target=items.mobTarget(1).orElseThrow();
                Objects.requireNonNull(items.prepareMobStrike(target,3,new Vec3(7.5,65,8.5))).run();
                check(items.mobTarget(1).orElseThrow().health()==7);
                runtime.beforeTick(++tick);items.mobEffectPulse(1,Kind.INSTANT_HEALTH,0);
                check(items.mobTarget(1).orElseThrow().health()==9);runtime.continuePlaying(tick,List.of());
            }finally{runtime.stopped();}
            for(var plugin:List.of("editor","observer")){
                var fields=new HashMap<String,NbtCodec.Tag>();
                try(var in=new DataInputStream(Files.newInputStream(root.resolve("plugin").resolve(plugin).resolve("records-v1.bin")))){
                    check(in.readInt()==0x434a5031&&in.readInt()==2);
                    for(int i=0;i<2;i++){
                        check(in.readUnsignedByte()==0);in.readUTF();var key=in.readUTF();
                        fields.put(key,NbtCodec.readNetwork(in.readNBytes(in.readInt())));
                    }
                    check(in.read()==-1);
                }
                check(fields.get("seen").equals(new CompoundTag(Map.of("n",new ByteTag((byte)5)))));
                check(fields.get("frame").equals(new CompoundTag(Map.of("entity",new LongTag(0x0200000180000001L),
                        "amount",new FloatTag(2),"reason",new StringTag("magic")))));
            }
            // Detachment: the ordinary stock instant effect applies with no retired plugin.
            items.mobEffectPulse(1,Kind.INSTANT_HEALTH,0);check(items.mobTarget(1).orElseThrow().health()==10);
            items.flush(1,()->{});
            check(store.read(CHUNK).entities().getFirst().children().get("Health").equals(new FloatTag(10)));
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory entity heal: real regeneration veto/edit/cap, invalid fields, priority rollback, observer denial, magic and detach");
    }
}
