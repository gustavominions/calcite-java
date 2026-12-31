package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

import static calcite.world.WorldChunk.Heightmap.*;

/** Direct pinned Beardifier.fill/add_to and stock fill_bearded, exact f32 and physical terrain. */
public final class StockBeardVolumeTest {
    record VolumeCase(StructureBeardifier beard,TerrainNoise.Volume volume,float[] filled,float[] added){}
    record TerrainCase(String preset,long seed,ChunkPos pos,NoiseTerrain.Level level,StructureBeardifier beard,
                       int[] blocks,int[] floor,int[] surface,List<List<Integer>> marks){}
    record Cases(List<VolumeCase> volumes,List<TerrainCase> terrain){}
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static StructureBeardifier input(ByteBuffer in){
        var rs=new ArrayList<StructureBeardifier.Rigid>();var js=new ArrayList<StructureBeardifier.Point>();
        int n=in.getInt();for(int i=0;i<n;i++){
            var box=new StructureStarts.Box(in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt());
            rs.add(new StructureBeardifier.Rigid(box,in.getInt(),in.getInt()));
        }
        n=in.getInt();for(int i=0;i<n;i++)js.add(new StructureBeardifier.Point(in.getInt(),in.getInt(),in.getInt()));
        return new StructureBeardifier(rs,js);
    }
    private static float[] nativeVolume(ByteBuffer in,TerrainNoise.Volume v){
        var out=new float[v.size()];
        for(int z=0;z<v.depth();z++)for(int x=0;x<v.width();x++)for(int y=0;y<v.height();y++)
            out[(x*v.depth()+z)*v.height()+y]=Float.intBitsToFloat(in.getInt());
        return out;
    }
    static float[] initial(TerrainNoise.Volume v){
        var out=new float[v.size()];int n=0;
        for(int z=0;z<v.depth();z++)for(int x=0;x<v.width();x++)for(int y=0;y<v.height();y++,n++)
            out[(x*v.depth()+z)*v.height()+y]=n%17==0?-0f:(n%19-9)*.125f;
        return out;
    }
    static Cases cases()throws Exception{
        byte[] raw;try(var stream=new GZIPInputStream(Objects.requireNonNull(StockBeardVolumeTest.class.getResourceAsStream("stock-beard-volume-native.bin.gz")))){raw=stream.readAllBytes();}
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals("997312a8e3fa2c1d973198d69bb753638911ceca7f22d41123b890eeaddd8dbb"),"native volume fixture identity");
        var in=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int n=in.getInt();var volumes=new ArrayList<VolumeCase>();
        for(int i=0;i<n;i++){
            var beard=input(in);var v=new TerrainNoise.Volume(in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt());
            volumes.add(new VolumeCase(beard,v,nativeVolume(in,v),nativeVolume(in,v)));
        }
        int m=in.getInt();var terrain=new ArrayList<TerrainCase>();
        for(int i=0;i<m;i++){
            byte[] b=new byte[in.getInt()];in.get(b);var preset=new String(b,java.nio.charset.StandardCharsets.US_ASCII);
            long seed=in.getLong();var pos=new ChunkPos(in.getInt(),in.getInt());var level=new NoiseTerrain.Level(in.getInt(),in.getInt());var beard=input(in);
            int[] blocks=new int[in.getInt()],floor=new int[256],surface=new int[256];
            for(int j=0;j<blocks.length;j++)blocks[j]=in.getInt();for(int j=0;j<256;j++)floor[j]=in.getInt();for(int j=0;j<256;j++)surface[j]=in.getInt();
            int sections=in.getInt();var marks=new ArrayList<List<Integer>>();
            for(int j=0;j<sections;j++){var row=new ArrayList<Integer>();int count=in.getInt();for(int k=0;k<count;k++)row.add(in.getInt());marks.add(List.copyOf(row));}
            terrain.add(new TerrainCase(preset,seed,pos,level,beard,blocks,floor,surface,List.copyOf(marks)));
        }
        check(!in.hasRemaining()&&n==9&&m==2,"native witness complete");
        return new Cases(List.copyOf(volumes),List.copyOf(terrain));
    }
    static void same(float[] a,float[] b,String what){
        check(a.length==b.length,"volume size");
        for(int i=0;i<a.length;i++)if(Float.floatToRawIntBits(a[i])!=Float.floatToRawIntBits(b[i]))throw new AssertionError(what+" index "+i+
                " expected "+Integer.toHexString(Float.floatToRawIntBits(a[i]))+" got "+Integer.toHexString(Float.floatToRawIntBits(b[i])));
    }
    static void scalar(StructureBeardifier b,float[] out,TerrainNoise.Volume v){
        for(int x=0;x<v.width();x++)for(int z=0;z<v.depth();z++)for(int y=0;y<v.height();y++)
            out[(x*v.depth()+z)*v.height()+y]+=b.value(v.x()+x*v.stepX(),v.y()+y*v.stepY(),v.z()+z*v.stepZ());
    }
    private static int volumes(List<VolumeCase> cases){
        int cells=0;
        for(int s=0;s<cases.size();s++){
            var row=cases.get(s);var a=new float[row.volume.size()];var b=initial(row.volume);
            check(row.beard.addTo(a,row.volume)&&row.beard.addTo(b,row.volume),"supported native volume");
            same(row.filled,a,"native filled "+s);same(row.added,b,"native add_to "+s);
            var base=new float[row.volume.size()];scalar(row.beard,base,row.volume);same(row.filled,base,"original independent scalar samples "+s);
            cells+=a.length;
        }
        var guard=new float[]{3,-0f};var odd=new TerrainNoise.Volume(2,1,1,Integer.MAX_VALUE-1,0,0,3,1,1);
        check(!cases.getFirst().beard.addTo(guard,odd)&&Float.floatToRawIntBits(guard[1])==0x80000000&&guard[0]==3,"wrapping detached volume refusal leaves input untouched");
        return cells;
    }
    private static void terrain(TerrainCase row,Path folder)throws Exception{
        var g=new NoiseTerrain(row.preset,row.seed);var level=row.level;var at=row.pos;
        var actual=g.chunk(at.x(),at.z(),level,row.beard);
        var base=g.chunk(at.x(),at.z(),level,row.beard::value);
        var a=actual.copyBlocks();int nativeDiff=0,scalarDiff=0;
        for(int i=0;i<a.length;i++)if(a[i]!=row.blocks[i])nativeDiff++;
        int[] scalar=base.copyBlocks();for(int i=0;i<a.length;i++)if(a[i]!=scalar[i])scalarDiff++;
        check(nativeDiff==0&&scalarDiff==0,"native actual fill "+row.preset+" blocks native "+nativeDiff+" scalar "+scalarDiff);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            int i=z*16+x;check(actual.oceanFloor(x,z)==row.floor[i]&&actual.worldSurface(x,z)==row.surface[i]&&
                    actual.oceanFloor(x,z)==base.oceanFloor(x,z)&&actual.worldSurface(x,z)==base.worldSurface(x,z),"native fill heights");
        }
        check(row.marks.size()==level.height()/16,"native mark sections");
        for(int s=0;s<row.marks.size();s++){
            int y=(level.minY()>>4)+s;check(actual.fluidUpdates(y).equals(row.marks.get(s))&&actual.fluidUpdates(y).equals(base.fluidUpdates(y)),"native ordered marks");
        }
        var doc=ChunkNbtDocument.createFull(at,level.minY()>>4);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("status",new StringTag("minecraft:terrain"));doc=doc.withTag(new CompoundTag(fields));
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();var packer=new StockGeneratedSections();
        for(int sy=0;sy<level.height()/16;sy++){
            var packed=packer.pack(a,sy*4096).palette();
            doc=doc.withSection(ChunkSectionNbt.create((level.minY()>>4)+sy).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,packed));
        }
        try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
            var cold=ChunkNbtDocument.read(file.read(at).orElseThrow());
            check(Arrays.equals(row.blocks,SavedTerrainColumns.blocks(cold,level)),"native actual physical terrain");
        }
    }
    public static void main(String[] args)throws Exception{
        var c=cases();int samples=volumes(c.volumes);var folder=Files.createTempDirectory("stock-beard-volume");
        try{
            int cells=0;for(var row:c.terrain){terrain(row,folder);cells+=row.blocks.length;}
            System.out.printf("9 native volume cases, %d values and add_to receipts, %d exact native stock filled blocks, 2 cold physical terrain columns%n",
                    samples,cells);
        }finally{try(var files=Files.walk(folder)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
