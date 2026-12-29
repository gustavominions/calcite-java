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

/** CAL-3084/CAL-2583: actual local PREGEN engine handoff of retained and empty/zero layers. */
public final class StockLocalLightHandoffTest {
    private static final String DIM="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos ROOF=new ChunkPos(0,0),GLOW=new ChunkPos(1,0);
    private static final int GLOW_Y=72,ROOF_Y=160,SECTION=GLOW_Y>>4,INDEX=SECTION+5,ZERO_SECTION=14,ZERO_AT=19;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=REG.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int GLOWSTONE=REG.blockStates().decode(new StringTag("minecraft:glowstone"));

    private static byte[] nativeBlock,nativeSky;
    private static void exactNative(ChunkNbtDocument doc)throws IOException {
        check(Arrays.equals(nativeBlock,layer(doc,false).orElseThrow().toBytes()),"native retained block bytes");
        check(Arrays.equals(nativeSky,layer(doc,true).orElseThrow().toBytes()),"native retained sky bytes");
        var zero=doc.section(ZERO_SECTION).orElseThrow().light(false).orElseThrow();
        check(!zero.isEmpty()&&!zero.hasLight(),"explicit zero on disk lost");
    }

    private static void load(TicketedStockChunks chunks,ChunkPos... cols)throws IOException{
        for(int i=0;i<96;i++){
            for(var p:cols)chunks.advance(p,true);
            boolean all=true;for(var p:cols)all&=chunks.ready(p).isPresent();
            if(all)return;
        }
        throw new AssertionError("actual FULL request did not settle");
    }
    private static long metric(TicketedStockChunks chunks){return chunks.lighting().localOwnerHandoffs();}
    private static void waitHandoff(TicketedStockChunks chunks,long expect)throws IOException{
        for(int i=0;i<16&&metric(chunks)<expect;i++){chunks.advance(ROOF,false);chunks.advance(GLOW,false);}
        check(metric(chunks)==expect,"actual PREGEN engine not replaced: "+metric(chunks)+" wanted "+expect);
    }
    private static void samePackets(ChunkPacket.Light a,ChunkPacket.Light b){
        check(Arrays.equals(a.skyMask(),b.skyMask())&&Arrays.equals(a.blockMask(),b.blockMask())
                &&Arrays.equals(a.emptySkyMask(),b.emptySkyMask())&&Arrays.equals(a.emptyBlockMask(),b.emptyBlockMask()),"light packet masks stale");
        for(boolean sky:List.of(false,true)){
            var x=sky?a.sky():a.block();var y=sky?b.sky():b.block();check(x.size()==y.size(),"light packet layer count");
            for(int i=0;i<x.size();i++)check(Arrays.equals(x.get(i),y.get(i)),"light packet payload stale");
        }
    }
    private static void pendingStep(TicketedStockChunks chunks)throws Exception{
        // Use the real owner edit completion. Unlike the test's mode edge,
        // an engine with pending data must not export before this boundary.
        for(var name:List.of("collectLighting","flushLighting")){
            var m=TicketedStockChunks.class.getDeclaredMethod(name);m.setAccessible(true);
            try{m.invoke(chunks);if(name.equals("collectLighting"))check(metric(chunks)==0,"pending physical light write replaced owner");}catch(InvocationTargetException failure){
                if(failure.getCause() instanceof Exception e)throw e;throw failure;
            }
        }
    }
    public static void main(String[] args)throws Exception{
        try(var in=Objects.requireNonNull(StockLocalLightHandoffTest.class.getResourceAsStream("stock-local-light-handoff-source.tsv"))){
            var rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
            check(rows.get(0).equals("packet false false true true")&&rows.get(1).equals("explicit 2048 true false"),"native handoff witness");
            for(int i=2;i<4;i++){
                var s=rows.get(i).split(" ");var result=new byte[2048];check(s.length==2049,"native layer size");
                for(int j=0;j<2048;j++)result[j]=(byte)Integer.parseInt(s[j+1]);
                if(s[0].equals("false"))nativeBlock=result;else nativeSky=result;
            }
        }
        var root=Files.createTempDirectory("stock-local-light-handoff");
        try{
            SavedWorldStartTest.setUp(root);
            var folder=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)write(folder,body(new ChunkPos(x,z)));
            var settings=settings(root);byte[] expected;
            try(var world=SavedWorldStart.open(root)){
                var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                var graph=new ChunkDistanceManager();
                for(var p:List.of(ROOF,GLOW))graph.addTicket(p.pack(),new Ticket(Type.FORCED,33));
                settle(graph);
                try(var chunks=new TicketedStockChunks(graph,storage,p->{throw new AssertionError("no replacement generation");},
                        new Immediate(),true,TICKS,()->0L,BOUNDS,p->{},e->{})){
                    var empty=new java.util.concurrent.atomic.AtomicBoolean(true);chunks.bindPregenRoster(empty::get);
                    load(chunks,ROOF,GLOW);
                    var facade=chunks.lighting();var roofBody=facade.column(ROOF).orElseThrow().world();
                    var first=storage.load(ROOF).orElseThrow().document();exactNative(first);
                    var initialPacket=chunks.ready(ROOF).orElseThrow().light();
                    check(mask(initialPacket.blockMask(),ZERO_AT)&&!mask(initialPacket.emptyBlockMask(),ZERO_AT),"explicit zero packet");
                    check(BitSet.valueOf(initialPacket.emptyBlockMask()).cardinality()>0
                            &&!mask(initialPacket.blockMask(),25)&&!mask(initialPacket.emptyBlockMask(),25),"implicit empty/absent witness");
                    var held=facade.ownerHandoffPositions();var roofOrder=chunks.readyOrder(ROOF);var glowOrder=chunks.readyOrder(GLOW);
                    var roofDemand=graph.fullDemand(ROOF.pack()).orElseThrow();
                    check(metric(chunks)==0,"no mode edge yet");
                    // The real additional PREGEN ticket is for the already
                    // held body. No new column may be admitted by a handoff.
                    var dirt=REG.blockStates().decode(new StringTag("minecraft:dirt"));
                    var edit=new BlockPos(GLOW.x()*16+4,-64,GLOW.z()*16+4);
                    check(facade.editBlock(edit,dirt)==STONE,"existing physical pending edit");
                    check(!facade.settledOwnerHandoff(),"dirty old engine reported settled");
                    graph.addTicket(ROOF.pack(),new Ticket(Type.PREGEN,33));settle(graph);
                    check(metric(chunks)==0,"pending terrain/light work replaced engine");
                    pendingStep(chunks);
                    waitHandoff(chunks,1);
                    check(facade==chunks.lighting()&&roofBody==facade.column(ROOF).orElseThrow().world(),"facade or physical body replaced");
                    check(held.equals(facade.ownerHandoffPositions())&&roofOrder==chunks.readyOrder(ROOF)&&glowOrder==chunks.readyOrder(GLOW),"holder identity changed");
                    check(graph.fullDemand(ROOF.pack()).filter(roofDemand::equals).isPresent(),"FULL demand changed by handoff");
                    check(Arrays.equals(first.bytes(),storage.load(ROOF).orElseThrow().document().bytes()),"mode entry wrote terrain");
                    samePackets(initialPacket,chunks.ready(ROOF).orElseThrow().light());
                    // Remove only the neighboring physical source; old
                    // roof's exact saved-only light must survive transfer.
                    graph.removeTicket(GLOW.pack(),Type.FORCED,33);settle(graph);chunks.advance(GLOW,false);
                    check(facade.column(GLOW).isEmpty(),"glowstone holder did not withdraw");
                    var retained=storage.load(ROOF).orElseThrow().document();exactNative(retained);
                    var hidden=chunks.ready(ROOF).orElseThrow().light();
                    check(!mask(hidden.blockMask(),INDEX)&&!mask(hidden.skyMask(),INDEX),"save-only sent before transfer");
                    var remaining=facade.ownerHandoffPositions();
                    // The actual bulk exit, with the roof independently
                    // FORCED. No player roster change or authority expansion.
                    graph.removeTicket(ROOF.pack(),Type.PREGEN,33);settle(graph);
                    waitHandoff(chunks,2);
                    check(remaining.equals(facade.ownerHandoffPositions())&&roofOrder==chunks.readyOrder(ROOF),"bulk exit acquired or retired a holder");
                    check(facade.column(ROOF).orElseThrow().world()==roofBody,"body identity lost on exit");
                    var handed=chunks.ready(ROOF).orElseThrow().light();
                    check(mask(handed.blockMask(),INDEX)&&mask(handed.skyMask(),INDEX),"native queued handoff packet not refreshed");
                    check(mask(handed.blockMask(),ZERO_AT)&&!mask(handed.emptyBlockMask(),ZERO_AT)
                            &&!mask(handed.blockMask(),25)&&!mask(handed.emptyBlockMask(),25),"explicit/absent handoff masks");
                    samePackets(handed,facade.packet(ROOF).orElseThrow().light());
                    var after=storage.load(ROOF).orElseThrow().document();exactNative(after);
                    check(Arrays.equals(retained.bytes(),after.bytes()),"handoff changed canonical physical save");
                    // Deliberately rebase a private stale projection, not
                    // the authoritative saved FULL row. A mode edge must
                    // not export or replace this owner, nor write the stale
                    // document to disk. Restore the exact governed object.
                    var savedOwner=chunks.full(ROOF).orElseThrow().document();
                    var staleFields=new LinkedHashMap<>(savedOwner.tag().children());
                    staleFields.put("stale_fixture",new ByteTag((byte)1));
                    facade.rebase(ROOF,savedOwner.withTag(new CompoundTag(staleFields)));
                    graph.addTicket(ROOF.pack(),new Ticket(Type.PREGEN,33));settle(graph);
                    chunks.advance(ROOF,false);check(metric(chunks)==2,"stale source changed engine");
                    check(Arrays.equals(after.bytes(),storage.load(ROOF).orElseThrow().document().bytes()),"stale source reached physical save");
                    samePackets(handed,chunks.ready(ROOF).orElseThrow().light());
                    facade.rebase(ROOF,savedOwner);
                    empty.set(false);graph.removeTicket(ROOF.pack(),Type.PREGEN,33);settle(graph);chunks.advance(ROOF,false);
                    // A subsequent roster-present mode request does not
                    // replace the local engine or alter held ownership.
                    graph.addTicket(ROOF.pack(),new Ticket(Type.PREGEN,33));settle(graph);
                    chunks.advance(ROOF,false);check(metric(chunks)==2,"nonempty roster changed engine");
                    graph.removeTicket(ROOF.pack(),Type.PREGEN,33);settle(graph);
                    graph.removeTicket(ROOF.pack(),Type.FORCED,33);settle(graph);chunks.advance(ROOF,false);
                    check(facade.column(ROOF).isEmpty(),"roof ownership not retired");
                    expected=after.bytes();
                }
            }
            try(var reopened=SavedWorldStart.open(root)){
                var storage=reopened.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                var cold=storage.load(ROOF).orElseThrow().document();
                exactNative(cold);check(Arrays.equals(expected,cold.bytes()),"cold physical bytes changed");
            }
            System.out.println("2 actual PREGEN local engine handoffs; native 4096 retained sky/block bytes, explicit zero, absent/queued packet masks, stable FULL owner, pending-write, stale-row and roster refusal, no new holder, equal cold physical NBT");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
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
        if(p.equals(ROOF))doc=doc.withSection(ChunkSectionNbt.create(ZERO_SECTION).withLight(false,NibbleLayer.fromBytes(new byte[2048])));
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
