package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class FinishedLightContinuationTest {
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,1,false);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();

    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("calcite-finished-light");
        try {
            var centers=new ArrayList<ChunkPos>();
            var area=new LinkedHashSet<ChunkPos>();
            for(int z=-5;z<5;z++)for(int x=-15;x<0;x++){
                var at=new ChunkPos(x,z);centers.add(at);area.addAll(halo(at));
            }
            var wanted=new HashSet<>(centers);
            var blocked=new ChunkPos(20,20);
            area.add(blocked);
            // Deliberately include an incomplete halo before the runnable columns.
            var arrivals=new ArrayList<LiveChunkLighting.Admission>();
            write(root,body(blocked,false,false));
            arrivals.add(read(root,blocked));
            for(var c:centers){
                write(root,body(c,false,Set.of(63,64,127,128,149).contains(centers.indexOf(c))));
                arrivals.add(read(root,c));
            }
            for(var c:area)if(!wanted.contains(c)&&!c.equals(blocked)){
                write(root,body(c,true,false));arrivals.add(read(root,c));
            }
            var light=new LiveChunkLighting(BOUNDS);
            light.arriveMixed(arrivals);
            int done=0;
            for(int count: new int[]{64,64,22}) {
                check(light.hasReadyLight(),"bounded step must advertise continuation");
                persist(root,light,light.finishStep());
                done+=count;
                for(int i=0;i<centers.size();i++) {
                    var at=centers.get(i);
                    check(light.isAwaitingLight(at)==(i>=done),"completion order at "+i);
                    if(i>=done)check(!read(root,at).savedLit(),"unfinished light was published");
                }
                check(light.isAwaitingLight(blocked),"incomplete halo propagated");
            }
            check(!light.hasReadyLight(),"blocked halo must not continually request another step");
            check(!read(root,blocked).savedLit(),"blocked column appeared lit on disk");
            var reloaded=new LiveChunkLighting(BOUNDS);
            var saved=new ArrayList<SavedChunkFeed.LoadedChunk>();
            for(var at:area) if(!at.equals(blocked)) {
                var slot=read(root,at);
                check(slot.savedLit(),"completed area not lit on disk");
                saved.add(slot.column());
            }
            reloaded.arriveAll(saved);
            reloaded.finishStep();
            long bytes=0;
            for(var at:centers) {
                var reopened=read(root,at);
                check(reopened.savedLit(),"completion lost from physical Anvil");
                byte[] actual=reloaded.packet(at).orElseThrow().encode();
                byte[] expected=light.packet(at).orElseThrow().encode();
                if(!Arrays.equals(actual,expected)){
                    var a=reloaded.packet(at).orElseThrow().light();
                    var b=light.packet(at).orElseThrow().light();
                    throw new AssertionError("packet "+at+" lengths "+actual.length+"/"+expected.length+" first diff "+Arrays.mismatch(actual,expected)
                            +" block "+Arrays.toString(a.blockMask())+"/"+Arrays.toString(b.blockMask())
                            +" empty "+Arrays.toString(a.emptyBlockMask())+"/"+Arrays.toString(b.emptyBlockMask())
                            +" layers "+a.block().size()+"/"+b.block().size());
                }
                bytes+=actual.length;
            }
            for(int i:new int[]{63,64,127,128,149}) {
                var at=centers.get(i);
                int x=at.x()*16+15,z=at.z()*16+8;
                check(light.lightValue(false,new BlockPos(x,8,z))==15,"source lost across continuation");
                check(light.lightValue(false,new BlockPos(x+1,8,z))==14,"cross-column propagation lost");
            }
            var late=new ArrayList<LiveChunkLighting.Admission>();
            for(var c:halo(blocked))if(!c.equals(blocked)){
                write(root,body(c,true,false));late.add(read(root,c));
            }
            light.arriveMixed(late);
            check(light.hasReadyLight(),"completed late halo not runnable");
            persist(root,light,light.finishStep());
            check(!light.hasReadyLight()&&read(root,blocked).savedLit(),"late column never finished");
            System.out.println("Finished light continuation: 150 columns (64+64+22), "+bytes+
                    " identical reopened packet bytes, incomplete halo waits for arrival");
        } finally {
            try(var files=Files.walk(root)){
                for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
    }

    private static List<ChunkPos> halo(ChunkPos at) {
        var out=new ArrayList<ChunkPos>(9);
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)out.add(new ChunkPos(at.x()+x,at.z()+z));
        return out;
    }

    private static ChunkNbtDocument body(ChunkPos at,boolean lit,boolean source) {
        var doc=ChunkNbtDocument.createFull(at,0);
        if(source){
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            palette.set(15,8,8,REG.blockStates().decode(new StringTag("minecraft:glowstone")));
            doc=doc.withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)(lit?1:0)));
        fields.put("fixture",new IntTag(3068));
        return doc.withTag(new CompoundTag(fields));
    }

    private static void write(Path root,ChunkNbtDocument doc)throws IOException {
        var at=doc.position();
        try(var region=AnvilRegionFile.open(root,at.regionX(),at.regionZ(),false)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }

    private static LiveChunkLighting.Admission read(Path root,ChunkPos at)throws IOException {
        try(var region=AnvilRegionFile.open(root,at.regionX(),at.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(region,at).orElseThrow();
            check(doc.tag().children().get("fixture").equals(new IntTag(3068)),"unrelated document data lost");
            boolean lit=((ByteTag)doc.tag().children().get("isLightOn")).value()!=0;
            return new LiveChunkLighting.Admission(lit?SavedChunkFeed.decodeStock(doc,BOUNDS):
                    SavedChunkFeed.decodeStockForLighting(doc,BOUNDS),lit);
        }
    }

    private static void persist(Path root,LiveChunkLighting owner,LiveChunkLighting.Step step)throws IOException {
        for(var change:step.changes())if(!owner.isAwaitingLight(change.position()))write(root,change.document());
    }

    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
}
