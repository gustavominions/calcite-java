package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.PlayJoinPackets.GameMode;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntSupplier;

/** Physical saved rows exercised by the actual OnlineWorldFactory's normal
 * clock-bound constructor route, not the fixture-only all-body seed bind. */
public final class StockProductionConstructorFixture {
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final ChunkPos FIRST=new ChunkPos(80,90),SECOND=new ChunkPos(60,90),VOID=new ChunkPos(81,90),
            UNKNOWN=new ChunkPos(80,91),LATE=new ChunkPos(79,90);
    private static final UUID ITEM=new UUID(1,1),ARROW=new UUID(7,1),CREAKING=new UUID(1741,1),CUSHION=new UUID(1,2),LATE_ARROW=new UUID(7,2);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static Vec3 pos(ChunkPos at,double y){return new Vec3(at.x()*16+8.5,y,at.z()*16+8.5);}
    private static BlockPos block(ChunkPos at,int y){var p=pos(at,y);return new BlockPos((int)p.x(),y,(int)p.z());}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag item()throws Exception{
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(ITEM),
                "Pos",vec(pos(FIRST,75)),"Motion",vec(new Vec3(0,0,0)),"Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))),
                "Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:stone"),1,List.of())),"Age",new ShortTag((short)0),"PickupDelay",new ShortTag((short)10)));
    }
    private static CompoundTag creaking(){
        var f=new LinkedHashMap<>(StockCreakingOrphanDeathTest.row(block(SECOND,64)).children());f.put("Pos",vec(pos(SECOND,75)));
        return new CompoundTag(f);
    }
    private static CompoundTag heart(){
        var p=block(SECOND,64);return new CompoundTag(Map.of("id",new StringTag("minecraft:creaking_heart"),
                "x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z()),"keepPacked",new ByteTag((byte)0),"creaking",LiveItemEntities.uuidTag(CREAKING)));
    }
    private static CompoundTag cushion(){
        var p=pos(VOID,-129);return new CompoundTag(Map.of("id",new StringTag("minecraft:cushion"),"UUID",LiveItemEntities.uuidTag(CUSHION),"Pos",vec(p),
                "Motion",vec(new Vec3(0,0,0)),"Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))),
                "block_pos",new IntArrayTag(new int[]{(int)p.x(),(int)p.y(),(int)p.z()}),"color",new StringTag("red")));
    }
    private static CompoundTag unknown(){return new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
            "UUID",LiveItemEntities.uuidTag(new UUID(1,3)),"Pos",vec(pos(UNKNOWN,75)),"Motion",vec(new Vec3(0,0,0))));}
    private static Path dimension(Path root,String dim){return root.resolve("dimensions/minecraft/"+dim.substring(10));}
    static void seed(Path root,String dim,ChunkPos at,String block,List<CompoundTag> tile,List<CompoundTag> entity)throws Exception{
        var dir=dimension(root,dim);Files.createDirectories(dir.resolve("region"));Files.createDirectories(dir.resolve("entities"));
        var doc=ChunkNbtDocument.createFull(at,dim.equals(OVER)?-4:0);
        if(block!=null){var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            palette.set(8,0,8,REG.blockStates().decode(new StringTag("minecraft:"+block)));
            doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));}
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
        f.put("block_entities",new ListTag(tile.isEmpty()?0:10,new ArrayList<Tag>(tile)));doc=doc.withTag(new CompoundTag(f));
        try(var region=AnvilRegionFile.open(dir.resolve("region"),at.regionX(),at.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        var store=new ItemEntityAnvil(dir.resolve("entities"));store.initializeIfAbsent(at,entity,1,()->{});
    }
    public static void prepare(Path root)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var over=new ChunkPos(FIRST.x()+dx,FIRST.z()+dz);var nether=new ChunkPos(SECOND.x()+dx,SECOND.z()+dz);
            if(!List.of(FIRST,VOID,UNKNOWN,LATE).contains(over))seed(root,OVER,over,null,List.of(),List.of());
            if(!SECOND.equals(nether))seed(root,NETHER,nether,null,List.of(),List.of());
        }
        seed(root,OVER,FIRST,"stone",List.of(),List.of(item(),StockEmbeddedArrowSourceTest.row(1,null,pos(FIRST,64.25),12,2)));
        seed(root,NETHER,SECOND,"creaking_heart",List.of(heart()),List.of(creaking()));
        seed(root,OVER,VOID,null,List.of(),List.of(cushion()));
        seed(root,OVER,UNKNOWN,null,List.of(),List.of(unknown()));
        seed(root,OVER,LATE,"stone",List.of(),List.of(StockEmbeddedArrowSourceTest.row(2,null,pos(LATE,64.25),12,2)));
    }
    public static IntSupplier allocator(){return new StockEntityIds();}
    static AutoCloseable hold(PreparedCohortService.TicketedWorld owner,String dim,ChunkPos at)throws Exception{
        var level=owner.level(dim);var hold=level.holdSpawn(at);
        try{StockLocalBlockCommandOwnerTest.load(level,at);level.promoteWaitingBodies();level.settleBetweenTicks();return hold;}
        catch(Exception fail){hold.close();throw fail;}
    }
    private static WorldgenRandom.Legacy.State arrowSeed(long seed){var r=new WorldgenRandom.Legacy(seed);r.nextLong();r.nextLong();return r.snapshot();}
    private static WorldgenRandom.Legacy.State creakingSeed(long seed){var r=new WorldgenRandom.Legacy(seed);r.nextLong();r.nextLong();r.nextFloat();for(int i=0;i<4;i++)r.nextInt(20);return r.snapshot();}
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static final long GOLDEN=0x9e3779b97f4a7c15L;
    private static long stream(long now,int count){return now+1+GOLDEN*count;}
    private static void player(SavedWorldStart save,IntSupplier ids,long clock,long expected)throws Exception{
        // Exercise PlayerPlacement's actual constructor commit (the same
        // Seeds object Prepared.begin supplies); no live auth/recipient
        // or fake identity is admitted to the physical world by this unit fixture.
        var level=new PlayerPlacementTest.Fixture();level.full=level.entities=true;
        var row=new CompoundTag(Map.of("Pos",vec(new Vec3(0,64,0)),"Rotation",new ListTag(5,List.of(new FloatTag(Float.NaN),new FloatTag(Float.NaN)))));
        var p=PlayerPlacement.begin(new UUID(42,1),new PlayerPlacement.Settings(GameMode.SURVIVAL,false,0),
                level,who->row,()->{throw new AssertionError("saved player position drew search seed");},save.stockConstructorSeeds());
        eq(p.tick(),PlayerPlacement.State.READY,"saved player readiness");
        var join=p.commit(ids,OptionalInt.empty(),clock);eq(join.entityId(),3,"same allocator follows item and arrow");
        var r=new WorldgenRandom.Legacy(expected);r.nextLong();r.nextLong();float yaw=r.nextFloat()*360F;
        eq(Float.floatToRawIntBits(join.rotation().yaw()),Float.floatToRawIntBits(yaw),"native player constructor yaw on shared source");
        eq(join.constructorRandom(),r.snapshot(),"same actual remaining player constructor stream");
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,IntSupplier ids)throws Exception{
        var over=owner.liveItems(OVER).orElseThrow();var nether=owner.liveItems(NETHER).orElseThrow();
        long now=23456;
        try(var first=hold(owner,OVER,FIRST);var second=hold(owner,NETHER,SECOND)){
            for(var at:List.of(VOID,UNKNOWN,LATE))StockLocalBlockCommandOwnerTest.load(owner.level(OVER),at);
            owner.level(OVER).promoteWaitingBodies();owner.level(OVER).settleBetweenTicks();
            owner.handedMillis(now); // actual first admission happens later than binding receipt
            eq(save.stockConstructorSeeds().snapshot().next(),0L,"clock alone never draws seed");
            over.activate(FIRST);
            eq(over.views().getFirst().entity(),1,"ordinary item first constructor");
            eq(over.bodyRandomState(ITEM),Optional.empty(),"legacy item private loop not silently enabled");
            eq(over.embeddedArrowViews().getFirst().entity(),2,"saved arrow follows item");
            eq(over.bodyRandomState(ARROW).orElseThrow(),arrowSeed(mix(stream(now,2))),"native stationary body constructor receipt");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(now,2),"exact one draw per owner constructor");
            owner.handedMillis(99999);player(save,ids,99999,mix(stream(now,3)));
            eq(save.stockConstructorSeeds().snapshot().next(),stream(now,3),"same player source once, newer clock does not restart stream");
            nether.activate(SECOND);
            eq(nether.savedCreakingHomes().getFirst().entity(),4,"other realm uses same allocator/source");
            eq(nether.savedCreakingRandomState(CREAKING).orElseThrow(),creakingSeed(mix(stream(now,4))),"native creaking private constructor receipt");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(now,4),"same cross-realm seed stream");
            nether.unload(SECOND);nether.activate(SECOND);
            eq(nether.savedCreakingHomes().getFirst().entity(),5,"physical cold constructor");
            eq(nether.savedCreakingRandomState(CREAKING).orElseThrow(),creakingSeed(mix(stream(now,5))),"cold source private draws");
            over.activate(VOID);eq(save.stockConstructorSeeds().snapshot().next(),stream(now,6),"void cushion constructor exactly once");
            over.tick(List.of(VOID),owner.gameTime(),2);over.flush(1,()->{});
            eq(save.stockEntityStorage(OVER).read(VOID).entities(),List.of(),"actual factory-owned void cushion retirement");
            over.activate(UNKNOWN);eq(save.stockConstructorSeeds().snapshot().next(),stream(now,6),"unknown entity never allocates a guessed seed");
            eq(save.stockEntityStorage(OVER).read(UNKNOWN).entities(),List.of(unknown()),"unknown physical row untouched");
            over.activate(LATE);eq(over.embeddedArrowViews().stream().filter(a->a.uuid().equals(LATE_ARROW)).findFirst().orElseThrow().entity(),7,"legacy arrow still admitted");
            eq(over.bodyRandomState(LATE_ARROW),Optional.empty(),"uncertain native order prevents new precise private lane");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(now,7),"later actual constructor reservation is not duplicated");
        }
        System.out.println("actual OnlineWorldFactory clock-bound stock constructor: 7 ordered ID/seed reservations across two dimensions and shared player commit, physical cold re-admission and silent cushion removal, legacy item and uncertain arrow preserved");
    }
    public static void immediatelyAfterBind(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,long initial)throws Exception{
        try(var first=hold(owner,OVER,FIRST)){
            var items=owner.liveItems(OVER).orElseThrow();items.activate(FIRST);
            eq(items.bodyRandomState(ARROW).orElseThrow(),arrowSeed(mix(stream(initial,2))),"first actual bind clock seeds before a later handedMillis");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(initial,2),"initial owner receipt two constructors");
            eq(owner.stockPlayerRandomOwner(),true,"actual production random owner gate");
            eq(owner.stockPlayerRespawnSeed().orElseThrow(),mix(stream(initial,3)),"native extra constructor from actual factory owner");
            eq(save.stockConstructorSeeds().snapshot().next(),stream(initial,3),"respawn draws once on same actual source");
        }
        // Receipt cannot be reused or claimed for a different allocation.
        var local=new StockConstructorReservations(new RegionCounters.Seeds(null,0),initial);
        var first=local.reserve(1);eq(local.selected(first,1).orElseThrow(),mix(stream(initial,1)),"source-derived receipt seed");
        try{local.reserve(1);throw new AssertionError("duplicate native constructor reservation");}catch(IllegalStateException expected){}
        try{local.selected(first,1);throw new AssertionError("duplicate native private receipt consumption");}catch(IllegalStateException expected){}
        local.uncertain();eq(local.selected(local.reserve(2),2),OptionalLong.empty(),"uncertain constructor sequence cannot gain a private receipt");
    }
    public static void legacy(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        try(var first=hold(owner,OVER,FIRST)){var items=owner.liveItems(OVER).orElseThrow();items.activate(FIRST);
            eq(items.bodyRandomState(ARROW),Optional.empty(),"legacy/replay stationary body stays unseeded");
            eq(save.stockConstructorSeeds().snapshot().next(),0L,"legacy/replay resident source never drawn");
            eq(owner.stockPlayerRandomOwner(),false,"replay player random source remains separate");
            eq(owner.stockPlayerRespawnSeed(),OptionalLong.empty(),"recorded owner no extra constructor draw");
            eq(save.stockConstructorSeeds().snapshot().next(),0L,"legacy/replay seed untouched");}
    }
}
