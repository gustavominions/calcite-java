package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

public final class FlatSavedBorderTest {
    private static final ChunkPos CENTER=new ChunkPos(48,48);
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names(){
        public String name(int kind){throw new AssertionError(kind);}
        public int id(String name){throw new AssertionError(name);}
    };
    private static final SavedChunkTicks TICKS=new SavedChunkTicks(NAMES,NAMES);

    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("flat-saved-border");
        try {
            check(root.resolve("unlit"),"initialize_light",true,false);
            check(root.resolve("lit"),"light",true,false);
            check(root.resolve("missing"),"initialize_light",true,true);
            check(root.resolve("noise"),"light",false,false);
        }finally{try(var paths=Files.walk(root)){
            for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
        }}
        System.out.println("FlatSavedBorderTest: actual flat proto lighting, persisted neighbor light, no border writes, missing halo and noise refusals");
    }

    private static void check(Path root,String stage,boolean flat,boolean missing)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        String id=flat?"minecraft:overworld":"fixture:deep";
        var folder=root.resolve("dimensions/"+id.replace(':','/')+"/region");
        var bounds=flat?new SavedChunkFeed.Dimension(-64,24,true):new SavedChunkFeed.Dimension(0,16,false);
        int y=bounds.minY()>>4;boolean init=stage.equals("initialize_light");
        try(var region=AnvilRegionFile.open(folder,CENTER.regionX(),CENTER.regionZ(),false)){
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                if(dx==1&&dz==1&&missing)continue;
                var p=new ChunkPos(CENTER.x()+dx,CENTER.z()+dz);
                var doc=ChunkNbtDocument.createFull(p,y);
                var fields=new LinkedHashMap<>(doc.tag().children());
                fields.put("isLightOn",new ByteTag((byte)(init&&p.equals(CENTER)?0:1)));
                if(p.equals(CENTER)){
                    fields.put("status",new StringTag("minecraft:"+stage));
                    fields.put("fixture:unchanged",new IntTag(1729));
                    if(init){
                        var states=VanillaWorldRegistries.v26_4_1().blockStates();
                        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),states.decode(new StringTag("minecraft:air")));
                        blocks.set(15,8,8,states.decode(new StringTag("minecraft:torch")));
                        var section=ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,blocks);
                        fields.put("sections",new ListTag(10,List.of(section.tag())));
                    }
                }
                doc.withTag(new CompoundTag(fields)).writeTo(region,AnvilCompression.DEFLATE,1);
            }
        }
        try(var owner=SavedWorldStart.open(root);
            var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            var settings=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
            var storage=owner.openStockChunkStorage(id,(CompoundTag)settings.children().get("data"),TICKS,FreshStockLighting::project);
            var before=files(root);
            var probe=storage.borderProbe().orElseThrow().inspect(CENTER);
            if(flat)assert probe instanceof TicketedStockChunks.SavedFlatDecoration;
            else assert probe==TicketedStockChunks.BorderSlot.OCCUPIED;
            var graph=new ChunkDistanceManager();
            try(var workers=Executors.newSingleThreadExecutor();
                var chunks=new TicketedStockChunks(graph,storage,p->{throw new AssertionError("saved terrain was generated again");},
                        workers,bounds.hasSky(),TICKS,()->0L,bounds,p->{},e->{})){
                graph.addTicket(CENTER.pack(),new Ticket(Type.PREGEN,34));while(graph.update()){}
                assert chunks.advance(CENTER,true);workers.submit(()->{}).get();
                assert !chunks.advance(CENTER,false)&&chunks.ready(CENTER).isEmpty()&&chunks.full(CENTER).isEmpty();
                assert files(root).equals(before);
                if(flat&&!missing){
                    var release=new CountDownLatch(1);
                    workers.submit(()->{release.await();return null;});
                    try{
                        graph.addTicket(CENTER.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                        assert chunks.advance(CENTER,true);
                        graph.removeTicket(CENTER.pack(),Type.PREGEN,33);while(graph.update()){}
                        chunks.reap();
                    }finally{release.countDown();}
                    workers.submit(()->{}).get();
                    assert files(root).equals(before)&&chunks.ready(CENTER).isEmpty();
                }
                graph.addTicket(CENTER.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                assert chunks.advance(CENTER,true);workers.submit(()->{}).get();
                if(missing||!flat){
                    try{chunks.advance(CENTER,false);throw new AssertionError("unsupported promotion accepted");}
                    catch(IOException e){assert e.getMessage().contains(missing?"existing full neighbor":"unsupported retrogen"):e;}
                    assert chunks.ready(CENTER).isEmpty()&&files(root).equals(before);
                }else {
                    chunks.advance(CENTER,false);
                    assert chunks.ready(CENTER).isPresent()&&chunks.ready(new ChunkPos(CENTER.x()+1,CENTER.z())).isEmpty();
                    var saved=storage.load(CENTER).orElseThrow().document();
                    assert saved.status().orElseThrow().equals("minecraft:full");
                    assert saved.tag().children().get("fixture:unchanged").equals(new IntTag(1729));
                    assert saved.tag().children().get("isLightOn").equals(new ByteTag((byte)1));
                    if(init){
                        assert saved.section(y).orElseThrow().light(false).orElseThrow().get(15,8,8)==14;
                        var east=storage.load(new ChunkPos(CENTER.x()+1,CENTER.z())).orElseThrow().document();
                        assert east.section(y).orElseThrow().light(false).orElseThrow().get(0,8,8)==13;
                    }
                }
            }
        }
    }

    private static Map<Path,ByteBuffer> files(Path root)throws IOException {
        var result=new HashMap<Path,ByteBuffer>();
        try(var paths=Files.walk(root)){
            for(var p:paths.filter(Files::isRegularFile).toList())result.put(root.relativize(p),ByteBuffer.wrap(Files.readAllBytes(p)));
        }
        return result;
    }
}
