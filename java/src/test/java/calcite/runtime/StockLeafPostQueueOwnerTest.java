package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Physical held FULL queue handoff against the original native post_process,
 * Shapes/Level.new_tick/LevelTicks source adapter. No actual native Level claim. */
public final class StockLeafPostQueueOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0);
    private static final long TIME=100;
    private static final int[][] NEIGHBORS={{-1,0,0},{1,0,0},{0,-1,0},{0,1,0},{0,0,-1},{0,0,1}};
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final int AIR=s("air"),LOG=s("oak_log");
    private static final List<BlockPos> MARK_A=List.of(p(4,4),p(8,4),p(12,4),p(4,8),p(8,4));
    private static final List<BlockPos> MARK_B=List.of(p(20,4),p(24,4),p(28,4));
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final SavedChunkTicks.Queues INITIAL_A=new SavedChunkTicks.Queues(List.of(new Saved(s("oak_leaves"),p(4,4),3,0)),List.of());
    private static final SavedChunkTicks.Queues INITIAL_B=new SavedChunkTicks.Queues(List.of(new Saved(s("oak_leaves"),p(20,4),1,0)),List.of());
    private static BlockPos p(int x,int z){return new BlockPos(x,64,z);}
    private static int s(String name){return BlockStateSyntax.parse(R,name,false).state();}
    private static int leaf(String name,int d){return s(name+"[distance="+d+",waterlogged=false]");}
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void check(boolean yes,String label){if(!yes)throw new AssertionError(label);}
    private static TicketSavedData.Restored ticket(ChunkPos at,Type type,int level){return new TicketSavedData.Restored(at,new Ticket(type,level));}
    private static Path region(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static ChunkNbtDocument read(Path root,ChunkPos at)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(region(root),at.regionX(),at.regionZ())){return ChunkNbtDocument.readFrom(file,at).orElseThrow();}
    }
    private static void write(Path root,ChunkNbtDocument doc)throws Exception{
        var at=doc.position();try(var file=AnvilRegionFile.open(region(root),at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
    }
    private static Map<BlockPos,Integer> cells(){
        var out=new LinkedHashMap<BlockPos,Integer>();
        out.put(p(4,4),leaf("oak_leaves",7));out.put(p(8,4),leaf("birch_leaves",2));out.put(p(7,4),leaf("oak_leaves",1));
        out.put(p(12,4),leaf("oak_leaves",1));for(var d:NEIGHBORS)out.put(p(12,4).offset(d[0],d[1],d[2]),LOG);
        out.put(p(4,8),leaf("spruce_leaves",4));out.put(p(4,7),LOG);
        out.put(p(20,4),leaf("spruce_leaves",7));out.put(p(24,4),leaf("cherry_leaves",2));out.put(p(24,3),leaf("oak_leaves",1));
        out.put(p(28,4),leaf("birch_leaves",1));for(var d:NEIGHBORS)out.put(p(28,4).offset(d[0],d[1],d[2]),LOG);
        return out;
    }
    private static ChunkNbtDocument document(ChunkPos at,Map<BlockPos,Integer> cells,List<BlockPos> marks,SavedChunkTicks.Queues rows){
        var plains=new RuntimePalette(RuntimePalette.Kind.BIOMES,R.biomes().size(),R.biomes().decode(new StringTag("minecraft:plains")));
        var sections=new ArrayList<Tag>();var post=new ArrayList<Tag>();
        for(int y=-5;y<=20;y++){
            var row=ChunkSectionNbt.create(y).withLight(true,new NibbleLayer(15)).withLight(false,new NibbleLayer(0));
            if(y>=-4&&y<20){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR);
                for(var cell:cells.entrySet()){
                    var p=cell.getKey();
                    if(p.chunk().x()==at.x()&&p.chunk().z()==at.z()&&(p.y()>>4)==y)palette.set(p.x()&15,p.y()&15,p.z()&15,cell.getValue());
                }
                row=row.withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withPalette(RuntimePalette.Kind.BIOMES,R.biomes(),plains);
                var packed=new ArrayList<Tag>();
                for(var p:marks)if((p.y()>>4)==y)packed.add(new ShortTag((short)((p.x()&15)|((p.y()&15)<<4)|((p.z()&15)<<8))));
                post.add(new ListTag(packed.isEmpty()?0:2,packed));
            }
            sections.add(row.tag());
        }
        var doc=ChunkNbtDocument.createFull(at,-4);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("sections",new ListTag(10,sections));fields.put("PostProcessing",new ListTag(9,post));
        fields.put("isLightOn",new ByteTag((byte)1));fields.putAll(TICKS.pack(TIME,rows).children());
        return doc.withTag(new CompoundTag(fields));
    }
    private static void seed(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);var meta=LevelDatFile.readCurrent(root);
        LevelDatFile.saveCurrent(root,new LevelData(meta.name(),meta.gameType(),meta.difficulty(),meta.allowCommands(),TIME,meta.spawn(),
                meta.initialized(),meta.brands(),meta.modded(),meta.removedFeatures(),meta.versionHistory(),meta.player(),meta.packs(),meta.features()),20000);
        Files.createDirectories(region(root));var cells=cells();
        for(int x=-1;x<=2;x++)for(int z=-1;z<=1;z++){
            var at=new ChunkPos(x,z);write(root,document(at,cells,at.equals(A)?MARK_A:at.equals(B)?MARK_B:List.of(),
                    at.equals(A)?INITIAL_A:at.equals(B)?INITIAL_B:EMPTY));
        }
    }
    private static TicketedStockWorld.Spec spec(Path root,StockFluidFacts facts)throws IOException{
        return new TicketedStockWorld.Spec(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,
                at->{throw new AssertionError("local held fixture attempted generation "+at);},w->{
                    var hooks=new LiveSimulationHooks(w,true,MovementShapeCatalog.builtin(),facts,TICKS,
                            name->R.blockStates().decode(new StringTag(name)),family->family==1||family==2?family:0,
                            1,2,false,true,false,new Random(42),new LiveFluidWorld.Effects(){
                                public void destroyWithDrops(BlockPos at,int limit){throw new AssertionError("drop");}
                                public void event(BlockPos at,int type,int data){throw new AssertionError("event");}
                                public void sound(BlockPos at,String key){throw new AssertionError("sound");}
                                public void blockChanged(BlockPos at){}
                            },edit->{check(edit.block()==null,"scheduled-only post mark published block");});
                    hooks.bindStockDryLeafPostQueue();return hooks;
                },2,2,true,1,1,()->false,ignored->{});
    }
    private record Native(Map<String,List<String[]>> rows){
        List<Saved> pack(String name){
            return rows.get(name).stream().map(r->new Saved(kind(r),pos(r),Integer.parseInt(r[5]),Integer.parseInt(r[6]))).toList();
        }
        List<Tick> ticks(String name){
            return rows.get(name).stream().map(r->new Tick(kind(r),pos(r),Long.parseLong(r[5]),Integer.parseInt(r[6]),Long.parseLong(r[7]))).toList();
        }
        private static int kind(String[] r){return R.blockStates().decode(new StringTag(R.blockName(Integer.parseInt(r[1]))));}
        private static BlockPos pos(String[] r){return new BlockPos(Integer.parseInt(r[2]),Integer.parseInt(r[3]),Integer.parseInt(r[4]));}
        long order(){return Long.parseLong(rows.get("order").getFirst()[1]);}
    }
    private static Native witness()throws Exception{
        var rows=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockLeafPostQueueOwnerTest.class.getResourceAsStream("stock-leaf-post-queue-native.tsv"));
            var reader=new BufferedReader(new InputStreamReader(in))){
            for(String line;(line=reader.readLine())!=null;){
                var split=line.split("\t");rows.computeIfAbsent(split[0],key->new ArrayList<>()).add(split);
            }
        }
        return new Native(rows);
    }
    private static List<Tick> sort(List<Tick> ticks){return ticks.stream().sorted(Comparator.comparingLong(Tick::order)).toList();}
    private static List<Tick> actual(TicketedStockSimulation sim,ChunkPos at)throws Exception{
        int x=at.x()<<4,z=at.z()<<4;
        return sim.cloneBlockTickCut(new BlockPos(x,-64,z),new BlockPos(x+15,319,z+15),0,0,0).orElseThrow();
    }
    private static void packed(Path root,ChunkPos at,List<Saved> expected)throws Exception{
        var doc=read(root,at);check(!SavedPostProcessing.hasMarks(doc),"dry marks not cleared "+at);
        var want=new SavedChunkTicks.Queues(expected,List.of());eq(want,TICKS.read(at,doc.tag()));
        eq(TICKS.pack(TIME,want).children().get("block_ticks"),doc.tag().children().get("block_ticks"));
        eq(new LongTag(TIME),doc.tag().children().get("LastUpdate"));
    }
    private static void planControls()throws Exception{
        var cells=cells();var src=document(A,cells,MARK_A,INITIAL_A);
        var plan=StockDryLeafPostMarks.prepare(src,SavedChunkFeed.decodeStock(src,BOUNDS).world()).orElseThrow();
        eq(22,plan.calls().size());
        for(var pair:List.of(Map.entry(p(4,4),s("oak_leaves[distance=7,waterlogged=true]")),
                Map.entry(p(4,3),s("oak_leaves[distance=7,waterlogged=true]")),Map.entry(p(4,4),s("stone")),
                Map.entry(p(4,3),s("moving_piston")))){
            var mixed=new LinkedHashMap<>(cells);mixed.put(pair.getKey(),pair.getValue());
            var doc=document(A,mixed,MARK_A,INITIAL_A);
            check(StockDryLeafPostMarks.prepare(doc,SavedChunkFeed.decodeStock(doc,BOUNDS).world()).isEmpty(),"unsupported control "+pair);
        }
        var edge=new LinkedHashMap<>(cells);edge.put(p(0,4),leaf("oak_leaves",7));var edgeDoc=document(A,edge,List.of(p(0,4)),INITIAL_A);
        check(StockDryLeafPostMarks.prepare(edgeDoc,SavedChunkFeed.decodeStock(edgeDoc,BOUNDS).world()).isEmpty(),"unheld seam");
    }
    private static void staleGuard(Path root,StockFluidFacts facts)throws Exception{
        Files.createDirectories(root);seed(root);byte[] changed;
        var pregen=new ArrayList<TicketSavedData.Restored>();
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)pregen.add(ticket(new ChunkPos(x,z),Type.PREGEN,33));
        try(var save=SavedWorldStart.open(root)){
            var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec(root,facts)));
            var level=owner.level(DIM);var sim=owner.simulation(DIM);var world=owner.liveHooks(DIM).orElseThrow().world();
            try{
                level.restoreTickets(pregen);for(var row:pregen)StockLocalBlockCommandOwnerTest.load(level,row.position());
                sim.tickAt(false,TIME,0);eq(0L,world.nextScheduledOrder());
                // Valid but different physical current source. No malformed or
                // unsupported data, no change to the held queue or mark list.
                var original=read(root,A);var fields=new LinkedHashMap<>(original.tag().children());
                fields.put("InhabitedTime",new LongTag(1));var newer=original.withTag(new CompoundTag(fields));
                write(root,newer);changed=read(root,A).bytes();
                level.restoreTickets(List.of(ticket(A,Type.ENDER_PEARL,32)));
                check(level.blocksTicking(A),"stale guard never reached real readiness");
                boolean refused=false;
                try{sim.tickAt(false,TIME,0);}catch(IOException|UncheckedIOException expected){refused=true;}
                check(refused,"stale physical source accepted");
                eq(0L,world.nextScheduledOrder());check(Arrays.equals(changed,read(root,A).bytes()),"stale source changed");
                check(SavedPostProcessing.hasMarks(read(root,A)),"stale marks lost");
                eq(INITIAL_A,TICKS.read(A,read(root,A).tag()));
            }finally{
                try{owner.close();}catch(IOException|UncheckedIOException expected){/* built-in same stale CAS remains owned */}
            }
        }
        check(Arrays.equals(changed,read(root,A).bytes()),"stale physical source overwritten during close");
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");return;}
        var facts=StockFluidFacts.open(Path.of(path));var nativeRows=witness();planControls();
        var root=Files.createTempDirectory("stock-leaf-post-queue");
        try{
            seed(root);var halo=new LinkedHashMap<ChunkPos,byte[]>();var pregen=new ArrayList<TicketSavedData.Restored>();
            for(int x=-1;x<=2;x++)for(int z=-1;z<=1;z++){
                var at=new ChunkPos(x,z);pregen.add(ticket(at,Type.PREGEN,33));if(!at.equals(A)&&!at.equals(B))halo.put(at,read(root,at).bytes());
            }
            byte[] afterA,afterB;
            try(var save=SavedWorldStart.open(root);var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec(root,facts)))){
                var level=owner.level(DIM);var sim=owner.simulation(DIM);var world=owner.liveHooks(DIM).orElseThrow().world();
                eq(TIME,owner.gameTime());
                level.restoreTickets(pregen);
                for(var row:pregen)StockLocalBlockCommandOwnerTest.load(level,row.position());
                sim.tickAt(false,TIME,0);
                check(!level.blocksTicking(A)&&!level.blocksTicking(B),"PREGEN-only source ran early");
                check(SavedPostProcessing.hasMarks(read(root,A))&&SavedPostProcessing.hasMarks(read(root,B)),"marks cleared before readiness");
                eq(INITIAL_A,TICKS.read(A,read(root,A).tag()));eq(INITIAL_B,TICKS.read(B,read(root,B).tag()));
                var prior=nativeRows.ticks("prior").getFirst();
                world.scheduleBlockAt(prior.kind(),prior.position(),prior.trigger(),prior.priority());eq(1L,world.nextScheduledOrder());
                level.restoreTickets(List.of(ticket(A,Type.ENDER_PEARL,32)));
                check(level.blocksTicking(A)&&!level.blocksTicking(B),"A-only block readiness");
                sim.tickAt(false,TIME,0);
                packed(root,A,nativeRows.pack("pack_a"));eq(23L,world.nextScheduledOrder());
                eq(sort(nativeRows.ticks("live_a")),sort(actual(sim,A)));
                check(SavedPostProcessing.hasMarks(read(root,B)),"unadmitted B post-mark ran early");
                level.restoreTickets(List.of(ticket(B,Type.ENDER_PEARL,32)));
                check(level.blocksTicking(B),"B readiness");sim.tickAt(false,TIME,0);
                packed(root,B,nativeRows.pack("pack_b"));eq(nativeRows.order(),world.nextScheduledOrder());
                var liveA=actual(sim,A);var liveB=actual(sim,B);eq(sort(nativeRows.ticks("live_a")),sort(liveA));
                eq(sort(nativeRows.ticks("live_b")),sort(liveB));
                // Native due selection on the actual owner's admitted live cut.
                // This independent collector does not mutate the running world.
                var queue=new ScheduledBlockTicks();for(var col:List.of(A,B))queue.register(new BlockPos.ChunkPos(col.x(),col.z()),List.of());
                for(var t:liveA)check(queue.schedule(t),"A live source refused");for(var t:liveB)check(queue.schedule(t),"B live source refused");
                eq(nativeRows.ticks("due"),queue.collectReady(101,99,ignored->true).stream().map(ScheduledBlockTicks.Owned::tick).toList());
                sim.tickAt(false,TIME,0);eq(nativeRows.order(),world.nextScheduledOrder());
                for(var row:halo.entrySet())check(Arrays.equals(row.getValue(),read(root,row.getKey()).bytes()),"read-only halo changed "+row.getKey());
                for(var cell:cells().entrySet())eq(cell.getValue(),world.state(cell.getKey()).orElseThrow());
                afterA=read(root,A).bytes();afterB=read(root,B).bytes();
            }
            try(var save=SavedWorldStart.open(root)){
                var storage=save.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                for(var at:List.of(A,B)){
                    var doc=storage.load(at).orElseThrow().document();
                    check(Arrays.equals(at.equals(A)?afterA:afterB,doc.bytes()),"cold native queue pack changed "+at);
                    packed(root,at,nativeRows.pack(at.equals(A)?"pack_a":"pack_b"));
                }
            }
            staleGuard(root.resolve("stale"),facts);
            System.out.println("native dry post-mark queue: 8 marks, "+nativeRows.ticks("call").size()+" original new_tick invocations, 7 pending/live rows, "+nativeRows.ticks("due").size()+" exact due-order rows, 2 physical FULL columns, "+halo.size()+" unchanged physical neighboring columns, no early/repeated schedule, cold packs exact, stale physical CAS refused before any scheduling");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
