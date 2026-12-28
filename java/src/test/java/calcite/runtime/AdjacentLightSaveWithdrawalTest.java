package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

/** CAL-3084: real saved FULL light at a roof/glowstone seam, no packet retention. */
public final class AdjacentLightSaveWithdrawalTest {
    private static final String DIM="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos ROOF=new ChunkPos(100,100),GLOW=new ChunkPos(101,100);
    private static final int GLOW_Y=72,ROOF_Y=160,SECTION=GLOW_Y>>4,INDEX=SECTION+5;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=REG.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int GLOWSTONE=REG.blockStates().decode(new StringTag("minecraft:glowstone"));
    private enum Mode { ROOF_FIRST, NEIGHBOR_FIRST, SKY_EDIT, FAR_EDIT, NEIGHBOR_RETURN, ORDINARY_REMOVE }

    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("calcite-adjacent-save-light");
        try{
            var control=trial(Files.createDirectory(root.resolve("roof-first")),Mode.ROOF_FIRST);
            var actual=trial(Files.createDirectory(root.resolve("neighbor-first")),Mode.NEIGHBOR_FIRST);
            check(Arrays.equals(control.bytes(),actual.bytes()),"Anvil save depends on which neighbor went first");
            trial(Files.createDirectory(root.resolve("sky-edit")),Mode.SKY_EDIT);
            trial(Files.createDirectory(root.resolve("far-edit")),Mode.FAR_EDIT);
            trial(Files.createDirectory(root.resolve("neighbor-return")),Mode.NEIGHBOR_RETURN);
            trial(Files.createDirectory(root.resolve("ordinary-remove")),Mode.ORDINARY_REMOVE);
            var quiet=bulkReturn(Files.createDirectory(root.resolve("bulk-return")),true,false);
            var watched=bulkReturn(Files.createDirectory(root.resolve("watched-return")),false,false);
            var switched=bulkReturn(Files.createDirectory(root.resolve("switched-return")),true,true);
            check(layer(switched,false).isEmpty(),"cold switched owner retained bulk light");
            check(!Arrays.equals(quiet.bytes(),watched.bytes()),"quiet and ordinary restoration unexpectedly identical");
            System.out.println("ok: real PREGEN quiet return restores save-only block/sky, active-player route does not");
            System.out.println("Adjacent light save: exact "+actual.bytes().length+" reopened roof bytes in both unload orders; 14 seam block light, retained sky only for disk; near sky edit invalidates, distant edit preserves, neighbor return and ordinary block removal clear old layers");
        }finally{
            try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}
        }
    }

    private static ChunkNbtDocument trial(Path root,Mode mode)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
        var area=new ArrayList<ChunkPos>();
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++){
            var p=new ChunkPos(ROOF.x()+dx,ROOF.z()+dz);
            area.add(p);write(folder,body(p));
        }
        var settings=settings(root);
        ChunkNbtDocument before;
        try(var world=SavedWorldStart.open(root)){
            var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var graph=new ChunkDistanceManager();
            for(var p:List.of(ROOF,GLOW))graph.addTicket(p.pack(),new Ticket(Type.PREGEN,33));
            settle(graph);
            try(var chunks=new TicketedStockChunks(graph,storage,p->{throw new AssertionError("fixture regenerated FULL body");},
                    new Immediate(),true,TICKS,()->0L,BOUNDS,p->{},e->{})){
                var arrivals=new ArrayList<LiveChunkLighting.Admission>();
                for(var p:area)stage(chunks,graph,storage,p,arrivals);
                chunks.lighting().arriveMixed(arrivals);
                while(chunks.lighting().hasReadyLight())step(chunks);
                before=storage.load(ROOF).orElseThrow().document();
                var block=layer(before,false).orElseThrow();
                var sky=layer(before,true).orElseThrow();
                check(block.get(15,GLOW_Y&15,8)==14,"fixture seam block light");
                int shade=sky.get(8,GLOW_Y&15,8);
                check(shade>0&&shade<15,"fixture sky shade "+shade);
                check(mask(chunks.lighting().packet(ROOF).orElseThrow().light().blockMask(),INDEX)
                    &&mask(chunks.lighting().packet(ROOF).orElseThrow().light().skyMask(),INDEX),"fixture packet light");
                if(mode==Mode.ROOF_FIRST){
                    depart(chunks,graph,ROOF);depart(chunks,graph,GLOW);
                }else if(mode==Mode.ORDINARY_REMOVE){
                    var edit=new BlockPos(GLOW.x()*16,GLOW_Y,GLOW.z()*16+8);
                    check(chunks.lighting().editBlock(edit,0)==GLOWSTONE,"fixture ordinary source removal");
                    step(chunks);
                    var removed=storage.load(ROOF).orElseThrow().document();
                    check(layer(removed,false).isEmpty()&&layer(removed,true).isEmpty(),"ordinary block removal retained departed-only light");
                    depart(chunks,graph,GLOW);depart(chunks,graph,ROOF);
                }else{
                    depart(chunks,graph,GLOW);
                    check(chunks.lighting().column(GLOW).isEmpty(),"neighbor did not unload");
                    var held=storage.load(ROOF).orElseThrow().document();
                    check(Arrays.equals(block.toBytes(),layer(held,false).orElseThrow(()->new AssertionError("departed neighbor erased saved block layer")).toBytes()),"retained block layer changed");
                    check(Arrays.equals(sky.toBytes(),layer(held,true).orElseThrow(()->new AssertionError("departed neighbor erased saved sky layer")).toBytes()),"retained sky layer changed");
                    var packet=chunks.lighting().packet(ROOF).orElseThrow().light();
                    check(!mask(packet.blockMask(),INDEX)&&!mask(packet.emptyBlockMask(),INDEX)
                        &&!mask(packet.skyMask(),INDEX)&&!mask(packet.emptySkyMask(),INDEX),"save-only layer leaked into a packet");
                    if(mode==Mode.SKY_EDIT){
                        // A real edit higher in the roofed column changes active sky.
                        var edit=new BlockPos(ROOF.x()*16+8,ROOF_Y,ROOF.z()*16+8);
                        check(chunks.lighting().editBlock(edit,0)==STONE,"fixture roof edit");
                        step(chunks);
                        var changed=storage.load(ROOF).orElseThrow().document();
                        check(layer(changed,true).isEmpty(),"obsolete retained sky survived roof edit");
                        check(Arrays.equals(block.toBytes(),layer(changed,false).orElseThrow().toBytes()),"sky edit erased independent block light");
                    }else if(mode==Mode.FAR_EDIT){
                        var edit=new BlockPos((ROOF.x()+2)*16+8,280,(ROOF.z()+2)*16+8);
                        check(chunks.lighting().editBlock(edit,STONE)==0,"fixture distant edit");
                        step(chunks);
                        var changed=storage.load(ROOF).orElseThrow().document();
                        check(Arrays.equals(before.bytes(),changed.bytes()),"distant edit changed saved-only roof layers");
                    }else if(mode==Mode.NEIGHBOR_RETURN){
                        graph.addTicket(GLOW.pack(),new Ticket(Type.PREGEN,33));settle(graph);
                        var returned=new ArrayList<LiveChunkLighting.Admission>();
                        stage(chunks,graph,storage,GLOW,returned);
                        check(returned.getFirst().savedLit(),"returning source not saved-lit");
                        chunks.lighting().arriveMixed(returned);
                        step(chunks);
                        var live=chunks.lighting().packet(ROOF).orElseThrow().light();
                        // As native outside bulk pregen, newly allocated data
                        // replaces the old save-only layer instead of reviving it.
                        check(!mask(live.blockMask(),INDEX),"old block light revived on return");
                        check(layer(storage.load(ROOF).orElseThrow().document(),false).isEmpty(),"obsolete block layer survived return");
                        depart(chunks,graph,GLOW);
                        check(layer(storage.load(ROOF).orElseThrow().document(),false).isEmpty(),"older saved layer revived after the second departure");
                    }
                    depart(chunks,graph,ROOF);
                }
            }
        }
        try(var reopened=SavedWorldStart.open(root)){
            var storage=reopened.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var actual=storage.load(ROOF).orElseThrow().document();
            check(actual.tag().children().get("fixture").equals(new IntTag(3084)),"unrelated NBT changed");
            if(mode==Mode.ROOF_FIRST||mode==Mode.NEIGHBOR_FIRST||mode==Mode.FAR_EDIT)
                check(Arrays.equals(before.bytes(),actual.bytes()),"saved FULL bytes changed by unload order "+mode);
            if(mode==Mode.SKY_EDIT)check(layer(actual,true).isEmpty()&&layer(actual,false).isPresent(),"sky invalidation not persistent");
            if(mode==Mode.NEIGHBOR_RETURN)check(layer(actual,false).isEmpty(),"stale block overlay persisted across return");
            if(mode==Mode.ORDINARY_REMOVE)check(layer(actual,false).isEmpty()&&layer(actual,true).isEmpty(),"ordinary removal wasn't saved");
            return actual;
        }
    }

    /** Real per-position ticket loader, no reflection staging. The old
     * neighbor leaves and returns saved-lit while a roofed FULL owner stays. */
    private static ChunkNbtDocument bulkReturn(Path root,boolean quiet,boolean switchRoster)throws Exception{
        SavedWorldStartTest.setUp(root);
        var folder=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++){
            var at=new ChunkPos(ROOF.x()+dx,ROOF.z()+dz);write(folder,body(at));
        }
        var settings=settings(root);ChunkNbtDocument expected;
        try(var world=SavedWorldStart.open(root)){
            var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var graph=new ChunkDistanceManager();
            for(var at:List.of(ROOF,GLOW))graph.addTicket(at.pack(),new Ticket(Type.PREGEN,33));
            settle(graph);
            check(graph.hasActivePregen(),"actual PREGEN counter absent");
            try(var chunks=new TicketedStockChunks(graph,storage,p->{throw new AssertionError("saved FULL regenerated");},
                    new Immediate(),true,TICKS,()->0L,BOUNDS,p->{},e->{})){
                var empty=new java.util.concurrent.atomic.AtomicBoolean(quiet);
                chunks.bindPregenRoster(empty::get);
                for(int i=0;i<64&&(chunks.ready(ROOF).isEmpty()||chunks.ready(GLOW).isEmpty());i++){
                    chunks.advance(ROOF,true);chunks.advance(GLOW,true);
                }
                check(chunks.ready(ROOF).isPresent()&&chunks.ready(GLOW).isPresent(),"real ticketed light not ready");
                var before=storage.load(ROOF).orElseThrow().document();
                var block=layer(before,false).orElseThrow();var sky=layer(before,true).orElseThrow();
                check(block.get(15,GLOW_Y&15,8)==14,"actual PREGEN seam fixture");
                depart(chunks,graph,GLOW);
                check(layer(storage.load(ROOF).orElseThrow().document(),false).isPresent(),"departed retained layer lost on disk");
                check(!mask(chunks.lighting().packet(ROOF).orElseThrow().light().blockMask(),INDEX),"saved-only layer leaked before return");
                graph.addTicket(GLOW.pack(),new Ticket(Type.PREGEN,33));settle(graph);
                for(int i=0;i<64&&chunks.ready(GLOW).isEmpty();i++)chunks.advance(GLOW,true);
                check(chunks.ready(GLOW).isPresent(),"real returning neighbor not ready");
                var returned=storage.load(ROOF).orElseThrow().document();var packet=chunks.lighting().packet(ROOF).orElseThrow().light();
                if(quiet){
                    check(Arrays.equals(block.toBytes(),layer(returned,false).orElseThrow().toBytes()),"quiet PREGEN never reused block light");
                    check(Arrays.equals(sky.toBytes(),layer(returned,true).orElseThrow().toBytes()),"quiet PREGEN never reused sky");
                    check(mask(packet.blockMask(),INDEX)&&mask(packet.skyMask(),INDEX),"restored active light hidden");
                    if(switchRoster){
                        // A real roster change disables reuse before the next return.
                        depart(chunks,graph,GLOW);empty.set(false);
                        graph.addTicket(GLOW.pack(),new Ticket(Type.PREGEN,33));settle(graph);
                        for(int i=0;i<64&&chunks.ready(GLOW).isEmpty();i++)chunks.advance(GLOW,true);
                        returned=storage.load(ROOF).orElseThrow().document();
                        check(layer(returned,false).isEmpty(),"player admission kept bulk reuse");
                    }
                }else check(layer(returned,false).isEmpty(),"ordinary watched path resurrected saved-only layer");
                depart(chunks,graph,GLOW);depart(chunks,graph,ROOF);
                check(!graph.hasActivePregen(),"withdrawal leaked PREGEN count");expected=returned;
            }
        }
        try(var reopened=SavedWorldStart.open(root)){
            var storage=reopened.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var cold=storage.load(ROOF).orElseThrow().document();
            check(Arrays.equals(cold.bytes(),expected.bytes()),"quiet/ordinary returned light differed after physical reopen");
            return cold;
        }
    }
    private static void depart(TicketedStockChunks chunks,ChunkDistanceManager graph,ChunkPos p)throws IOException{
        graph.removeTicket(p.pack(),Type.PREGEN,33);settle(graph);
        chunks.advance(p,false);
        check(chunks.lighting().column(p).isEmpty(),"retained departed owner "+p);
    }

    private static void stage(TicketedStockChunks chunks,ChunkDistanceManager graph,TicketedStockChunks.Storage storage,
            ChunkPos p,List<LiveChunkLighting.Admission> arrivals)throws Exception {
        var full=storage.load(p).orElseThrow();
        boolean lit=full.document().tag().children().get("isLightOn") instanceof ByteTag b&&b.value()!=0;
        var loaded=lit?SavedChunkFeed.decodeStock(full.document(),BOUNDS):SavedChunkFeed.decodeStockForLighting(full.document(),BOUNDS);
        // Install the physical bodies at the owner's ordinary bulk-arrival seam.
        var type=Class.forName("calcite.runtime.TicketedStockChunks$Work");
        var ctor=type.getDeclaredConstructor(ChunkDistanceManager.Demand.class);ctor.setAccessible(true);
        var body=ctor.newInstance(graph.fullDemand(p.pack()).orElse(null));
        for(var name:List.of("full","editable","job")){
            var f=type.getDeclaredField(name);f.setAccessible(true);
            f.set(body,switch(name){case "full"->full;case "editable"->loaded;
                default->CompletableFuture.completedFuture(Optional.of(full));});
        }
        var map=TicketedStockChunks.class.getDeclaredField("work");map.setAccessible(true);
        @SuppressWarnings("unchecked") var work=(Map<ChunkPos,Object>)map.get(chunks);
        check(work.put(p,body)==null,"duplicate fixture owner");
        arrivals.add(new LiveChunkLighting.Admission(loaded,lit));
    }

    private static void step(TicketedStockChunks chunks)throws Exception{
        for(var name:List.of("collectLighting","flushLighting")){
            var m=TicketedStockChunks.class.getDeclaredMethod(name);m.setAccessible(true);
            try{m.invoke(chunks);}catch(InvocationTargetException e){
                if(e.getCause() instanceof Exception ex)throw ex;
                if(e.getCause() instanceof Error ex)throw ex;
                throw new AssertionError(e.getCause());
            }
        }
    }

    private static ChunkNbtDocument body(ChunkPos p){
        var doc=ChunkNbtDocument.createFull(p,-4);
        var floor=palette();for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,0,z,STONE);
        doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),floor));
        if(p.equals(ROOF)){
            var roof=palette();for(int x=0;x<16;x++)for(int z=0;z<16;z++)roof.set(x,ROOF_Y&15,z,STONE);
            doc=doc.withSection(ChunkSectionNbt.create(ROOF_Y>>4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),roof));
        }else if(p.equals(GLOW)){
            var light=palette();light.set(0,GLOW_Y&15,8,GLOWSTONE);
            doc=doc.withSection(ChunkSectionNbt.create(SECTION).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),light));
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)0));fields.put("fixture",new IntTag(3084));
        return doc.withTag(new CompoundTag(fields));
    }
    private static RuntimePalette palette(){return new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);}
    private static Optional<NibbleLayer> layer(ChunkNbtDocument doc,boolean sky){return doc.section(SECTION).flatMap(s->s.light(sky));}
    private static boolean mask(byte[] mask,int i){return (i>>3)<mask.length&&(mask[i>>3]&(1<<(i&7)))!=0;}
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var p=doc.position();
        try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),false)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
    }
    private static CompoundTag settings(Path root)throws IOException{
        try(var stream=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            return (CompoundTag)((CompoundTag)NbtCodec.readNamed(stream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
        }
    }
    private static void settle(ChunkDistanceManager graph){while(graph.update()){}}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
