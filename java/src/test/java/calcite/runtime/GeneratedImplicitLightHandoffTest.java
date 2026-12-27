package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** Native engine handoff keeps a present empty layer distinct from absent storage. */
public final class GeneratedImplicitLightHandoffTest {
    private static final ChunkPos AT=new ChunkPos(103,103), OTHER=new ChunkPos(111,112);
    private static final String DIM="fixture:deep";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,16,false);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();

    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("calcite-generated-light-handoff");
        try{
            SavedWorldStartTest.setUp(root);
            CompoundTag settings=settings(root);
            var expected=FreshStockLighting.finish(AT,terrain(AT),false,TICKS,0L);
            var implicit=BitSet.valueOf(expected.full().packet().light().emptyBlockMask());
            require(implicit.cardinality()>0&&!expected.full().packet().light().block().isEmpty(),"fixture must have empty and nonempty engine layers");
            byte[] saved;
            try(var world=SavedWorldStart.open(root)){
                var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                var graph=new ChunkDistanceManager();
                graph.addTicket(AT.pack(),new Ticket(Type.PREGEN,33));
                while(graph.update()){}
                int[] work={0};
                TicketedStockChunks.Generate generate=p->{
                    require(p.equals(AT),"unrequested generated column");
                    work[0]++;
                    return new StockWorldGeneration.Cohort(){
                        public boolean advance(){return false;}
                        public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){return Optional.of(terrain(p));}
                    };
                };
                try(var chunks=new TicketedStockChunks(graph,storage,generate,new Immediate(),false,TICKS,()->0L,BOUNDS,p->{},e->{})){
                    for(int i=0;i<16&&chunks.ready(AT).isEmpty();i++)chunks.advance(AT,true);
                    require(chunks.ready(AT).isPresent()&&work[0]==1,"worker did not publish once");
                    // The actual ticket-installed lighting body gets precisely
                    // the generated engine's present implicit zeros, with no
                    // materialized zero arrays in its saved NBT.
                    var owner=chunks.lighting().column(AT).orElseThrow();
                    var cold=storage.load(AT).orElseThrow();
                    require(cold.handoff()==null,"cold Anvil load obtained an in-memory receipt");
                    var loaded=cold.lightingBody(BOUNDS);
                    for(int i=0;i<loaded.block().size();i++){
                        var liveRow=owner.block().get(i);var diskRow=loaded.block().get(i);
                        if(implicit.get(i)){
                            require(liveRow!=null&&liveRow.isEmpty()&&!liveRow.hasLight(),"generated empty layer lost in handoff");
                            require(diskRow==null,"implicit zero written as explicit disk data");
                        }else{
                            require((liveRow==null)==(diskRow==null),"unrecorded layer supplied by handoff");
                            if(liveRow!=null)require(Arrays.equals(liveRow.toBytes(),diskRow.toBytes()),"nonempty generated data changed");
                        }
                    }
                    // The ordinary published packet is still the checked disk
                    // projection; subsequent live lighting owns its own view.
                    require(Arrays.equals(chunks.ready(AT).orElseThrow().encode(),cold.packet().encode()),"checked published packet changed");
                    saved=cold.document().bytes();
                    require(Arrays.equals(saved,expected.document().bytes()),"worker save bytes differed");
                    // A duplicate publication must take the existing physical
                    // body without reviving the generator receipt.
                    var duplicate=storage.publishForTicket(AT,expected,new AtomicBoolean(true),made->require(!made,"duplicate published"));
                    require(duplicate.orElseThrow().handoff()==null,"duplicate fabricated transfer");
                }
                var other=FreshStockLighting.finish(OTHER,terrain(OTHER),false,TICKS,0L);
                var fields=new LinkedHashMap<>(other.document().tag().children());
                fields.put("fixture",new IntTag(3084));
                var modified=other.document().withTag(new CompoundTag(fields));
                // An exact-source receipt cannot follow an edited document.
                var rebuilt=new FreshStockLighting.Generated(other.full(),modified,List.of(),Map.of());
                var committed=storage.publishForTicket(OTHER,rebuilt,new AtomicBoolean(true),
                        made->require(made,"new physical document not published")).orElseThrow();
                require(committed.handoff()==null&&committed.document()==modified,"receipt crossed document identity");
                require(Arrays.equals(storage.load(OTHER).orElseThrow().document().bytes(),modified.bytes()),"unrelated document drift");
            }
            try(var reopened=SavedWorldStart.open(root)){
                var body=reopened.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project).load(AT).orElseThrow();
                require(body.handoff()==null&&Arrays.equals(saved,body.document().bytes()),"cold reopen recreated or lost transfer");
                var cold=body.lightingBody(BOUNDS);
                for(int i=implicit.nextSetBit(0);i>=0;i=implicit.nextSetBit(i+1))
                    require(cold.block().get(i)==null,"implicit transfer persisted in disk");
            }
            System.out.println("GeneratedImplicitLightHandoffTest: real worker->stock publication->ticket light owner, "+implicit.cardinality()+" implicit layers; exact cold save/packet and duplicate/edited-source refusal");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static Map<ChunkPos,FreshStockDecoration.Column> terrain(ChunkPos center){
        var props=ChunkProperties.vanilla26_4_1();
        var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,props.biomeCount(),props.plainsBiome());
        var biomes=Collections.nCopies(BOUNDS.sections(),plains);
        var columns=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var at=new ChunkPos(center.x()+x,center.z()+z);
            var quart=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)quart.put(new ChunkPos(at.x()+dx,at.z()+dz),biomes);
            var floor=TerrainHandoff.assembleFlat(at,new NoiseTerrain.Level(BOUNDS.minY(),BOUNDS.sections()*16),
                    new int[]{1},42,quart,props);
            if(at.equals(center))floor.column().setBlock(8,80,8,VanillaWorldRegistries.v26_4_1().blockStates()
                    .decode(new StringTag("minecraft:glowstone")));
            columns.put(at,new FreshStockDecoration.Column(floor,new SavedChunkTicks.Queues(List.of(),List.of())));
        }
        return columns;
    }

    private static CompoundTag settings(Path root)throws IOException{
        try(var stream=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            return (CompoundTag)((CompoundTag)NbtCodec.readNamed(stream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
        }
    }

    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
