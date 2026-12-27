package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native ordinary embedded Arrow.tick_start and gone-source ownership on physical sidecars. */
public final class StockEmbeddedArrowSourceTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID P=new UUID(1,2),Q=new UUID(1,3);
    private static final Vec3[] AT={new Vec3(8.5,64.25,8.5),new Vec3(7.95,64.25,8.5),
        new Vec3(9.05,64.25,8.5),new Vec3(8.5,64.25,7.95),new Vec3(8.5,64.25,9.05),
        new Vec3(8.5,63.95,8.5),new Vec3(8.5,65.05,8.5)};
    private static final StringTag ARROW=new StringTag("minecraft:arrow"),STONE=new StringTag("minecraft:stone");
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag row(int i,UUID owner,Vec3 pos,int life,int shake){
        var f=new LinkedHashMap<String,Tag>();f.put("id",ARROW);f.put("UUID",LiveItemEntities.uuidTag(new UUID(7,i)));
        if(owner!=null)f.put("Owner",LiveItemEntities.uuidTag(owner));
        f.put("HasBeenShot",new ByteTag((byte)1));f.put("LeftOwner",new ByteTag((byte)1));
        f.put("Pos",vec(pos));f.put("Motion",vec(new Vec3(0,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("life",new ShortTag((short)life));f.put("shake",new ByteTag((byte)shake));f.put("inGround",new ByteTag((byte)1));
        f.put("inBlockState",i%2==0?STONE:new CompoundTag(Map.of("id",STONE)));
        f.put("pickup",new ByteTag((byte)0));f.put("damage",new DoubleTag(2.));f.put("crit",new ByteTag((byte)0));
        f.put("PierceLevel",new ByteTag((byte)0));f.put("SoundEvent",new StringTag("minecraft:entity.arrow.hit"));
        f.put("item",new CompoundTag(Map.of("id",ARROW,"count",new IntTag(1))));
        f.put("fall_distance",new DoubleTag(0.));f.put("Fire",new ShortTag((short)0));
        f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    private static CompoundTag replace(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static void exercise(LiveItemPhysics physics,Path path)throws Exception{
        var store=new ItemEntityAnvil(path);var saved=new ArrayList<CompoundTag>();
        for(int i=1;i<=65;i++)saved.add(row(i,i==65?Q:P,AT[(i-1)%AT.length],1198,i==1?255:7));
        var ownerless=row(66,null,AT[0],1198,0);saved.add(ownerless);
        var keep=row(67,P,AT[0],12,2);saved.add(keep);
        var guards=List.of(replace(row(68,P,AT[0],1199,7),"pickup",new ByteTag((byte)1)),
            replace(row(69,P,AT[0],1199,7),"inGround",new ByteTag((byte)0)),
            row(70,P,new Vec3(4.5,64.5,4.5),1199,7),
            replace(row(71,P,AT[0],1199,7),"can_break",new IntTag(1)),
            replace(row(72,P,AT[0],1199,7),"Motion",vec(new Vec3(.01,0,0))));
        saved.addAll(guards);store.initializeIfAbsent(COL,saved,0,()->{});
        var ids=new AtomicInteger();
        var owner=new LiveItemEntities(physics,store,ids::incrementAndGet,()->new UUID(8,0));
        var source=new RegionCounters.Seeds(501L,77);var reference=new RegionCounters.Seeds(501L,77);
        owner.bindBodySeeds(source,()->10);owner.activate(COL);eq(owner.embeddedArrowViews().size(),67);
        var rngs=new HashMap<UUID,WorldgenRandom.Legacy.State>();
        for(var arrow:owner.embeddedArrowViews()){
            var r=new WorldgenRandom.Legacy(reference.take(arrow.entity(),10));r.nextLong();r.nextLong();
            rngs.put(arrow.uuid(),r.snapshot());eq(owner.bodyRandomState(arrow.uuid()).orElseThrow(),r.snapshot());
        }
        var first=owner.responsibleArrowSources(10,Set.of(P,Q));eq(first.size(),66);eq(owner.responsibleArrowSources(10,Set.of()),List.of());
        owner.tick(List.of(),10,2);eq(owner.embeddedArrowViews().getFirst().life(),1198);
        owner.tick(List.of(COL),11,2);eq(owner.embeddedArrowViews().getFirst().life(),1199);eq(owner.embeddedArrowViews().getFirst().shake(),254);
        for(var arrow:owner.embeddedArrowViews())eq(owner.bodyRandomState(arrow.uuid()).orElseThrow(),rngs.get(arrow.uuid()));
        owner.flush(11,()->{});var physical=store.read(COL).entities();
        eq(physical.size(),72);
        check(physical.contains(row(1,P,AT[0],1199,254))&&physical.contains(row(67,P,AT[0],13,1))&&physical.containsAll(guards),"first physical life and unsigned shake cut");
        owner.unload(COL);eq(owner.responsibleArrowSources(11,Set.of(P,Q)),List.of()); // Withdrawal is not removal.
        // A cold owner reads the same saved rows; IDs can be allocated only now.
        owner=new LiveItemEntities(physics,new ItemEntityAnvil(path),ids::incrementAndGet,()->new UUID(8,0));
        owner.activate(COL);var full=owner.responsibleArrowSources(11,Set.of(P,Q));eq(full.size(),66);
        check(first.getFirst().entity()!=full.getFirst().entity(),"fresh identity on reload");
        owner.tick(List.of(COL),12,2);eq(owner.embeddedArrowViews().size(),1);eq(owner.embeddedArrowViews().getFirst().life(),14);eq(owner.embeddedArrowViews().getFirst().shake(),0);
        var expected=new ArrayList<LiveEmbeddedArrows.ResponsibleSource>();expected.add(full.getLast());expected.addAll(full.subList(0,65));
        eq(owner.responsibleArrowSources(12,Set.of(P,Q)),expected);
        eq(owner.responsibleArrowSources(111,Set.of(Q)),List.of(full.get(64)));
        eq(owner.responsibleArrowSources(112,Set.of(Q)),List.of());
        eq(owner.responsibleArrowSources(112,Set.of(P)),List.of(full.getLast()));
        owner.flush(12,()->{});var after=store.read(COL).entities();eq(after.size(),6);
        check(after.contains(row(67,P,AT[0],14,0))&&after.containsAll(guards),"expired arrow rows removed, opaque rows unchanged");
        owner=new LiveItemEntities(physics,new ItemEntityAnvil(path),ids::incrementAndGet,()->new UUID(8,1));owner.activate(COL);
        eq(owner.embeddedArrowViews().size(),1);eq(owner.responsibleArrowSources(12,Set.of(Q)),List.of());
        eq(owner.embeddedArrowViews().getFirst().life(),14);
    }
    public static void main(String[] args)throws Exception{
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(STONE);
        var dir=Files.createTempDirectory("stock-embedded-arrows");
        try(var level=ResidentWaterFallTest.level(stone);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,true,true);
            for(var pos:AT)check(physics.embeddedArrowContact(pos),"ordinary physical contact "+pos);
            exercise(physics,dir);
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("ordinary embedded arrows: 67 physical owner rows, all six stone faces and interior, 66 lifetime-1200 expiries, unsigned shake 255→254, 65 retained identities through age 99 not 100, current-roster filtering, five opaque refusals, two Anvil reopens and 67 unchanged native post-UUID body RNG snapshots");
    }
}
