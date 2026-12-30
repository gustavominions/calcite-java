package calcite.world;

import calcite.test.StandaloneSkip;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Actual stock generator-owned packed sections, counts, four finals and physical Anvil. */
public final class NativeStockGeneratedSectionsTest {
    private static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    private static final GeneratedBlockRegistry BLOCKS=GeneratedBlockRegistry.stock();
    private static final int PLAINS=PROPS.plainsBiome();
    record Sample(int id,ChunkPos pos,NoiseTerrain.Chunk terrain){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static List<Sample> samples()throws Exception{
        String asset=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(asset==null)StandaloneSkip.missing("verified stock surface assets");
        var surfaces=SurfaceAssets.open(Path.of(asset));var rows=new ArrayList<Sample>();
        int id=0;
        for(String preset:List.of("overworld","amplified","nether","end")){
            var source=ClimateBiomeSource.read(preset.equals("end")?Map.of("type","minecraft:the_end"):
                    Map.of("type","minecraft:multi_noise","preset",preset.equals("nether")?"minecraft:nether":"minecraft:overworld"));
            int low=id<2?-64:0, h=id<2?384:256;long seed=id%2==0?42:-47;
            var pos=new ChunkPos(id==3?65:-3+id,id==1?81:5);
            rows.add(new Sample(id++,pos,new SurfaceTerrain(surfaces,preset,seed,source,null).chunk(pos.x(),pos.z(),new NoiseTerrain.Level(low,h))));
        }
        int stone=SurfaceAssets.state("minecraft:stone"),water=SurfaceAssets.state("minecraft:water"),grass=SurfaceAssets.state("minecraft:grass_block"),ore=SurfaceAssets.state("minecraft:iron_ore");
        int cave=SurfaceAssets.state("minecraft:cave_air"),voidAir=SurfaceAssets.state("minecraft:void_air");
        int[] four=new int[4*4096];Arrays.fill(four,4096,8192,stone);
        for(int i=8192;i<12288;i++)four[i]=i%19==0?water:(i%7==0?grass:stone);
        for(int i=12288;i<four.length;i++)four[i]=i%3==0?ore:stone;
        rows.add(new Sample(4,new ChunkPos(-13,7),synthetic(-32,four)));
        int[] kinds={8,16,17,255,256,257};int[] many=new int[kinds.length*4096];
        for(int s=0;s<kinds.length;s++)for(int i=0;i<4096;i++)many[s*4096+i]=1+(i%kinds[s]);
        rows.add(new Sample(5,new ChunkPos(-12,7),synthetic(-64,many)));
        int[] special=new int[4*4096];int[] types={cave,voidAir,water,grass,SurfaceAssets.state("minecraft:oak_leaves"),SurfaceAssets.state("minecraft:lava"),SurfaceAssets.state("minecraft:wheat"),stone};
        for(int i=0;i<4096;i++)special[i]=(i%2==0?cave:voidAir);
        for(int i=4096;i<8192;i++)special[i]=types[(i*17+(i>>8))%types.length];
        Arrays.fill(special,8192,12288,cave);special[16383]=water;special[12288+14*256+11]=grass;
        rows.add(new Sample(6,new ChunkPos(-11,7),synthetic(0,special)));
        rows.add(new Sample(7,new ChunkPos(-2,3),new NoiseTerrain("overworld",42).chunk(-2,3,new NoiseTerrain.Level(-16,32))));
        int[] wide17=new int[8192];for(int i=0;i<4096;i++)wide17[i]=i%17+1;
        rows.add(new Sample(8,new ChunkPos(2,-1),synthetic(-16,wide17)));
        return rows;
    }
    private static NoiseTerrain.Chunk synthetic(int low,int[] states){
        var l=new NoiseTerrain.Level(low,states.length/256);int[] floor=new int[256],surface=new int[256];Arrays.fill(floor,low);Arrays.fill(surface,low);
        var marks=new ArrayList<List<Integer>>();
        for(int y=0;y<l.height();y++)for(int col=0;col<256;col++){
            int v=states[y*256+col];if(PROPS.height(v,WorldChunk.Heightmap.WORLD_SURFACE_WG.mask()))surface[col]=low+y+1;
            if(PROPS.height(v,WorldChunk.Heightmap.OCEAN_FLOOR_WG.mask()))floor[col]=low+y+1;
        }
        for(int i=0;i<l.height()/16;i++)marks.add(List.of());return new NoiseTerrain.Chunk(l,states,floor,surface,List.copyOf(marks));
    }
    static TerrainHandoff.Unlit assemble(Sample s){
        var q=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();int ns=s.terrain.level().height()/16;
        var palette=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,PROPS.biomeCount(),PLAINS);
        var values=Collections.nCopies(ns,palette);
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)q.put(new ChunkPos(s.pos.x()+x,s.pos.z()+z),values);
        return TerrainHandoff.assemble(s.pos,s.terrain,42,q);
    }
    private static void emit(List<Sample> samples,Path path)throws IOException{
        try(var out=new DataOutputStream(Files.newOutputStream(path))){
            out.writeInt(Integer.reverseBytes(samples.size()));
            for(var a:samples){var l=a.terrain.level();for(int n:new int[]{a.id,l.minY(),l.height()})out.writeInt(Integer.reverseBytes(n));
                for(int v:a.terrain.copyBlocks())out.writeShort(Short.reverseBytes((short)v));}
        }
    }
    private static byte[] bytes(ByteBuffer b){byte[] out=new byte[b.getInt()];b.get(out);return out;}
    private static long[] longs(ByteBuffer b){long[] out=new long[b.getInt()];for(int i=0;i<out.length;i++)out[i]=b.getLong();return out;}
    private static RuntimePalette.DiskData disk(ByteBuffer b){int[] keys=new int[b.getInt()];for(int i=0;i<keys.length;i++)keys[i]=b.getInt();long[] w=longs(b);return new RuntimePalette.DiskData(keys,w.length==0?null:w);}
    private static void same(RuntimePalette.DiskData a,RuntimePalette.DiskData b,String why){check(Arrays.equals(a.palette(),b.palette())&&Arrays.equals(a.data(),b.data()),why);}
    public static void main(String[] args)throws Exception{
        var samples=samples();
        if(args.length==2&&args[0].equals("--emit")){emit(samples,Path.of(args[1]));return;}
        boolean audit=args.length==2&&args[0].equals("--audit");byte[] nativeData;
        if(audit||args.length==1)nativeData=Files.readAllBytes(Path.of(args[audit?1:0]));
        else if(args.length==0){try(var zip=new java.util.zip.GZIPInputStream(Objects.requireNonNull(NativeStockGeneratedSectionsTest.class.getResourceAsStream("stock-generated-sections-native.bin.gz")))){nativeData=zip.readAllBytes();}}
        else throw new IllegalArgumentException("optional native reference rows");
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(nativeData));
        check(sha.equals("7ead73bff1ee21acc3b38dda413defc3802e9c37f7dcbeadb6a0ea352c909b5a"),"native generator fixture identity");
        var in=ByteBuffer.wrap(nativeData).order(ByteOrder.LITTLE_ENDIAN);check(in.getInt()==samples.size(),"native profile count");
        int wrong=0,sections=0,cold=0,wireBytes=0,packetBytes=0;long cells=0;
        Path dir=Files.createTempDirectory("stock-generated-sections");
        try{
            for(var s:samples){
                var body=assemble(s);var owner=body.column();int n=owner.sectionCount();check(in.getInt()==s.id&&in.getInt()==n,"native profile header");
                byte[] wire=bytes(in),packet=bytes(in);wireBytes+=wire.length;packetBytes+=packet.length;
                boolean bad=!Arrays.equals(wire,owner.writeSections())||!Arrays.equals(packet,owner.writePacketSections());
                if(bad){wrong++;System.out.println("native generated palette mismatch profile "+s.id+" byte "+Arrays.mismatch(packet,owner.writePacketSections()));}
                if(!audit)check(!bad,"native generator wire "+s.id);
                var physical=ChunkNbtDocument.createFull(s.pos,s.terrain.level().minY()>>4);var expected=new ArrayList<RuntimePalette.DiskData>();
                for(int j=0;j<n;j++){
                    var p=disk(in);expected.add(p);var c=new WorldChunk.Counts(in.getInt(),in.getInt(),in.getInt(),in.getInt());check(c.equals(owner.counts(j)),"native actual block counts "+s.id+"/"+j);
                    if(!audit){var section=body.storageSection((s.terrain.level().minY()>>4)+j,BLOCKS,true);
                        same(section.palette(RuntimePalette.Kind.BLOCK_STATES,BLOCKS.names()).orElseThrow().pack(),p,"native disk palette "+s.id+"/"+j);physical=physical.withSection(section);}
                }
                for(var map:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
                    check(Arrays.equals(longs(in),owner.heightWords(map)),"native dense final heightmap "+s.id+"/"+map);
                if(!audit&&(s.id==0||s.id==2||s.id>=4)){
                    try(var f=AnvilRegionFile.open(dir,s.pos.regionX(),s.pos.regionZ(),true)){physical.writeTo(f,AnvilCompression.DEFLATE,17);}
                    try(var f=AnvilRegionFile.open(dir,s.pos.regionX(),s.pos.regionZ(),false)){
                        var read=ChunkNbtDocument.readFrom(f,s.pos).orElseThrow();for(int j=0;j<n;j++)same(read.section((s.terrain.level().minY()>>4)+j).orElseThrow()
                                .palette(RuntimePalette.Kind.BLOCK_STATES,BLOCKS.names()).orElseThrow().pack(),expected.get(j),"native cold section "+s.id+"/"+j);
                    }cold++;
                }
                if(s.id==7){byte[] actual=owner.writeSections();var t=owner.counts(1);var mixed=Arrays.copyOfRange(actual,8,actual.length);var reference=ByteBuffer.allocate(20+mixed.length).putInt(t.nonEmpty()).putInt(t.ticking()).putInt(t.fluid()).putInt(t.tickingFluid()).putInt(mixed.length).put(mixed);System.out.println("generator mixed handoff test SHA "+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(reference.array())));}
                sections+=n;cells+=(long)n*4096;
            }
            check(!in.hasRemaining()&&sections==98&&cells==401408&&wireBytes==92869&&packetBytes==95589&&(audit||cold==7&&wrong==0),"native generator fixture coverage");
            System.out.printf("%d native columns, %d sections, %d cells, %d raw/%d packet bytes, %d wrong profiles, %d cold MCA, sha256 %s%n",samples.size(),sections,cells,wireBytes,packetBytes,wrong,cold,sha);
        }finally{try(var paths=Files.walk(dir)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
