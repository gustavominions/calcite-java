package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Real saved creaking home roster + physically held heart tag identity, no live Mob projection. */
public final class StockSavedCreakingHomeTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0),EAST=new ChunkPos(1,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final int HEART=REG.blockStates().decode(new StringTag("minecraft:creaking_heart")),
            STONE=REG.blockStates().decode(new StringTag("minecraft:stone"));
    private static final BlockPos[] HOMES={new BlockPos(8,64,8),new BlockPos(24,64,8),new BlockPos(9,64,8),
            new BlockPos(10,64,8),new BlockPos(11,64,8),new BlockPos(12,64,8),new BlockPos(8,400,8)};
    private static UUID uuid(int i){return new UUID(1741,i+1);}
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag entity(int i){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:creaking"));fields.put("UUID",LiveItemEntities.uuidTag(uuid(i)));
        fields.put("Pos",vec(new Vec3(4.5+i,65,4.5)));fields.put("Motion",vec(new Vec3(0,0,0)));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(45),new FloatTag(0))));
        var h=HOMES[i];fields.put("home_pos",new IntArrayTag(new int[]{h.x(),h.y(),h.z()}));
        fields.put("Health",new FloatTag(1));fields.put("DeathTime",new ShortTag((short)0));
        fields.put("Brain",new CompoundTag(Map.of("memories",new CompoundTag(Map.of()))));
        return new CompoundTag(fields);
    }
    private static CompoundTag heart(BlockPos p,UUID uuid){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:creaking_heart"));fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));
        fields.put("z",new IntTag(p.z()));fields.put("keepPacked",new ByteTag((byte)0));fields.put("creaking",LiveItemEntities.uuidTag(uuid));
        return new CompoundTag(fields);
    }
    private static final class Store implements TicketedStockChunks.Storage {
        final Path dir;Store(Path root)throws IOException{dir=root;Files.createDirectories(root);}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,-4);
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                var rows=new ArrayList<Tag>();
                for(int i=0;i<6;i++){
                    var h=HOMES[i];if(!p.equals(new ChunkPos(h.x()>>4,h.z()>>4)))continue;
                    palette.set(h.x()&15,0,h.z()&15,i==3?STONE:HEART);
                    if(i!=3&&i!=5)rows.add(heart(h,i==2?new UUID(1741,999):uuid(i)));
                    if(i==4)rows.add(heart(h,uuid(i)));
                }
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(!rows.isEmpty())f.put("block_entities",new ListTag(10,rows));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            if(!permit.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new IOException("stale terrain");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("generation");}
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds)throws Exception{
        var world=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain edit");});
        var p=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,world,false,true);
        var o=new LiveItemEntities(p,disk,ids::incrementAndGet,()->{throw new AssertionError("unexpected body UUID");});
        o.bindBodySeeds(seeds,()->74);o.bindSavedCreakingHomes();o.activate(CENTER);return o;
    }
    private static void ready(TicketedStockLevel level,ChunkPos col)throws Exception{
        level.settleBetweenTicks();level.startWork(col,true);level.startWork(col,false);
    }
    private static void matrix(TicketedStockLevel level,Path root,Store store)throws Exception{
        var saved=new ArrayList<CompoundTag>();for(int i=0;i<HOMES.length;i++)saved.add(entity(i));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(CENTER,saved,0,()->{});
        var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(null,0);var expected=new RegionCounters.Seeds(null,0);
        var o=owner(level,disk,ids,seeds);
        var before=List.copyOf(level.fullDemand());var home=o.savedCreakingHomes();eq(home.size(),7,"actual physical saved root homes");
        var relation=List.of(Optional.of(true),Optional.<Boolean>empty(),Optional.of(false),Optional.of(false),
                Optional.<Boolean>empty(),Optional.of(false),Optional.<Boolean>empty());
        for(int i=0;i<7;i++){
            var r=home.get(i);eq(r.entity(),i+1,"constructor identity");eq(r.uuid(),uuid(i),"native saved UUID");
            eq(r.source(),CENTER,"physical saved source");eq(r.home(),HOMES[i],"native home_pos");
            eq(r.heldHeartMatch(),relation.get(i),"native loaded tag relation "+i);expected.take(i+1,74);
        }
        eq(List.copyOf(level.fullDemand()),before,"unheld heart asks for no new column");
        eq(seeds.snapshot(),expected.snapshot(),"shared constructor seed sequence");eq(o.mobViews().isEmpty(),true,"no fake ordinary AI");
        eq(o.simpleVerticalResidents(CENTER),false,"opaque creaking still closes ordinary collision proof");
        try(var hold=level.holdSpawn(EAST)){
            ready(level,EAST);eq(o.savedCreakingHomes().get(1).heldHeartMatch(),Optional.of(true),"held independent heart UUID");
            var phys=store.read(EAST).orElseThrow();eq(phys.tag().children().get("block_entities"),new ListTag(10,List.of(heart(HOMES[1],uuid(1)))),"physical cross column heart tag");
            var terrain=level.editable(EAST).orElseThrow().world();
            terrain.setBlock(8,64,8,STONE);
            eq(o.savedCreakingHomes().get(1).heldHeartMatch(),Optional.of(false),"live wrong block refuses even with old matching saved tag");
            terrain.setBlock(8,64,8,HEART);
            eq(o.savedCreakingHomes().get(1).heldHeartMatch(),Optional.of(true),"restored held stock block matches existing physical tag");
            o.tick(List.of(CENTER),1,2);o.flush(1,()->{});eq(disk.read(CENTER).entities(),saved,"actual opaque roots preserved");
            o.unload(CENTER);eq(o.savedCreakingHomes().isEmpty(),true,"withdrawn physical owner not retained");
            o.activate(CENTER);var cold=o.savedCreakingHomes();eq(cold.size(),7,"cold physical re-admission");
            for(int i=0;i<7;i++){eq(cold.get(i).entity(),8+i,"native cold constructor");expected.take(8+i,74);}
            eq(seeds.snapshot(),expected.snapshot(),"cold constructor seeds");eq(disk.read(CENTER).entities(),saved,"physical bytes unchanged");
            // A changed saved owner cannot expose a stale root identity.
            disk.write(Map.of(CENTER,disk.read(CENTER)),Map.of(CENTER,List.of(entity(0))),3,()->{});
            eq(o.savedCreakingHomes().isEmpty(),true,"stale sidecar cannot authorize a receipt");
        }
    }
    private static void refused(TicketedStockLevel level,Path root,String kind)throws Exception{
        var f=new LinkedHashMap<>(entity(0).children());var rows=new ArrayList<CompoundTag>();
        switch(kind){
            case "missing"->f.remove("home_pos");
            case "bad home"->f.put("home_pos",new IntArrayTag(new int[]{8,64}));
            case "dead"->f.put("Health",new FloatTag(0));
            case "wrong owner"->f.put("Pos",vec(new Vec3(16.5,65,4.5)));
            case "nested"->f.put("Passengers",new ListTag(10,List.of(entity(1))));
            case "custom"->f.put("data",new CompoundTag(Map.of()));
            case "duplicate"->rows.add(entity(0));
        }
        rows.add(new CompoundTag(f));var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(CENTER,rows,0,()->{});
        var ids=new AtomicInteger();var o=owner(level,disk,ids,new RegionCounters.Seeds(null,0));
        eq(o.savedCreakingHomes().isEmpty(),true,kind+" not a roster identity");eq(ids.get(),0,kind+" no selected constructor");
        o.tick(List.of(CENTER),1,2);o.flush(1,()->{});eq(disk.read(CENTER).entities(),rows,kind+" actual untouched row");
    }
    private static void crossDuplicate(TicketedStockLevel level,Path root)throws Exception{
        var west=entity(0);var f=new LinkedHashMap<>(west.children());f.put("Pos",vec(new Vec3(24.5,65,4.5)));
        var east=new CompoundTag(f);var disk=new ItemEntityAnvil(root);
        disk.initializeIfAbsent(CENTER,List.of(west),0,()->{});disk.initializeIfAbsent(EAST,List.of(east),0,()->{});
        try(var hold=level.holdSpawn(EAST)){
            ready(level,EAST);var ids=new AtomicInteger();var o=owner(level,disk,ids,new RegionCounters.Seeds(null,0));
            eq(o.savedCreakingHomes().size(),1,"one physical identity before independent owner admitted");
            o.activate(EAST);
            eq(o.savedCreakingHomes().isEmpty(),true,"ambiguous cross-owner UUID cannot yield a home receipt");
            eq(ids.get(),1,"ambiguous second root does not reserve selected constructor");
            o.tick(List.of(CENTER,EAST),1,2);o.flush(1,()->{});
            eq(disk.read(CENTER).entities(),List.of(west),"original root physically preserved");
            eq(disk.read(EAST).entities(),List.of(east),"ambiguous other root physically preserved");
            o.unload(EAST);eq(o.savedCreakingHomes().size(),1,"only held owner after withdrawal");
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-creaking-homes");var store=new Store(root.resolve("terrain"));
        try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(CENTER)){
            ready(level,CENTER);matrix(level,root.resolve("matrix"),store);
            for(String control:List.of("missing","bad home","dead","wrong owner","nested","custom","duplicate"))
                refused(level,root.resolve(control),control);
            crossDuplicate(level,root.resolve("cross-duplicate"));
            System.out.println("StockSavedCreakingHomeTest: 7 actual physical home roots, held matching/wrong/missing/duplicate/foreign heart tag rows, unheld→held independent column, 14 constructor seed reservations, cold/withdrawal/stale/cross-duplicate sidecar, 7 opaque refusals, no live AI or protector effects");
        }finally{try(var f=Files.walk(root)){for(var p:f.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
