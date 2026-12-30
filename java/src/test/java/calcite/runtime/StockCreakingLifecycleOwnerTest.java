package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Physical held heart and saved canonical NoAI root against actual native Entities.tick_next. */
public final class StockCreakingLifecycleOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos HOME=new BlockPos(9,64,8);
    private static final UUID ID=new UUID(1741,1),OTHER=new UUID(1741,999);

    private static void eq(Object actual,Object expected,String message){
        if(!Objects.equals(actual,expected))throw new AssertionError(message+": "+actual+" != "+expected);
    }
    private static ListTag motion(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static CompoundTag initial(int route,boolean silent){
        var f=new LinkedHashMap<String,Tag>(StockCreakingOrphanDeathTest.row(HOME).children());
        f.put("Motion",motion(.002,-.003,.006));
        if(silent)f.put("Silent",new ByteTag((byte)1));
        if(route==2){f.put("Health",new FloatTag(0));f.put("DeathTime",new ShortTag((short)7));}
        return new CompoundTag(f);
    }
    private static Map<String,List<String[]>> oracle()throws IOException{
        var rows=new LinkedHashMap<String,List<String[]>>();
        try(var in=StockCreakingLifecycleOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-creaking-lifecycle-native.tsv")){
            if(in==null)throw new IOException("missing pinned native trace");
            try(var reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8))){
                for(String line;(line=reader.readLine())!=null;){
                    var s=line.split(" ");int count=Boolean.parseBoolean(s[8])?17:11;
                    eq(s.length,count,"native columns");
                    rows.computeIfAbsent(s[0]+"/"+s[1],ignored->new ArrayList<>()).add(s);
                }
            }
        }return rows;
    }
    // Test-only source mutation through the existing held terrain writer:
    // change only the named home slot's saved UUID; reload its physical image.
    private static void heart(TicketedStockLevel level,StockSavedCreakingHomeTest.Store store,boolean on)throws Exception{
        var full=level.full(COL).orElseThrow();var doc=full.document();
        var rows=(ListTag)doc.tag().children().get("block_entities");var next=new ArrayList<Tag>(rows.elements());
        var goal=LiveItemEntities.uuidTag(on?ID:OTHER);int found=0;
        for(int i=0;i<next.size();i++){
            var row=(CompoundTag)next.get(i);
            if(!new IntTag(HOME.x()).equals(row.children().get("x"))||!new IntTag(HOME.y()).equals(row.children().get("y"))
                    ||!new IntTag(HOME.z()).equals(row.children().get("z")))continue;
            found++;
            var f=new LinkedHashMap<>(row.children());f.put("creaking",goal);next.set(i,new CompoundTag(f));
        }
        eq(found,1,"one held home");
        var list=new ListTag(10,next);
        if(!list.equals(rows)){
            var f=new LinkedHashMap<>(doc.tag().children());f.put("block_entities",list);
            level.save(COL,new FreshStockLighting.Full(full.packet(),full.ticks(),doc.withTag(new CompoundTag(f))));
        }
        eq(store.read(COL).orElseThrow().tag().children().get("block_entities"),list,"cold heart owner");
    }
    private static int route(TicketedStockLevel level,StockSavedCreakingHomeTest.Store store,Path root,List<String[]> rows)throws Exception{
        int route=Integer.parseInt(rows.getFirst()[0]);boolean silent=Boolean.parseBoolean(rows.getFirst()[1]);
        var input=initial(route,silent);var disk=new ItemEntityAnvil(root);
        disk.initializeIfAbsent(COL,List.of(input),0,()->{});
        var ids=new AtomicInteger();var sounds=new AtomicInteger();
        var owner=StockCreakingProtectedIdleTest.owner(level,disk,ids,sounds);int soundCount=0,frames=0;
        var demand=List.copyOf(level.fullDemand());
        for(var s:rows){
            int t=Integer.parseInt(s[2]),entity=Integer.parseInt(s[3]);
            boolean match=Boolean.parseBoolean(s[4]),peaceful=Boolean.parseBoolean(s[5]),listed=Boolean.parseBoolean(s[6]),
                    active=Boolean.parseBoolean(s[7]),exists=Boolean.parseBoolean(s[8]);
            if(entity!=ids.get()){
                owner.unload(COL);disk=new ItemEntityAnvil(root);owner=StockCreakingProtectedIdleTest.owner(level,disk,ids,sounds);
            }
            eq(ids.get(),entity,"native constructor count");
            heart(level,store,match);
            var ticking=active?List.of(COL):List.<ChunkPos>of();var listing=listed?Map.of(COL,1L):Map.<ChunkPos,Long>of();
            // A stale listing cannot retire a body in peaceful.
            if(t==1&&peaceful){
                var cut=owner.prepareResidents(ticking,listing);
                eq(owner.tickPrepared(cut,ticking,Map.of(COL,999L),t,0),false,"stale peaceful cut");
                eq(disk.read(COL).entities(),List.of(input),"stale persistent source");
            }
            owner.tick(ticking,listing,t,peaceful?0:2);owner.flush(t,()->{});frames++;
            var physical=new ItemEntityAnvil(root).read(COL).entities();
            var before=owner.savedCreakingRandomState(ID);
            if(exists){
                var f=new LinkedHashMap<>(input.children());
                f.put("Health",new FloatTag(Float.intBitsToFloat(Integer.parseInt(s[11]))));
                f.put("DeathTime",new ShortTag(Short.parseShort(s[12])));
                f.put("Motion",motion(Double.longBitsToDouble(Long.parseUnsignedLong(s[13])),
                        Double.longBitsToDouble(Long.parseUnsignedLong(s[14])),Double.longBitsToDouble(Long.parseUnsignedLong(s[15]))));
                eq(physical,List.of(new CompoundTag(f)),"native full saved body "+route+"/"+t);
                eq(before.orElseThrow().seed(),Long.parseUnsignedLong(s[16]),"native private random "+route+"/"+t);
            }else{
                eq(physical,List.of(),"terminal sidecar");eq(before,Optional.empty(),"retired private owner");
                // Native ordinary event60 has no audience in this headless owner;
                // checkDespawn is silent, including when DeathTime was nonzero.
                eq(Integer.parseInt(s[9]),peaceful?0:1,"native terminal reason");
            }
            soundCount+=Integer.parseInt(s[10]);eq(sounds.get(),soundCount,"level sound seeds");
            eq(owner.views().isEmpty()&&owner.mobViews().isEmpty(),true,"no new actor/drop");
        }
        eq(List.copyOf(level.fullDemand()),demand,"no new ticket");
        owner.unload(COL);var cold=StockCreakingProtectedIdleTest.owner(level,new ItemEntityAnvil(root),ids,sounds);
        eq(cold.savedCreakingRandomState(ID),Optional.empty(),"terminal stays absent after reopen");
        return frames;
    }
    private static void refusedPeaceful(TicketedStockLevel level,Path root,String kind)throws Exception{
        var r=initial(0,false);var f=new LinkedHashMap<>(r.children());
        if(kind.equals("unheld home"))f.put("home_pos",new IntArrayTag(new int[]{24,64,8}));
        if(kind.equals("active ai"))f.remove("NoAI");
        var rows=new ArrayList<CompoundTag>();rows.add(new CompoundTag(f));
        if(kind.equals("mixed root"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                "UUID",LiveItemEntities.uuidTag(new UUID(1741,2)),"Pos",r.children().get("Pos"))));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,rows,0,()->{});
        var ids=new AtomicInteger();var sounds=new AtomicInteger();
        var owner=StockCreakingProtectedIdleTest.owner(level,disk,ids,sounds);
        if(kind.equals("stale sidecar")){
            var replacement=new LinkedHashMap<>(r.children());replacement.put("Silent",new ByteTag((byte)1));
            rows.set(0,new CompoundTag(replacement));disk.write(Map.of(COL,disk.read(COL)),Map.of(COL,rows),1,()->{});
        }
        var before=owner.savedCreakingRandomState(ID);
        for(int t=1;t<=2;t++)owner.tick(t==1?List.of():List.of(COL),Map.of(COL,1L),t,0);
        owner.flush(2,()->{});eq(new ItemEntityAnvil(root).read(COL).entities(),rows,kind+" peaceful refuses");
        eq(owner.savedCreakingRandomState(ID),before,kind+" stream unchanged");eq(sounds.get(),0,kind+" no sound");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("creaking-lifecycle");int frames=0;var cases=oracle();eq(cases.size(),14,"routes");
        try{
            var store=new StockSavedCreakingHomeTest.Store(root.resolve("terrain"));
            try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
                level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
                for(var rows:cases.values())frames+=route(level,store,root.resolve(rows.getFirst()[0]+"-"+rows.getFirst()[1]),rows);
                for(String control:List.of("unheld home","mixed root","active ai","stale sidecar"))refusedPeaceful(level,root.resolve(control),control);
            }
            eq(frames,156,"native frames");System.out.println("14 physical creaking lifecycles, 156 native frames: restored hearts, cold ordinary deaths and peaceful listed disposal, exact sidecars/private RNG");
        }finally{try(var f=Files.walk(root)){for(var p:f.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
