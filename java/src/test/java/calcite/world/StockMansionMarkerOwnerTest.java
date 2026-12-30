package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Actual stock mansion rooms, Mage, Warrior and Group of Allays marker placement (detached only). */
public final class StockMansionMarkerOwnerTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,96);
    private static final String[] TURNS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final String[] MIRRORS={"NONE","LEFT_RIGHT","FRONT_BACK"};
    private static FeatureRegion region(FeatureFacts facts,int cx,int cz,long seed){return region(facts,cx,cz,seed,0);}
    static FeatureRegion region(FeatureFacts facts,int cx,int cz,long seed,int sea){
        var chunks=new ArrayList<FeatureRegion.Chunk>();int stone=SurfaceAssets.state("minecraft:stone"),water=SurfaceAssets.state("minecraft:water");
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            int[] states=new int[LEVEL.height()*256],floor=new int[256],height=new int[256];
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int h=40+((((cx+dx)*16+x)*7+((cz+dz)*16+z)*3)&7);
                int i=z*16+x;floor[i]=h;height[i]=Math.max(h,sea);
                for(int y=0;y<height[i];y++)states[y*256+i]=y<h?stone:water;
            }
            chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,states,floor,height,
                    Collections.nCopies(6,List.<Integer>of()))));
        }
        return FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,(x,y,z)->"minecraft:plains",null,63,96,false);
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static String digest(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag compound){
            var sorted=new TreeMap<String,Tag>();compound.children().forEach((k,v)->sorted.put(k,canonical(v)));return new CompoundTag(sorted);
        }
        if(tag instanceof ListTag list)return new ListTag(list.elementType(),list.elements().stream().map(StockMansionMarkerOwnerTest::canonical).toList());
        return tag;
    }
    static StructureStarts.Piece piece(StockStructureTemplates.Template t,String name,int cx,int cz,int turn,int mirror){
        int loX=Integer.MAX_VALUE,hiX=Integer.MIN_VALUE,loZ=Integer.MAX_VALUE,hiZ=Integer.MIN_VALUE;
        for(int tx:new int[]{0,t.sizeX()-1})for(int tz:new int[]{0,t.sizeZ()-1}){
            int[] p=StructureStarts.transform(mirror==2?-tx:tx,mirror==1?-tz:tz,turn,0,0);
            loX=Math.min(loX,p[0]);hiX=Math.max(hiX,p[0]);loZ=Math.min(loZ,p[1]);hiZ=Math.max(hiZ,p[1]);
        }
        int x=(cx<<4)-loX,z=(cz<<4)-loZ,y=50;
        return new StructureStarts.Piece("minecraft:wmp",new StructureStarts.Box(x+loX,y,z+loZ,x+hiX,y+t.sizeY()-1,z+hiZ),
                -1,0,Map.of("TPX",new IntTag(x),"TPY",new IntTag(y),"TPZ",new IntTag(z),
                "Rot",new StringTag(TURNS[turn]),"Mi",new StringTag(MIRRORS[mirror]),"Template",new StringTag(name)));
    }
    private static String mismatch(ListTag expected,ListTag actual){
        if(expected.elements().size()!=actual.elements().size())return "count "+expected.elements().size()+"/"+actual.elements().size();
        for(int i=0;i<actual.elements().size();i++){
            var a=(CompoundTag)expected.elements().get(i);var b=(CompoundTag)actual.elements().get(i);
            if(a.equals(b))continue;
            var keys=new TreeSet<>(a.children().keySet());keys.addAll(b.children().keySet());var fields=new ArrayList<String>();
            for(String k:keys)if(!Objects.equals(a.children().get(k),b.children().get(k))){
                Tag u=a.children().get(k),v=b.children().get(k);
                if(u instanceof IntArrayTag x&&v instanceof IntArrayTag y)fields.add(k+" "+Arrays.toString(x.value())+"/"+Arrays.toString(y.value()));
                else fields.add(k+" "+u+"/"+v);
            }
            return "row "+i+" "+fields;
        }
        return "native order";
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null)StandaloneSkip.missing("stock feature facts and verified jigsaw bundle");
        var facts=FeatureFacts.open(Path.of(ff));var templates=StockStructureTemplates.open(Path.of(bundle));
        ByteBuffer ref=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var transcript=new ByteArrayOutputStream();var disk=new ByteArrayOutputStream();
        var folder=Files.createTempDirectory("stock-mansion-markers");int rows=0,cases=0,allays=0,evokers=0,vindicators=0;
        try{
            for(String name:List.of("2x2_a1","2x2_b1"))for(long[] setup:new long[][]{{0,0,1},{-17,3,47}})for(int direction=0;direction<4;direction++)for(int mirror=0;mirror<3;mirror++){
                int cx=(int)setup[0],cz=(int)setup[1];long seed=setup[2];var center=new ChunkPos(cx,cz);
                var r=region(facts,cx,cz,seed);var p=piece(templates.template("minecraft:woodland_mansion/"+name),name,cx,cz,direction,mirror);
                var placer=WorldgenRandom.xoroshiro(27);
                var owner=new StructureTemplatePlacement(templates,facts,r,cx,cz);
                owner.place(p,placer,new FeatureRegion.Pos(cx<<4,50,cz<<4));
                var c=r.chunk(cx<<4,cz<<4);String label=name+"/"+cx+","+cz+"/"+direction+"/"+mirror;
                for(int i=0;i<c.blocks.length;i++){word(transcript,c.blocks[i]);if(ref!=null){int e=ref.getInt();if(e!=c.blocks[i])throw new AssertionError(label+" state at "+i+" "+e+"/"+c.blocks[i]);}}
                int a=placer.nextInt(),b=r.regionRandom().nextInt(),ea=ref==null?a:ref.getInt(),eb=ref==null?b:ref.getInt();
                word(transcript,a);word(transcript,b);
                var residents=FeatureRegion.entityTags(center,c);
                var list=new ListTag(residents.isEmpty()?0:10,new ArrayList<Tag>(residents));
                byte[] payload=NbtCodec.writeNetwork(canonical(list));
                if(ref!=null){
                    byte[] expected=new byte[ref.getInt()];ref.get(expected);
                    var nativeList=(ListTag)NbtCodec.readNetwork(expected);
                    if(!Arrays.equals(payload,NbtCodec.writeNetwork(canonical(nativeList))))
                        throw new AssertionError(label+" "+mismatch(nativeList,list)+" caller RNG "+ea+"/"+a+" region "+eb+"/"+b);
                    check(ea==a&&eb==b,label+" RNG");
                }
                word(transcript,payload.length);transcript.write(payload);
                byte[] bytes=NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(center,residents)));
                try(var mca=AnvilRegionFile.open(folder,center.regionX(),center.regionZ(),false)){
                    mca.write(center,bytes,AnvilCompression.DEFLATE,123);
                }
                try(var mca=AnvilRegionFile.open(folder,center.regionX(),center.regionZ(),false)){
                    byte[] body=mca.read(center).orElseThrow();check(Arrays.equals(bytes,body),"cold mansion entity sidecar bytes");
                    check(EntityChunkData.readCurrent(center,(CompoundTag)NbtCodec.readNamed(body,NbtCodec.DEFAULT_LIMITS).tag()).entities().equals(residents),"cold mansion entity sidecar");
                }
                word(disk,bytes.length);disk.write(bytes);
                rows+=residents.size();cases++;
                for(var row:residents)switch(((StringTag)row.children().get("id")).value()){
                    case "minecraft:allay" -> allays++;
                    case "minecraft:vindicator" -> vindicators++;
                    case "minecraft:evoker" -> evokers++;
                    default -> throw new AssertionError("unexpected stock mansion marker");
                }
            }
            if(ref!=null)check(!ref.hasRemaining(),"native trailing bytes");
        }finally{
            try(var paths=Files.walk(folder)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
        check(cases==48&&rows==324&&allays==228&&vindicators==72&&evokers==24,"native marker coverage");
        check(transcript.size()==4948848&&digest(transcript.toByteArray()).equals(
                "500f6b9c5343850f99c162a33f7eae4de93f39b49d3b21e796613c831d96e377"),"native mansion marker transcript");
        System.out.printf("%d placements, %d mobs (%d allays, %d vindicators, %d evokers), %d bytes sha256 %s; %d cold bytes sha256 %s%n",cases,rows,allays,vindicators,evokers,transcript.size(),digest(transcript.toByteArray()),disk.size(),digest(disk.toByteArray()));
    }
}
