package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayStatsPackets;
import calcite.world.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual held stock birth receipt and verified stat owner, independent of criteria/plugin events. */
public final class ResidentBirthStatisticTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID A=new UUID(1806,1),B=new UUID(1806,2),MOTHER=new UUID(1806,100),PARTNER=new UUID(1806,101);
    private static final String OVERWORLD="minecraft:overworld",DEEP="fixture:deep";
    private static final String CUSTOM="minecraft:custom",ANIMALS="minecraft:animals_bred";
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static UUID cause(int code){return code==0?null:new UUID(1806,code);}
    private static CompoundTag cow(UUID id,UUID cause,boolean first){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:cow"));f.put("UUID",LiveItemEntities.uuidTag(id));
        f.put("Pos",vec(first?6.5:8.5,64,8.5));f.put("Motion",vec(0,0,0));
        f.put("NoAI",new ByteTag((byte)(first?0:1)));f.put("NoGravity",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("Age",new IntTag(0));f.put("InLove",new IntTag(600));f.put("Health",new FloatTag(10));
        if(cause!=null)f.put("LoveCause",LiveItemEntities.uuidTag(cause));
        return new CompoundTag(f);
    }
    private record Peer(UUID verified,String dimension,boolean playing,boolean removed,PlayerStatistics stats,StockPlayInventoryOwner inventory){
        static Peer make(UUID id,String dim,boolean playing,boolean removed,int base)throws Exception{
            var stats=new PlayerStatistics(false);stats.set(CUSTOM,ANIMALS,base);stats.takeAward();
            var inventory=new StockPlayInventoryOwner(null,0,()->true);inventory.bindStatistics(stats);
            return new Peer(id,dim,playing,removed,stats,inventory);
        }
        boolean award(UUID id){return StockBreedingStatistics.awardIfPresent(id,verified,playing,!removed,inventory);}
        int count(){return stats.value(CUSTOM,ANIMALS);}
        void expect(int base,int increment){
            eq(count(),base+increment);
            eq(stats.takeAward().stats(),increment==0?List.of():List.of(new PlayStatsPackets.Stat(PlayStatsPackets.Kind.CUSTOM,34,base+increment)));
        }
    }
    private static void route(StockBreedingStatistics.Parents receipt,Peer a,Peer b){
        // Same verified recipient predicate as the prepared cohort, with
        // fixture-controlled presence/crossing rather than real client login.
        receipt.deliver(id->a.award(id)||b.award(id));
    }
    private static void bind(LiveItemEntities o,Peer a,Peer b,List<StockBreedingStatistics.Parents> seen,boolean old)throws Exception{
        java.util.function.Consumer<StockBreedingStatistics.Parents> sink=receipt->{seen.add(receipt);route(receipt,a,b);};
        if(old){
            // The old owner has no receipt binding. Still perform the
            // real held birth and check actual statistics, not just a
            // missing diagnostic/method.
            try{LiveItemEntities.class.getDeclaredMethod("bindBreedingStatistics",java.util.function.Consumer.class).invoke(o,sink);}
            catch(NoSuchMethodException absent){ /* old owner */ }
        }else o.bindBreedingStatistics(sink);
    }
    private static void breed(LiveItemEntities o,Peer a,Peer b,boolean cancelled)throws Exception{
        if(cancelled)o.breedingSpawn(event->false);
        int beforeA=a.count(),beforeB=b.count();
        for(int t=1;t<=58;t++){
            o.tick(List.of(COL),Map.of(COL,1L),t,2);
            eq(o.mobViews().size(),2);eq(a.count(),beforeA);eq(b.count(),beforeB);
        }
        o.tick(List.of(COL),Map.of(COL,1L),59,2);
        eq(o.mobViews().size(),cancelled?2:3);
        if(!cancelled)eq(o.mobViews().stream().filter(LiveResidentMobs.View::baby).count(),1L);
        for(int t=60;t<=64;t++)o.tick(List.of(COL),Map.of(COL,1L),t,2);
    }
    private static void run(TicketedStockLevel level,Path root,String[] nativeRow,boolean cancelled,boolean old)throws Exception{
        Files.createDirectories(root);var disk=new ItemEntityAnvil(root.resolve("entities"));
        UUID own=cause(Integer.parseInt(nativeRow[1])),partner=cause(Integer.parseInt(nativeRow[2]));
        disk.initializeIfAbsent(COL,List.of(cow(MOTHER,own,true),cow(PARTNER,partner,false)),0,()->{});
        var a=Peer.make(A,DEEP,nativeRow[3].equals("1"),nativeRow[4].equals("1"),7);
        var b=Peer.make(B,OVERWORLD,nativeRow[5].equals("1"),nativeRow[6].equals("1"),13);
        var o=ResidentWaterFallTest.residents(level,disk,false);var seen=new ArrayList<StockBreedingStatistics.Parents>();
        bind(o,a,b,seen,old);breed(o,a,b,cancelled);
        int da=cancelled?0:Integer.parseInt(nativeRow[7]),db=cancelled?0:Integer.parseInt(nativeRow[8]);
        a.expect(7,da);b.expect(13,db);
        if(old)return;
        eq(seen,cancelled||own==null&&partner==null?List.of():List.of(new StockBreedingStatistics.Parents(own,partner)));
        o.flush(64,()->{});eq(disk.read(COL).entities().size(),cancelled?2:3);
        var statsFiles=new PlayerStatisticsFiles(root);
        statsFiles.save(A,a.stats());statsFiles.save(B,b.stats());
        eq(statsFiles.load(A,false).orElseThrow().value(CUSTOM,ANIMALS),7+da);
        eq(statsFiles.load(B,false).orElseThrow().value(CUSTOM,ANIMALS),13+db);
        var again=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(root.resolve("entities")),false);
        bind(again,a,b,seen,false);
        for(int t=65;t<=70;t++)again.tick(List.of(COL),Map.of(COL,1L),t,2);
        a.expect(7+da,0);b.expect(13+db,0);
        eq(again.mobViews().size(),cancelled?2:3);
    }
    private static void seedTerrain(Path root,String dimension,int minY)throws Exception{
        var dir=root.resolve("dimensions/"+dimension.replace(':','/')+"/region");
        for(int z=-2;z<=2;z++)for(int x=-2;x<=2;x++){
            var pos=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(pos,minY>>4);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(dir,pos.regionX(),pos.regionZ(),false)){
                doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,77);
            }
        }
    }
    private static TicketedStockWorld.MultiDimension world(Path root,SavedWorldStart save)throws Exception{
        var tag=(CompoundTag)NbtCodec.readCompressedNamed(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")),NbtCodec.DEFAULT_LIMITS).tag();
        var settings=(CompoundTag)tag.children().get("data");
        var specs=List.of(OVERWORLD,DEEP).stream().map(dim->new TicketedStockWorld.Spec(dim,settings,SavedChunkTicks.stockOwner(),
                pos->{throw new AssertionError("unexpected generation "+pos);},owner->new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("not a block tick");}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("not a fluid tick");}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long age){}
                },2,2,dim.equals(OVERWORLD),1,1,()->false,t->{throw new AssertionError("not a function tick");})).toList();
        return new TicketedStockWorld.MultiDimension(save,specs);
    }
    private static void install(TicketedStockLevel level)throws Exception{
        long stop=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
        do{
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);level.promoteWaitingBodies();
            if(level.fullResident(COL))return;
            Thread.sleep(1);
        }while(System.nanoTime()<stop);
        throw new AssertionError("actual FULL owner not installed");
    }
    private static void levels(Path root)throws Exception{
        Files.createDirectory(root);SavedWorldStartTest.setUp(root);
        seedTerrain(root,OVERWORLD,-64);seedTerrain(root,DEEP,0);
        var first=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
        var second=new ItemEntityAnvil(root.resolve("dimensions/fixture/deep/entities"));
        first.initializeIfAbsent(COL,List.of(cow(MOTHER,A,true),cow(PARTNER,B,false)),0,()->{});
        second.initializeIfAbsent(COL,List.of(cow(MOTHER,B,true),cow(PARTNER,A,false)),0,()->{});
        try(var save=SavedWorldStart.open(root);var world=world(root,save)){
            world.bindItems(save,new StockEntityIds());
            var a=Peer.make(A,DEEP,true,false,7);var b=Peer.make(B,OVERWORLD,true,false,13);
            var seen=new ArrayList<StockBreedingStatistics.Parents>();
            // The actual multi-dimension world binding visits both item
            // owners. Birth in each realm can credit the opposite one.
            world.bindStockBreedingStatistics(receipt->{seen.add(receipt);route(receipt,a,b);});
            try(var over=world.level(OVERWORLD).holdSpawn(COL);var deep=world.level(DEEP).holdSpawn(COL)){
                install(world.level(OVERWORLD));install(world.level(DEEP));
                var one=world.liveItems(OVERWORLD).orElseThrow();var two=world.liveItems(DEEP).orElseThrow();
                one.activate(COL);two.activate(COL);
                // The global allocator gives first mother odd ID, second
                // mother odd ID as well (two loaded parents in each realm).
                breed(one,a,b,false);a.expect(7,1);b.expect(13,0);
                breed(two,a,b,false);a.expect(8,0);b.expect(13,1);
                eq(seen,List.of(new StockBreedingStatistics.Parents(A,B),new StockBreedingStatistics.Parents(B,A)));
                world.checkpointEntities();
                check(first.read(COL).entities().stream().anyMatch(r->r.children().get("Age") instanceof IntTag age&&age.value()<0),"missing physical first child");
                check(second.read(COL).entities().stream().anyMatch(r->r.children().get("Age") instanceof IntTag age&&age.value()<0),"missing physical second child");
            }
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> expected;
        try(var in=Objects.requireNonNull(ResidentBirthStatisticTest.class.getResourceAsStream("resident-birth-stat-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            expected=r.lines().toList();
        }
        eq(expected.size(),11);var tmp=Files.createTempDirectory("resident-birth-stat");
        try{
            boolean old=args.length>0;
            try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
                level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
                for(int i=0;i<(old?1:expected.size());i++)run(level,tmp.resolve("case-"+i),expected.get(i).split("\\|"),false,old);
                if(!old)run(level,tmp.resolve("cancelled"),expected.getFirst().split("\\|"),true,false);
            }
            if(args.length>0&&old)return;
            levels(tmp.resolve("cohort-world"));
            // Missing stats owner does not confer a different cause or
            // allow an unverified identity to award this statistic.
            var recipient=Peer.make(B,OVERWORLD,true,false,13);
            check(new StockBreedingStatistics.Parents(A,B).deliver(id->StockBreedingStatistics.awardIfPresent(id,A,true,true,null)||recipient.award(id)),"playing preferred cause lost");
            recipient.expect(13,0);
            eq(StockBreedingStatistics.awardIfPresent(A,B,true,true,recipient.inventory()),false);
            recipient.expect(13,0);
            System.out.println("ResidentBirthStatisticTest: 11 native cause decisions, 12 held lifecycle scenes including cancelled birth, exact custom stat packets/files and no duplicate after reopen; 2 actual owned world dimensions");
        }finally{try(var p=Files.walk(tmp)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
