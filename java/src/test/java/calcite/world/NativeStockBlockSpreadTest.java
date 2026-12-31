package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Native whole 4x4 Starts jobs, exact existing scalar and block owners,
 * and cold ordinary stock STRUCTURE_STARTS metadata. */
public final class NativeStockBlockSpreadTest {
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    record Spec(long seed,String settings,int low,int height,String fixed,boolean flat){}
    static final List<Spec> SPECS=List.of(new Spec(42,"overworld",-64,384,null,false),
            new Spec(20261110,"overworld",-64,384,"plains",false),
            new Spec(42,"nether",0,256,"nether_wastes",false),new Spec(-43,"overworld",-64,384,"plains",true));
    static StructureStarts owner(Spec s,SurfaceAssets surfaces,StructureAssets assets,JigsawPools pools,boolean spread){
        var level=new NoiseTerrain.Level(s.low(),s.height());
        var source=ClimateBiomeSource.read(s.fixed()==null?Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"):
                Map.of("type","minecraft:fixed","biome","minecraft:"+s.fixed()));
        StructureStarts owner;
        if(s.flat()){
            var selected=Set.of("minecraft:strongholds","minecraft:villages");
            var flat=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
                new FlatWorldSettings.Layer(2,"minecraft:dirt"),new FlatWorldSettings.Layer(1,"minecraft:grass_block")),
                "minecraft:plains",List.copyOf(selected),false,false);
            var p=StructurePlacements.forFlat(assets,s.seed(),source,selected);
            owner=new StructureStarts(surfaces,assets,p,s.seed(),level,flat,source,pools);
        }else owner=new StructureStarts(surfaces,assets,new StructurePlacements(assets,s.settings(),s.seed(),source),s.seed(),s.settings(),level,source,pools);
        return spread?owner.withNativeBlockSpreads():owner;
    }
    static List<List<StructureStarts.Start>> scalarBlock(StructureStarts owner,int bx,int bz){
        var rows=new ArrayList<List<StructureStarts.Start>>(16);
        for(int z=bz*4;z<bz*4+4;z++)for(int x=bx*4;x<bx*4+4;x++)rows.add(owner.startsAt(x,z));
        return rows;
    }
    static List<CompoundTag> tags(List<StructureStarts.Start> starts){
        var entries=new ArrayList<CompoundTag>();
        for(var start:starts){var fields=new HashMap<>(start.tag().children());fields.put("id",new StringTag(start.id()));entries.add(new CompoundTag(fields));}
        return List.copyOf(entries);
    }
    private static void same(List<CompoundTag> expected,List<CompoundTag> actual,String label){
        if(!expected.equals(actual)){
            var a=expected.stream().map(t->t.children().get("id")).toList();
            var b=actual.stream().map(t->t.children().get("id")).toList();
            throw new AssertionError(label+" expected ids "+a+" actual "+b);
        }
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path dir=Path.of(path);
        var bundle=VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar"));
        var assets=StructureAssets.open(dir.resolve("structures.json.gz"),bundle);
        var surfaces=SurfaceAssets.open(dir.resolve("surface.json.gz"));var pools=JigsawPools.openStock(bundle);
        byte[] raw;
        try(var in=new GZIPInputStream(Objects.requireNonNull(NativeStockBlockSpreadTest.class.getResourceAsStream("native-stock-block-spread.bin.gz")))){raw=in.readAllBytes();}
        var input=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int blocks=0,chunks=0,starts=0,pieces=0,cold=0;var ids=new TreeSet<String>();
        Path root=Files.createTempDirectory("stock-block-spread");
        try{
            for(int si=0;si<SPECS.size();si++){
                check(input.getInt()==si,"native spec index");var s=SPECS.get(si);int n=input.getInt();
                var a=owner(s,surfaces,assets,pools,false);var b=owner(s,surfaces,assets,pools,true);
                Path folder=Files.createDirectory(root.resolve(Integer.toString(si)));
                for(int row=0;row<n;row++){
                    int bx=input.getInt(),bz=input.getInt();var nativeRows=new ArrayList<List<CompoundTag>>(16);
                    for(int i=0;i<16;i++){
                        int count=input.getInt();var nativeStarts=new ArrayList<CompoundTag>(count);
                        for(int c=0;c<count;c++){byte[] data=new byte[input.getInt()];input.get(data);nativeStarts.add((CompoundTag)NbtCodec.readNamed(data,NbtCodec.DEFAULT_LIMITS).tag());}
                        nativeRows.add(nativeStarts);
                    }
                    var scalar=scalarBlock(a,bx,bz);var batched=b.startsBlock(bx,bz);
                    for(int i=0;i<16;i++){
                        var at=new ChunkPos(bx*4+(i&3),bz*4+(i>>2));var expected=nativeRows.get(i);
                        same(tags(scalar.get(i)),tags(batched.get(i)),"scalar vs block "+si+" "+at);
                        same(expected,tags(batched.get(i)),"actual native job "+si+" "+at);chunks++;
                        if(expected.isEmpty())continue;
                        starts+=expected.size();
                        for(var start:batched.get(i)){ids.add(start.id());pieces+=start.pieces().size();}
                        var data=new CompoundTag(Map.of("starts",StructureStarts.keyedTags(batched.get(i)),"References",new CompoundTag(Map.of())));
                        var doc=ChunkNbtDocument.createStructureStarts(at,s.low()>>4,s.height()>>4,data);
                        try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
                        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
                            var reopened=ChunkNbtDocument.readFrom(file,at).orElseThrow();
                            check(Arrays.equals(doc.bytes(),reopened.bytes()),"cold block starts bytes "+at);
                            var stored=(CompoundTag)((CompoundTag)reopened.tag().children().get("structures")).children().get("starts");
                            for(var entry:expected){var fields=new HashMap<>(entry.children());var id=(StringTag)fields.remove("id");check(new CompoundTag(fields).equals(stored.children().get(id.value())),"cold native complete start");}
                        }
                        cold++;
                    }
                    blocks++;
                }
            }
            check(!input.hasRemaining()&&chunks==blocks*16&&cold>0,"native job extent");
            var a=owner(SPECS.get(2),surfaces,assets,pools,false);var b=owner(SPECS.get(2),surfaces,assets,pools,true);
            for(var at:List.of(new ChunkPos(19,30),new ChunkPos(20,30),new ChunkPos(19,31))){
                var scalar=new StructureReferences(assets,a,at.x(),at.z());var spread=new StructureReferences(assets,b,at.x(),at.z());
                check(scalar.saved().equals(spread.saved()),"unchanged real adjacent reference order "+at);
                for(int z=at.z()-8;z<=at.z()+8;z++)for(int x=at.x()-8;x<=at.x()+8;x++)
                    same(tags(a.startsAt(x,z)),tags(b.startsAt(x,z)),"same full start in existing reference window");
            }
            var fixed=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
            var p=new StructurePlacements(assets,"overworld",42,fixed);
            int checks=0;
            for(int bx:new int[]{-468749,-32,-1,0,5,468749})for(int bz:new int[]{-18,-1,0,17}){
                var spread=p.prepareBlockSpread(bx*4,bz*4);
                for(int z=bz*4;z<bz*4+4;z++)for(int x=bx*4;x<bx*4+4;x++)
                    for(int ei=0;ei<p.eligible().size();ei++){
                        check(p.canStart(p.eligible().get(ei),x,z)==spread.permits(ei,x,z),"original reducer/exclusion/ring path "+ei+" / "+x+" / "+z);checks++;
                    }
                try{spread.permits(0,bx*4+4,bz*4);throw new AssertionError("foreign coordinate admitted");}catch(IllegalArgumentException expected){}
            }
            check(checks>0,"mask controls");
            System.out.println("native candidate controls: "+checks+" scalar-equivalent signed/window-edge placement decisions, three actual adjacent reference windows");
            System.out.println("native 4x4 Starts: "+blocks+" jobs, "+chunks+" columns, "+starts+" starts, "+pieces+" pieces, "+cold+" cold slots, types "+ids);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
