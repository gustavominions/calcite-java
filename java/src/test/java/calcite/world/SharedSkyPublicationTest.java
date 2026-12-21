package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PacketWriter;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/** Synthetic skylight topology. Tests the two publication semantics without selecting one in production. */
public final class SharedSkyPublicationTest {
    private static final int SECTIONS = 3;
    private static final SavedChunkFeed.Dimension DIM = new SavedChunkFeed.Dimension(0,SECTIONS,true);
    private static final LightStates STATES = LightStates.vanilla26_4_1();
    private static final VanillaWorldRegistries REGISTRY = VanillaWorldRegistries.v26_4_1();
    private static final int STONE = REGISTRY.blockStates().decode(new StringTag("minecraft:stone"));
    private record Case(long seed, ChunkPos center, String one, String all) {}
    private record Fill(int x,int y,int z,int maxX,int maxY,int maxZ) {}
    private record Snapshot(WorldLighting light, int initialize, int spread) {}
    // Transcripts include both exact drain counts, the light packet and the below-roof sample.
    // These reference digests come from the original faf2c24c light/v1 release adapter.
    private static final List<Case> CASES = List.of(
            new Case(0,new ChunkPos(-3,5),"e46ec984a9125b9893c8430c3ed54e364996beab1588e7208f84b4ae243cada3","a9fa02c007bf6b5231aa0baef13932a97b9f6874134a103c9f5a7a244b8f33b5"),
            new Case(42,new ChunkPos(0,0),"e302abef611acd50d24502d215aa5dca603193b742348d110f03b35dd104e483","4baf78c2a9875a4aa9a5290157281ed16ae93052981c901c89c393211ff3d0f4"),
            new Case(-8675309,new ChunkPos(19,-23),"8b109aee8452e1b7b6131101e9ee322eb1448af41fa69169e5867918f259a61d","ac539886dd00f8776d84cbd30074c5dc038dbb223e531d3ca31bda1a43bf5334"));

    public static void main(String[] args) throws Exception {
        Path export = null;
        if (args.length != 0) {
            if (args.length != 2 || !args[0].equals("--export-light-fixtures"))
                throw new IllegalArgumentException("--export-light-fixtures DIR");
            export = Path.of(args[1]);
            Files.createDirectories(export);
        }
        for (var c : CASES) check(c,export);
        System.out.println("Shared sky publication: three synthetic roofs, six exact light transcripts, six saved reloads");
    }

    private static void check(Case c,Path export) throws Exception {
        var rand=new SplittableRandom(c.seed());
        int x=c.center().x()*16,z=c.center().z()*16,roof=24+rand.nextInt(4);
        var sample=new BlockPos(x,roof-3,z+8);
        var fills=new ArrayList<Fill>();
        fills.add(new Fill(x-16,0,z-16,x+31,0,z+31));       // contiguous opaque floor
        fills.add(new Fill(x,roof,z,x+15,roof,z+15));          // a roof over the center
        var columns=new LinkedHashMap<ChunkPos,WorldChunk>();
        for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++) {
            var at=new ChunkPos(c.center().x()+dx,c.center().z()+dz);
            columns.put(at,new WorldChunk(0,SECTIONS,ChunkProperties.vanilla26_4_1()));
            if (dx==0 && dz==0) continue;
            int rx=at.x()*16+4+rand.nextInt(8),rz=at.z()*16+4+rand.nextInt(8);
            fills.add(new Fill(rx,1,rz,rx+1,3+rand.nextInt(9),rz+1));
        }
        for(var f:fills) for(int y=f.y();y<=f.maxY();y++) for(int bx=f.x();bx<=f.maxX();bx++)
            for(int bz=f.z();bz<=f.maxZ();bz++)
                columns.get(new ChunkPos(bx>>4,bz>>4)).setBlock(bx&15,y,bz&15,STONE);

