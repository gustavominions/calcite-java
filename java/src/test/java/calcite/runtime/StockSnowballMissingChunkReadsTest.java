package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** CAL-3242: actual saved ordinary ownerless snowball with direct native
 * ray/inside/fluid ordered reads at a held-center edge. */
public final class StockSnowballMissingChunkReadsTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3242,82);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final double[][] CASES={
        {15.89,8.5,.015,-.05,0,0,0,4,1},{8.5,15.89,0,.02,.015,1,0,4,1},
        {15.89,15.89,.018,0,.018,0,0,4,1},{.11,.11,-.018,-.02,-.018,1,0,4,1},
        {15.89,.11,.018,-.05,-.018,0,0,4,1},{.11,15.89,-.018,.02,.018,1,2,4,1},
        {15.64,8.5,.27,-.05,0,0,0,1,0},{14.9,14.9,1,.05,1,0,0,1,0},
        {8.5,8.5,.35,.18,-.17,0,0,4,0},{15.7,15.7,.2,-1.4,.2,1,0,1,0},
        {15.875,.125,0,0,0,1,1.25,2,0},{15.87502,.125,.000001,0,0,1,0,2,0}
    };
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(double[] a)throws IOException{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(new Vec3(a[0],80,a[1])));f.put("Motion",vec(new Vec3(a[2],a[3],a[4])));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:snowball"),1,List.of())));
        f.put("fall_distance",new DoubleTag(a[6]));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        f.put("HasBeenShot",new ByteTag((byte)1));f.put("LeftOwner",new ByteTag((byte)1));
        if(a[5]!=0)f.put("NoGravity",new ByteTag((byte)1));return new CompoundTag(f);
    }
    /** Each admitted FULL is an actual on-disk flat-air NBT record. No
     * source read calls Storage.load; only the genuine graph work does. */
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;int reads;
        Store(Path dir)throws IOException{this.dir=Files.createDirectories(dir);}
        byte[] raw(ChunkPos at)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return f.read(at).orElseThrow();}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
            reads++;
            ChunkNbtDocument doc;
            try(var region=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){
                doc=ChunkNbtDocument.readFrom(region,at).orElse(null);
                if(doc==null){
                    var init=ChunkNbtDocument.createFull(at,-4);
                    var fs=new LinkedHashMap<>(init.tag().children());fs.put("isLightOn",new ByteTag((byte)1));
                    doc=init.withTag(new CompoundTag(fs));doc.writeTo(region,AnvilCompression.DEFLATE,1);
                }
            }
            var body=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(body.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){throw new AssertionError("unexpected terrain edit");}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){throw new AssertionError("unexpected generation");}
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int n){throw new AssertionError();}
            public void sound(BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(0),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        physics.nativeGroundPosts(p->{throw new AssertionError("unexpected projectile receiver");});
        physics.nativeProjectileSplashSound(p->{throw new AssertionError("unexpected splash");});
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);o.bindBodySeeds(seeds,()->0L);
        o.activate(C);return o;
    }
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String bits(float d){return Integer.toUnsignedString(Float.floatToRawIntBits(d));}
    private static String bits(Vec3 p){return bits(p.x())+"\t"+bits(p.y())+"\t"+bits(p.z());}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static String snapshot(TicketedStockLevel level){
        var slots=level.residentReadHeldSlots();var raw=new ArrayList<String>();
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Long.toString(slots.get(i).key()):"8053347149716602");
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Byte.toString(slots.get(i).status()):"-1");
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Integer.toString(slots.get(i).held()):"0");
        var described=new ArrayList<String>();
        for(int i=0;i<4;i++){
            if(i>=slots.size()){described.add("none");continue;}
            var r=slots.get(i);var at=ChunkPos.unpack(r.key());described.add(at.x()+":"+at.z()+":"+r.status());
        }
        var pending=level.pendingResidentReadRows().stream().map(row->{var at=ChunkPos.unpack(row.key());return at.x()+":"+at.z()+"@"+row.level();}).toList();
        return "["+String.join(", ",raw)+"]\t"+"slots=["+String.join(",",described)+"] pending=["+String.join(",",pending)+"]";
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-snowball-missing-reads");
        boolean emit=args.length>0&&args[0].equals("--emit");List<String> expected;
        if(emit)expected=List.of();
        else try(var in=Objects.requireNonNull(StockSnowballMissingChunkReadsTest.class.getResourceAsStream("stock-snowball-missing-chunk-reads-source.tsv"))){
            expected=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
        }
        int lines=0,missing=0,cold=0;
        try{
            for(int i=0;i<CASES.length;i++){
                var a=CASES[i];var dir=root.resolve("body-"+i);var disk=new ItemEntityAnvil(dir.resolve("entities"));
                disk.initializeIfAbsent(C,List.of(row(a)),0,()->{});
                var ids=new AtomicInteger(1360);var seeds=new RegionCounters.Seeds(1785L,0);
                CompoundTag saved=null;
                for(int first=1;first<=a[7];first+=a[8]!=0?2:(int)a[7]){
                    int last=Math.min((int)a[7],first+(a[8]!=0?1:(int)a[7]-1));
                    var store=new Store(dir.resolve("terrain"));
                    try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(C)){
                        StockLocalBlockCommandOwnerTest.load(level,C);int reads=store.reads;var before=store.raw(C);
                        var o=owner(level,new ItemEntityAnvil(dir.resolve("entities")),ids,seeds);
                        if(saved!=null){
                            var b=o.snowballViews().getFirst();var f=saved.children();
                            check(vec(b.position()).equals(f.get("Pos"))&&vec(b.velocity()).equals(f.get("Motion")),"physical cold pose");
                            check(disk.read(C).entities().equals(List.of(saved)),"unchanged physical cold body");cold++;
                        }
                        for(int t=first;t<=last;t++){
                            o.tick(List.of(C),Map.of(C,1L),t,2);o.flush(t,()->{});
                            var b=o.snowballViews().getFirst();saved=new ItemEntityAnvil(dir.resolve("entities")).read(C).entities().getFirst();
                            var f=saved.children();
                            check(f.get("Pos").equals(vec(b.position()))&&f.get("Motion").equals(vec(b.velocity())),"actual physical snowball pose");
                            String actual=i+"\t"+t+"\t"+b.entity()+"\t"+bits(b.position())+"\t"+bits(b.velocity())+"\t"+
                                    bits(((DoubleTag)f.get("fall_distance")).value())+"\t"+bits(b.yaw())+"\t"+bits(b.pitch())+"\t"+
                                    o.bodyRandomState(ID).orElseThrow().seed()+"\t"+f.get("LeftOwner").equals(new ByteTag((byte)1))+"\t"+
                                    f.get("HasBeenShot").equals(new ByteTag((byte)1))+"\t0\t"+snapshot(level);
                            if(emit)System.out.println(actual);else check(actual.equals(expected.get(lines)),i+"/"+t+"\n"+actual+"\n"+expected.get(lines));
                            lines++;
                        }
                        check(store.reads==reads&&Arrays.equals(before,store.raw(C)),"source read eagerly loaded/changed terrain");
                        var pending=level.pendingResidentReadRows();var loading=level.residentReadHeldSlots().stream().filter(slot->slot.held()==2)
                                .map(slot->ChunkPos.unpack(slot.key())).distinct().toList();
                        for(var at:loading)check(!level.fullResident(at)&&!level.navigationChunkNow(at),"missing holder admitted before graph");
                        missing+=loading.size();hold.close();level.settleBetweenTicks();
                        for(var r:pending){var at=ChunkPos.unpack(r.key());check(level.hasReadTicket(at,33),"native UNKNOWN lost");StockLocalBlockCommandOwnerTest.load(level,at);}
                        for(var at:loading)check(level.navigationChunkNow(at)&&store.raw(at).length>0,"loading not observed actual physical FULL");
                        level.ageTickets(true);level.ageTickets(true);
                        for(var r:pending)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),33),"UNKNOWN expired");
                    }
                }
            }
            var dir=root.resolve("cross");var disk=new ItemEntityAnvil(dir.resolve("entities"));
            disk.initializeIfAbsent(C,List.of(row(new double[]{15.9,8.5,.6,0,0,1,0,1,0})),0,()->{});
            try(var level=TicketedStockReadinessTest.level(new Store(dir.resolve("terrain")));var hold=level.holdSpawn(C)){
                StockLocalBlockCommandOwnerTest.load(level,C);
                var o=owner(level,disk,new AtomicInteger(1360),new RegionCounters.Seeds(1785L,0));
                o.tick(List.of(C),Map.of(C,1L),1,2);o.flush(1,()->{});
                check(o.snowballViews().isEmpty()&&disk.read(C).entities().isEmpty(),"existing cross-unheld refusal");
                check(level.pendingResidentReadRows().isEmpty()&&!level.fullResident(new ChunkPos(1,0)),"refused destination acquired ticket");
            }
            for(String control:List.of("owner","opaque")){
                var base=root.resolve(control);var image=new ItemEntityAnvil(base.resolve("entities"));
                var source=new LinkedHashMap<>(row(CASES[0]).children());
                var savedRows=new ArrayList<CompoundTag>();
                if(control.equals("owner"))source.put("Owner",LiveItemEntities.uuidTag(new UUID(3242,83)));
                else savedRows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                        "UUID",LiveItemEntities.uuidTag(new UUID(3242,83)),"Pos",vec(new Vec3(8.5,80,8.5)),"Motion",vec(new Vec3(0,0,0)))));
                savedRows.add(new CompoundTag(source));image.initializeIfAbsent(C,savedRows,0,()->{});
                try(var level=TicketedStockReadinessTest.level(new Store(base.resolve("terrain")));var hold=level.holdSpawn(C)){
                    StockLocalBlockCommandOwnerTest.load(level,C);
                    var o=owner(level,image,new AtomicInteger(1360),new RegionCounters.Seeds(1785L,0));
                    o.tick(List.of(C),Map.of(C,1L),1,2);o.flush(1,()->{});
                    check(o.snowballViews().size()==1&&level.pendingResidentReadRows().isEmpty(),"new source or receiver authority "+control);
                    check(image.read(C).entities().size()==savedRows.size(),"physical refusal retained "+control);
                }
            }
            if(!emit)check(lines==expected.size()&&missing>20&&cold==6,"native coverage "+lines+"/"+missing+"/"+cold);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        if(!emit)System.out.println(lines+" native direct projectile frames, "+missing+" ordered missing UNKNOWN receipts, "+cold+" actual physical cold continuations, cross-holder/owner/opaque refusals");
    }
}
