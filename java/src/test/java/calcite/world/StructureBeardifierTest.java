package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.StructureBeardifier.Point;
import calcite.world.StructureBeardifier.Rigid;
import calcite.world.StructureStarts.Box;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class StructureBeardifierTest {
    public static void main(String[] args) throws Exception {
        checkJunctions();
        nativeSupport();
        adaptedTerrain();
        var b=new StructureBeardifier(List.of(new Rigid(new Box(-6,-4,2,-1,3,7),1,0),
                new Rigid(new Box(4,-2,-8,8,1,-2),2,2),new Rigid(new Box(-3,0,-1,3,3,3),3,-1),
                new Rigid(new Box(2,-8,2,6,-5,7),4,0)),List.of(new Point(0,2,3),new Point(-4,-1,5)));
        var sha=MessageDigest.getInstance("SHA-256");
        var bytes=ByteBuffer.allocate(4);
        for(int x=-19;x<21;x++) for(int y=-16;y<17;y++) for(int z=-20;z<21;z++) {
            bytes.putInt(0,Float.floatToRawIntBits(b.value(x,y,z)));
            sha.update(bytes.array());
        }
        String digest=HexFormat.of().formatHex(sha.digest());
        if(!"1eb68ab7d1cb7da7bf663cacff9cd3df86ea0d99041bb79d21734b09dfd3f1a2".equals(digest))
            throw new AssertionError("rigid pieces and jigsaw junctions: "+digest);
        if(b.value(-128,0,191)!=0f||b.value(0,170,0)!=0f) throw new AssertionError("detached influence bounds");
    }

    private static void nativeSupport()throws Exception{
        var box=new Box(-2,-16,-2,2,-12,2);
        int checked=0;
        try(var in=new java.io.BufferedReader(new java.io.InputStreamReader(new java.util.zip.GZIPInputStream(
                java.util.Objects.requireNonNull(StructureBeardifierTest.class.getResourceAsStream("/calcite/world/beard-support-calx.tsv.gz"))),
                java.nio.charset.StandardCharsets.US_ASCII))){
            for(int mode=0;mode<8;mode++){
                var rigids=new ArrayList<Rigid>();var points=new ArrayList<Point>();
                if(mode==0||mode==6)rigids.add(new Rigid(box,StructureBeardifier.BURY,64));
                if(mode==1||mode==6)rigids.add(new Rigid(box,StructureBeardifier.THIN,64));
                if(mode==2||mode==6)rigids.add(new Rigid(box,StructureBeardifier.BEARD_BOX,-48));
                if(mode==3)rigids.add(new Rigid(box,StructureBeardifier.BEARD_BOX,64));
                if(mode==4||mode==6)rigids.add(new Rigid(box,StructureBeardifier.ENCAPSULATE,mode==4?64:0));
                if(mode==5||mode==6)points.add(new Point(4,70,6));
                if(mode==7)rigids.add(new Rigid(box,0,64));
                var beard=new StructureBeardifier(rigids,points);
                var extent=beard.affected();
                String actual=extent==null?mode+"|none":mode+"|"+extent.minX()+","+extent.minY()+","+extent.minZ()+","+
                        extent.maxX()+","+extent.maxY()+","+extent.maxZ();
                if(!actual.equals(in.readLine()))throw new AssertionError("native support "+actual);
                if(extent==null){if(beard.value(0,48,0)!=0)throw new AssertionError("empty native support");continue;}
                for(int xi=0;xi<25;xi++)for(int yi=0;yi<101;yi++)for(int zi=0;zi<25;zi++){
                    nativeSample(in,beard,2*xi-16,2*yi-96,2*zi-16);checked++;
                }
                if(mode==5)for(int x=-8;x<16;x++)for(int y=58;y<82;y++)for(int z=-6;z<18;z++){
                    nativeSample(in,beard,x,y,z);checked++;
                }
            }
            if(in.readLine()!=null||checked!=392574)throw new AssertionError("native support sample count "+checked);
        }
        System.out.println("native beard support: "+checked+" direct f32 samples, all 13,824 junction kernel entries, eight exact bounds");
    }
    private static void nativeSample(java.io.BufferedReader in,StructureBeardifier beard,int x,int y,int z)throws Exception{
        String actual=Integer.toUnsignedString(Float.floatToRawIntBits(beard.value(x,y,z)));
        String expected=in.readLine();
        if(!actual.equals(expected))throw new AssertionError("native sample "+x+","+y+","+z+": "+actual+" vs "+expected);
    }
    private static void adaptedTerrain()throws Exception{
        // The ordinary terrain fill consumes the real gathered jigsaw
        // ground delta. This owner remains detached; no new saved structure
        // or ticket is admitted by this fixture.
        var generator=new NoiseTerrain("minecraft:overworld",12L);
        var level=new NoiseTerrain.Level(-64,384);
        var original=generator.chunk(0,0,level);
        int surface=original.worldSurface(8,8),ground=surface+3;
        var rigids=new ArrayList<Rigid>();var joints=new ArrayList<Point>();
        var piece=new StructureStarts.Piece("minecraft:jigsaw",new Box(4,-64,4,12,-60,12),-1,1,
                Map.of("pool_element",new CompoundTag(Map.of("projection",new StringTag("rigid"))),
                        "ground_level_delta",new IntTag(ground+64),"junctions",new ListTag(10,List.of())));
        StructureReferences.gather(piece,StructureBeardifier.THIN,0,0,rigids,joints);
        if(rigids.size()!=1)throw new AssertionError("missing ordinary jigsaw rigid");
        var beard=new StructureBeardifier(rigids,joints);
        if(beard.affected().minY()!=ground-12||beard.affected().maxY()!=ground+11)throw new AssertionError("ground-relative bounds");
        if(beard.value(8,ground-5,8)<=0)throw new AssertionError("old artificial cut lost support");
        var generated=generator.chunk(0,0,level,beard::value);
        int changes=0;
        var pos=new ChunkPos(0,0);
        var doc=ChunkNbtDocument.createFull(pos,-4);
        var fields=new java.util.LinkedHashMap<>(doc.tag().children());
        fields.put("status",new StringTag("minecraft:terrain"));
        doc=doc.withTag(new CompoundTag(fields));
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        for(int sy=-4;sy<20;sy++){
            var section=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
            for(int dy=0;dy<16;dy++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int y=sy*16+dy,after=generated.state(x,y,z);
                if(after!=original.state(x,y,z))changes++;
                section.set(x,dy,z,after);
            }
            doc=doc.withSection(ChunkSectionNbt.create(sy).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,section));
        }
        if(changes==0)throw new AssertionError("ordinary terrain fill did not consume shifted native density");
        var folder=java.nio.file.Files.createTempDirectory("beard-native-terrain");
        try{
            try(var f=AnvilRegionFile.open(folder,0,0,true)){doc.writeTo(f,AnvilCompression.DEFLATE,71);}
            try(var f=AnvilRegionFile.openReadOnly(folder,0,0)){
                var cold=ChunkNbtDocument.read(f.read(pos).orElseThrow());
                int[] restored=SavedTerrainColumns.blocks(cold,level);
                for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    if(restored[((y+64)<<8)|(z<<4)|x]!=generated.state(x,y,z))throw new AssertionError("physical terrain mismatch");
            }
        }finally{
            try(var paths=java.nio.file.Files.walk(folder)){
                for(var path:paths.sorted(java.util.Comparator.reverseOrder()).toList())java.nio.file.Files.deleteIfExists(path);
            }
        }
        System.out.println("ordinary worldgen caller: "+changes+" ground-delta adapted blocks; 98,304 physical terrain states exact on cold reopen");
    }
    private static void checkJunctions() {
        var box=new Box(-18,22,-18,10,31,10);
        var rigid=new ArrayList<Rigid>();
        var points=new ArrayList<Point>();
        var in=new CompoundTag(Map.of("source_x",new IntTag(-11),"source_ground_y",new IntTag(27),"source_z",new IntTag(26)));
        var excluded=new CompoundTag(Map.of("source_x",new IntTag(-12),"source_ground_y",new IntTag(20),"source_z",new IntTag(12)));
        var junction=new ListTag(10,List.of(in,excluded));
        for(String projection:List.of("rigid","terrain_matching")) {
            var piece=new StructureStarts.Piece("minecraft:jigsaw",box,-1,1,Map.of("pool_element",
                    new CompoundTag(Map.of("projection",new StringTag(projection))),"ground_level_delta",new IntTag(2),"junctions",junction));
            StructureReferences.gather(piece,StructureBeardifier.BEARD_BOX,0,0,rigid,points);
        }
        if(!rigid.equals(List.of(new Rigid(box,StructureBeardifier.BEARD_BOX,2)))
                ||!points.equals(List.of(new Point(-11,27,26),new Point(-11,27,26))))
            throw new AssertionError("projection or strict junction boundary");
    }
}