        var stock=WorldLighting.initializeFreshNeighborhood(c.center(),columns,true);
        stock.propagateChunk(c.center());
        var stockRun=stock.runLightUpdates();
        for(boolean share:new boolean[]{false,true}){
            var state=run(columns,c.center(),share);
            int value=state.light().lightValue(true,sample);
            int expected=share?14:0; // light only crosses below the roof after its neighbor propagates
            if(value!=expected)throw new AssertionError(c+" shared="+share+": "+value+" != "+expected);
            byte[] bytes=transcript(state,c.center(),sample);
            if(!share && !java.util.Arrays.equals(bytes,transcript(new Snapshot(stock,0,stockRun.drainedEntries()),c.center(),sample)))
                throw new AssertionError("the isolated case must reproduce the stock center path");
            var published=publishedLight(state.light(),columns.get(c.center()),c.center());
            byte[] reopened=reopenBytes(state.light(),columns.get(c.center()),c.center(),published,sample,expected);
            if(!java.util.Arrays.equals(encode(published),reopened))
                throw new AssertionError("explicit saved light payload changed on admission");
            String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            String expectedDigest=share?c.all():c.one();
            if(!digest.equals(expectedDigest))throw new AssertionError("light/v1 golden changed: "+digest);
            if(export!=null){
                String id=c.seed()+"-"+(share?"halo":"center");
                Files.writeString(export.resolve(id+".json"),fixture(columns,fills,c.center(),sample,share,id,expectedDigest));
                System.out.println(id+" "+digest);
            }
        }
    }

    private static Snapshot run(Map<ChunkPos,WorldChunk> columns,ChunkPos center,boolean share) {
        var sources=new LinkedHashMap<ChunkPos,SkyLightSources>();
        columns.forEach((at,world)->{
            var s=new SkyLightSources(world,STATES);s.fillFrom();sources.put(at,s);
        });
        var light=new WorldLighting(0,SECTIONS,true,STATES,columns::get,sources::get);
        columns.keySet().forEach(light::initializeChunkSections);
        var initialized=light.runLightUpdates();
        for(var at:columns.keySet()){
            light.setLightEnabled(at,false);
            light.retainData(at,false);
        }
        for(var at:columns.keySet())if(share||at.equals(center))light.propagateChunk(at);
        return new Snapshot(light,initialized.drainedEntries(),light.runLightUpdates().drainedEntries());
    }

    private static byte[] transcript(Snapshot state,ChunkPos center,BlockPos sample) throws Exception {
        var bytes=new ByteArrayOutputStream();
        var out=new DataOutputStream(bytes);
        out.writeInt(state.initialize());
        out.writeInt(state.spread());
        var packet=encode(state.light().lightData(center));
        out.writeInt(packet.length);
        out.write(packet);
        out.writeByte(state.light().lightValue(true,sample));
        return bytes.toByteArray();
    }

    private static ChunkPacket.Light publishedLight(WorldLighting light,WorldChunk world,ChunkPos center) {
        var sky=new ArrayList<NibbleLayer>();var block=new ArrayList<NibbleLayer>();
        for(int y=-1;y<=world.sectionCount();y++){
            var at=new LightSectionTopology.Section(center.x(),y,center.z());
            sky.add(light.dataForPacket(true,at).filter(layer->!layer.isEmpty()).orElse(null));
            block.add(light.dataForPacket(false,at).filter(layer->!layer.isEmpty()).orElse(null));
        }
        return ChunkPacket.Light.fromLayers(sky,block);
    }

    private static byte[] reopenBytes(WorldLighting light,WorldChunk world,ChunkPos center,
                                      ChunkPacket.Light published,BlockPos sample,int expected) throws Exception {
        var sections=new ArrayList<Tag>();
        for(int y=-1;y<=world.sectionCount();y++){
            var at=new LightSectionTopology.Section(center.x(),y,center.z());
            var s=light.dataForPacket(true,at).filter(layer->!layer.isEmpty()).orElse(null);
            var b=light.dataForPacket(false,at).filter(layer->!layer.isEmpty()).orElse(null);
            boolean actual=y>=0&&y<world.sectionCount();
            if(!actual&&s==null&&b==null)continue;
            var section=ChunkSectionNbt.create(y);
            if(actual)section=world.copySectionPalettes(section,REGISTRY.blockStates(),REGISTRY.biomes());
            sections.add(section.withLight(true,s).withLight(false,b).tag());
        }
        var doc=ChunkNbtDocument.createFull(center,0);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("sections",new ListTag(10,sections));
        var decoded=SavedChunkFeed.decodeStock(ChunkNbtDocument.read(doc.withTag(new CompoundTag(fields)).bytes()),DIM);
        var live=new LiveChunkLighting(DIM);
        live.arrive(decoded);
        live.finishStep();
        if(live.lightValue(true,sample)!=expected)throw new AssertionError("saved sample changed on admission");
        // Admitting a saved column may initialize implicit layers outside the actual save.
        // Compare only layers explicitly present in this persisted snapshot, not inferred sky.
        var q=live.packet(center).orElseThrow().light().sections(java.util.BitSet.valueOf(published.skyMask()),
                java.util.BitSet.valueOf(published.blockMask()));
        return encode(q);
    }

    private static byte[] encode(ChunkPacket.Light light){
        var writer=new PacketWriter();light.write(writer);return writer.toByteArray();
    }

    private static String fixture(Map<ChunkPos,WorldChunk> columns,List<Fill> fills,
                                  ChunkPos center,BlockPos sample,boolean share,String id,String expectedDigest){
        var ops=new ArrayList<String>();
        for(var at:columns.keySet())ops.add("[\"chunk\","+at.x()+","+at.z()+"]");
        for(var f:fills)ops.add("[\"fill\","+f.x()+","+f.y()+","+f.z()+","+f.maxX()+","+f.maxY()+","+f.maxZ()+","+STONE+"]");
        for(var at:columns.keySet())ops.add("[\"sources\","+at.x()+","+at.z()+"]");
        for(var at:columns.keySet())ops.add("[\"sections\","+at.x()+","+at.z()+"]");
        ops.add("[\"run\"]");
        for(var at:columns.keySet()){
            ops.add("[\"enable\","+at.x()+","+at.z()+",0]");
            ops.add("[\"retain\","+at.x()+","+at.z()+",0]");
        }
        for(var at:columns.keySet())if(share||at.equals(center))ops.add("[\"propagate\","+at.x()+","+at.z()+"]");
        ops.add("[\"run\"]");
        ops.add("[\"light\","+center.x()+","+center.z()+"]");
        ops.add("[\"value\",1,"+sample.x()+","+sample.y()+","+sample.z()+"]");
        return "{\"id\":\""+id+"\",\"expected_sha256\":\""+expectedDigest+"\",\"input\":{\"min_y\":0,\"sections\":"+SECTIONS+",\"sky\":1,\"ops\":["
                +String.join(",",ops)+"]}}";
    }
}
