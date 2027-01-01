package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual saved constructor/tick, metadata and physical cold handoff for
 * the explicitly admitted non-evil, NoAI/NoGravity dry air profile. */
public final class StockStaticRabbitOwnerTest {
    private static final UUID UUID0=new UUID(1741,1);
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final Vec3 POS=new Vec3(8.5,80,8.5);
    private static final int WATER=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water"));
    private record Row(int type,int startAge,int turn,int id,int age,int variant,int carrots,int width,int height,int eyes,
                       int health,long x,long y,long z,long vx,long vy,long vz,boolean ground,long rng,int sounds,String metadata){}
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static List<Row> rows()throws Exception{
        var out=new ArrayList<Row>();
        try(var in=Objects.requireNonNull(StockStaticRabbitOwnerTest.class.getResourceAsStream("stock-static-rabbit-native.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                String[] a=line.split("\t");eq(a.length,21);
                out.add(new Row(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]),Integer.parseInt(a[3]),
                    Integer.parseInt(a[4]),Integer.parseInt(a[5]),Integer.parseInt(a[6]),Integer.parseUnsignedInt(a[7]),
                    Integer.parseUnsignedInt(a[8]),Integer.parseUnsignedInt(a[9]),Integer.parseUnsignedInt(a[10]),
                    Long.parseUnsignedLong(a[11]),Long.parseUnsignedLong(a[12]),Long.parseUnsignedLong(a[13]),
                    Long.parseUnsignedLong(a[14]),Long.parseUnsignedLong(a[15]),Long.parseUnsignedLong(a[16]),
                    Boolean.parseBoolean(a[17]),Long.parseLong(a[18]),Integer.parseInt(a[19]),a[20]));
            }
        }
        eq(out.size(),162);return List.copyOf(out);
    }
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(int type,int age,String reject){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag(StockSavedRabbit.ID));f.put("UUID",LiveItemEntities.uuidTag(UUID0));
        f.put("Pos",vec(POS));f.put("Motion",vec(SavedBodyMotion.REST));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        for(var k:List.of("NoAI","NoGravity","Invulnerable","PersistenceRequired","Silent"))f.put(k,new ByteTag((byte)1));
        for(var k:List.of("OnGround","LeftHanded","CanPickUpLoot"))f.put(k,new ByteTag((byte)0));
        for(var k:List.of("DeathTime","HurtTime","Fire"))f.put(k,new ShortTag((short)0));
        for(var k:List.of("ForcedAge","InLove","PortalCooldown","current_impulse_context_reset_grace_time"))f.put(k,new IntTag(0));
        f.put("Age",new IntTag(age));f.put("RabbitType",new IntTag(type));f.put("MoreCarrotTicks",new IntTag(type*7+3));
        f.put("Health",new FloatTag(3F));f.put("Air",new ShortTag((short)300));
        f.put("AbsorptionAmount",new FloatTag(0));f.put("fall_distance",new DoubleTag(0));
        if(reject!=null)switch(reject){
            case "evil" -> f.put("RabbitType",new IntTag(99));
            case "unknown" -> f.put("RabbitType",new IntTag(6));
            case "active" -> f.remove("NoAI");
            case "gravity" -> f.remove("NoGravity");
            case "motion" -> f.put("Motion",vec(new Vec3(.01,0,0)));
            case "passenger" -> f.put("Passengers",new ListTag(10,List.of(new CompoundTag(Map.of()))));
            case "damage" -> f.remove("Invulnerable");
            default -> {}
        }
        return new CompoundTag(f);
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil disk,Row row,
                               PinnedVanillaRegistrySnapshot registry)throws Exception{
        var view=owner.mobViews().getFirst();eq(view.type(),StockSavedRabbit.ID);eq(view.entity(),row.id);
        eq(view.baby(),row.age<0);eq(Float.floatToRawIntBits(view.health()),row.health);
        eq(Double.doubleToRawLongBits(view.position().x()),row.x);
        eq(Double.doubleToRawLongBits(view.position().y()),row.y);
        eq(Double.doubleToRawLongBits(view.position().z()),row.z);
        eq(Double.doubleToRawLongBits(view.velocity().x()),row.vx);
        eq(Double.doubleToRawLongBits(view.velocity().y()),row.vy);
        eq(Double.doubleToRawLongBits(view.velocity().z()),row.vz);
        eq(view.ground(),row.ground);
        eq(view.rabbit().type(),row.variant);
        eq(Float.floatToRawIntBits(view.rabbit().width()),row.width);
        eq(Float.floatToRawIntBits(view.rabbit().height()),row.height);
        eq(Float.floatToRawIntBits(view.rabbit().eyes()),row.eyes);
        eq(owner.bodyRandomState(UUID0).orElseThrow().seed(),row.rng);
        eq(owner.mobTarget(view.entity()),Optional.empty());eq(LiveResidentMobs.type(StockSavedRabbit.ID),null);
        var pair=new LiveResidentMobTracker(registry).refresh(owner,POS,10,c->true);
        eq(pair.size(),2);
        byte[] packet=pair.get(1);
        var reader=new PacketReader(packet);reader.varInt();eq(reader.varInt(),row.id);
        eq(HexFormat.of().formatHex(Arrays.copyOfRange(packet,reader.position(),packet.length)),row.metadata);
        owner.flush(row.turn,()->{});
        var saved=disk.read(COLUMN).entities().getFirst().children();
        eq(saved.get("Age"),new IntTag(row.age));
        eq(saved.get("RabbitType"),new IntTag(row.variant));
        eq(saved.get("MoreCarrotTicks"),new IntTag(row.carrots));
        eq(saved.get("Pos"),vec(view.position()));eq(saved.get("Motion"),vec(view.velocity()));
    }
    private static void run(Path root,int variant,int age,List<Row> rows,String reject,
                            PinnedVanillaRegistrySnapshot registry)throws Exception{
        var input=row(variant,age,reject);
        new ItemEntityAnvil(root).initializeIfAbsent(COLUMN,List.of(input),0,()->{});
        for(int life=0;life<2;life++){
            var disk=new ItemEntityAnvil(root);
            try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COLUMN)){
                level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                var terrain=level.editable(COLUMN).orElseThrow().world();
                if("wet".equals(reject))terrain.setBlock(8,80,8,WATER);
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int n){throw new AssertionError();}
                    public void sound(BlockPos p,String name){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                var ids=new AtomicInteger(life);
                var owner=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
                var sounds=new ArrayList<ResidentIdleAmbient.Sound>();owner.bindResidentIdleAmbient(sounds::add);
                owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(1193L,0),0));
                owner.activate(COLUMN);
                if(reject!=null&&!"withdraw".equals(reject)){
                    eq(owner.mobViews(),List.of());eq(ids.get(),0);
                    owner.tick(List.of(COLUMN),1,2);owner.flush(1,()->{});
                    eq(disk.read(COLUMN).entities(),List.of(input));return;
                }
                eq(owner.mobViews().size(),1);
                for(Row row:rows)if(life==0?row.turn<=4:row.turn>=5){
                    if(row.turn>0)owner.tick(List.of(COLUMN),row.turn,2);
                    verify(owner,disk,row,registry);eq(sounds.size(),row.sounds);
                    if("withdraw".equals(reject)&&row.turn==1){
                        var saved=disk.read(COLUMN).entities();
                        terrain.setBlock(8,80,8,WATER);
                        owner.tick(List.of(COLUMN),2,2);owner.flush(2,()->{});
                        eq(owner.mobViews(),List.of());eq(disk.read(COLUMN).entities(),saved);
                        eq(owner.bodyRandomState(UUID0),Optional.empty());return;
                    }
                }
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var config=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(config));
        var rows=rows();var root=Files.createTempDirectory("stock-static-rabbit");
        try{
            for(int type=0;type<=5;type++)for(int age:new int[]{-3,0,3}){
                final int t=type,a=age;
                var cases=rows.stream().filter(r->r.type==t&&r.startAge==a).toList();eq(cases.size(),9);
                run(root.resolve(type+"-"+age),type,age,cases,null,registry);
            }
            var control=rows.stream().filter(r->r.type==0&&r.startAge==0).toList();
            for(String reject:List.of("evil","unknown","active","gravity","motion","passenger","damage","wet","withdraw"))
                run(root.resolve(reject),0,0,control,reject,registry);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("162 actual native static rabbit frames; 18 warm/cold lifetimes, six variants, exact metadata, RNG, dimensions, age, carrot clocks; nine refusals/withdrawal");
    }
}
