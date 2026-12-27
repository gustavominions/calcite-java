package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.Path;
import java.util.*;
import java.util.function.IntSupplier;

/** Constructor-only production proof with actual saved rejection/repair rows. */
public final class StockProductionRejectedConstructorFixture {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(80,90),LATE=new ChunkPos(81,90);
    private static final UUID ORB=new UUID(42,70),NONCANONICAL=new UUID(42,71),ARROW=new UUID(7,31),LATER=new UUID(42,72);
    private static final long GOLDEN=0x9e3779b97f4a7c15L;
    private static void eq(Object actual,Object expected,String why){if(!Objects.equals(actual,expected))throw new AssertionError(why+": "+actual+" != "+expected);}
    private static Vec3 at(ChunkPos c,double x,double y,double z){return new Vec3(c.x()*16+x,y,c.z()*16+z);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag missing(boolean savedUuid){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));
        if(savedUuid)f.put("UUID",LiveItemEntities.uuidTag(new UUID(42,10)));
        f.put("Pos",vec(at(COL,4.5,75,6.5)));f.put("Motion",vec(new Vec3(0,0,0)));return new CompoundTag(f);
    }
    private static CompoundTag orb(UUID uuid,Vec3 p,int value){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:experience_orb"));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vec(p));f.put("Motion",vec(new Vec3(0,0,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(17),new FloatTag(-3.5F))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)10));f.put("Value",new ShortTag((short)value));f.put("Count",new IntTag(1));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));f.put("NoGravity",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static CompoundTag with(CompoundTag row,String key,Tag value){var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);}
    private static List<CompoundTag> rejected(){
        var o=orb(new UUID(42,20),at(COL,5.5,75,5.5),3);var p=at(COL,5.5,75,5.5);
        return List.of(missing(true),missing(false),with(o,"Pos",vec(new Vec3(Double.NaN,p.y(),p.z()))),
                with(o,"Pos",new ListTag(5,List.of(new FloatTag((float)p.x()),new FloatTag(Float.NaN),new FloatTag((float)p.z())))),
                with(o,"Pos",new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(Double.NaN),new DoubleTag(9)))),
                new CompoundTag(Map.of("id",new StringTag("minecraft:player"),"UUID",LiveItemEntities.uuidTag(new UUID(42,23)))));
    }
    private static List<CompoundTag> first(){
        var rows=new ArrayList<>(rejected());rows.add(orb(ORB,at(COL,6.5,75,7.5),5));rows.add(orb(NONCANONICAL,at(COL,10.5,75,10.5),0));
        rows.add(StockEmbeddedArrowSourceTest.row(31,null,at(COL,8.5,64.25,8.5),12,2));return rows;
    }
    private static CompoundTag malformed(){return with(missing(true),"Item",new IntTag(7));}
    private static CompoundTag infinity(){return with(orb(new UUID(42,73),at(LATE,5.5,75,5.5),3),"Pos",vec(new Vec3(Double.POSITIVE_INFINITY,75,at(LATE,5,75,5).z())));}
    public static void prepare(Path root)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var at=new ChunkPos(COL.x()+dx,COL.z()+dz);if(!at.equals(COL)&&!at.equals(LATE))StockProductionConstructorFixture.seed(root,DIM,at,null,List.of(),List.of());
        }
        StockProductionConstructorFixture.seed(root,DIM,COL,"stone",List.of(),first());
        StockProductionConstructorFixture.seed(root,DIM,LATE,null,List.of(),List.of(malformed(),infinity(),orb(LATER,at(LATE,6.5,75,7.5),7)));
    }
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static long stream(long now,int count){return now+1+GOLDEN*count;}
    private static WorldgenRandom.Legacy.State body(long now,int id){var r=new WorldgenRandom.Legacy(mix(stream(now,id)));r.nextLong();r.nextLong();return r.snapshot();}
    private static LiveExperienceOrbs.View orb(LiveItemEntities items,UUID id){return items.orbViews().stream().filter(v->id.equals(v.uuid())).findFirst().orElseThrow();}
    private static CompoundTag find(List<CompoundTag> rows,UUID id){return rows.stream().filter(t->id.equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow();}
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        var items=owner.liveItems(DIM).orElseThrow();long now=34567L;
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,COL)){
            StockLocalBlockCommandOwnerTest.load(owner.level(DIM),LATE);
            owner.handedMillis(now);items.activate(COL);
            eq(orb(items,ORB).entity(),6,"exact five rejected constructors preceding valid orb; saved player allocates nothing");
            eq(orb(items,NONCANONICAL).entity(),7,"existing noncanonical orb constructor still allocated");
            eq(items.embeddedArrowViews().getFirst().entity(),8,"stationary arrow follows both orbs");
            eq(items.bodyRandomState(ORB).orElseThrow(),body(now,6),"native Body.made post-UUID loaded orb");
            eq(items.bodyRandomState(NONCANONICAL),Optional.empty(),"noncanonical saved orb private stream remains legacy");
            eq(items.bodyRandomState(ARROW).orElseThrow(),body(now,8),"known rejected rows do not poison following constructor proof");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(now,8),"eight exact seed draws, no double reservation");
            eq(items.orbViews().size(),2,"no rejected or fake player object");eq(items.views().isEmpty(),true,"no missing item object");
            items.activate(COL);eq(save.stockConstructorSeeds().snapshot().next(),stream(now,8),"already admitted column consumes no constructors");
            items.tick(List.of(COL),owner.gameTime(),2);items.flush(1,()->{});
            var disk=save.stockEntityStorage(DIM);var saved=disk.read(COL).entities();eq(saved.containsAll(rejected()),true,"exact rejected repair rows remain physical");
            var a=find(saved,ORB);eq(a.children().get("Age"),new ShortTag((short)11),"existing dry orb tick");
            eq(a.children().get("Pos"),vec(at(COL,6.5,75,7.5)),"NoGravity still position");
            eq(a.children().get("Motion"),vec(new Vec3(0,0,0)),"NoGravity still motion");
            eq(items.bodyRandomState(ORB).orElseThrow(),body(now,6),"dry turn draws no private random");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(now,8),"dry turn draws no new constructor seed");
            items.unload(COL);items.activate(COL);
            eq(orb(items,ORB).entity(),14,"physical cold root repeats five rejected constructor reservations");
            eq(orb(items,NONCANONICAL).entity(),15,"physical noncanonical existing orb");
            eq(items.embeddedArrowViews().getFirst().entity(),16,"physical cold stationary arrow");
            eq(items.bodyRandomState(ORB).orElseThrow(),body(now,14),"physical cold private constructor source");
            eq(items.bodyRandomState(ARROW).orElseThrow(),body(now,16),"cold arrow body stream");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(now,16),"exact cold constructor delta");
            items.prepareExperience(at(COL,3.5,75,3.5),1).run();
            var fresh=items.orbViews().stream().filter(v->v.entity()==17).findFirst().orElseThrow();
            eq(items.bodyRandomState(fresh.uuid()),Optional.empty(),"fresh award constructor/UUID motion remains prior legacy path");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(now,17),"fresh actual ID reserves once without activating seeded award");
            items.activate(LATE);
            eq(orb(items,LATER).entity(),18,"malformed present Item and Infinity Pos are not claimed as known rejected constructors");
            eq(items.bodyRandomState(LATER),Optional.empty(),"uncertain constructor order stops new saved-orb private receipt");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(now,18),"no fake rejected IDs for other malformed roots");
            eq(disk.read(LATE).entities().containsAll(List.of(malformed(),infinity())),true,"unproven rows retained as before");
        }
        System.out.println("actual factory: 10 known rejected constructor reservations across cold saves + 8 admitted constructor reservations; exact canonical saved orb/arrow private streams, saved player skip, dry physical age/position, fresh legacy award and malformed-order refusal");
    }
    public static void legacy(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        try(var hold=StockProductionConstructorFixture.hold(owner,DIM,COL)){
            var items=owner.liveItems(DIM).orElseThrow();items.activate(COL);
            eq(orb(items,ORB).entity(),1,"recording gate preserves prior rejection allocation behavior");
            eq(items.bodyRandomState(ORB),Optional.empty(),"recording orb constructor remains legacy");
            eq(items.bodyRandomState(ARROW),Optional.empty(),"recording arrow constructor remains legacy");
            eq(save.stockConstructorSeeds().snapshot().next(),0L,"recording never draws new resident source");
        }
    }
}
