package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Native metadata fixture and actual persisted generation lighting; never a live custom cohort. */
public final class DeclaredLightFlagsTest {
    private static final ChunkPos CENTER=new ChunkPos(-1,2);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,16);
    private static final int BASE=GeneratedBlockRegistry.stock().names().size();
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names(){
        public String name(int id){throw new AssertionError("unexpected tick");}
        public int id(String name){throw new AssertionError("unexpected tick");}
    };
    private static final SavedChunkTicks TICKS=new SavedChunkTicks(NAMES,NAMES);

    public static void main(String[] args)throws Exception {
        var definitions=new ArrayList<GeneratedBlockDeclarations.Definition>();
        var witnesses=new ArrayList<String[]>();
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(DeclaredLightFlagsTest.class.getResourceAsStream(
                "declared-light-flags-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=in.readLine())!=null;){
                var f=line.split("\t",-1);
                if(f[0].equals("definition"))definitions.add(new GeneratedBlockDeclarations.Definition(f[1],snbt(f[2])));
                else if(f[0].equals("state"))witnesses.add(f);
                else throw new AssertionError("unknown native row");
            }
        }
        var bound=GeneratedBlockDeclarations.bind(definitions);var registry=bound.registry();var light=registry.lighting();
        eq(witnesses.size(),29);eq(light.stateCount(),BASE+29);
        long compared=0;
        for(var f:witnesses){
            int state=Integer.parseInt(f[1]);
            eq(state,BASE+(int)(compared/(13L*light.stateCount())));
            eq(light.dampening(state),Integer.parseInt(f[2]));
            eq(light.emission(state),Integer.parseInt(f[3]));
            eq(light.usesShape(state),f[4].equals("1"));
            var bytes=new byte[13*light.stateCount()];int at=0;
            for(int other=0;other<light.stateCount();other++){
                for(int dir=0;dir<6;dir++){
                    bytes[at++]=(byte)(light.occluded(state,other,dir)?16:light.dampening(other));
                    bytes[at++]=(byte)(light.occluded(other,state,dir)?16:light.dampening(state));
                }
                bytes[at++]=(byte)(LightStateChanges.differ(light,state,other)?1:0);
            }
            eq(bytes.length,Integer.parseInt(f[5]));
            eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),f[6]);
            compared+=bytes.length;
        }
        var stock=LightStates.vanilla26_4_1();
        for(int s=0;s<BASE;s++){
            eq(light.properties(s),stock.properties(s));eq(light.usesShape(s),stock.usesShape(s));
        }
        var reversed=new ArrayList<>(definitions);Collections.reverse(reversed);
        var rebound=GeneratedBlockDeclarations.bind(reversed).registry();
        var root=Files.createTempDirectory("declared-light-flags");
        int physical=0;
        try{
            for(String mode:List.of("inherit","no_occlude","no_shape","restore")){
                var one=root.resolve(mode+"-a");var two=root.resolve(mode+"-b");Files.createDirectories(one);Files.createDirectories(two);
                byte[] first=saveRead(one,registry,mode);byte[] second=saveRead(two,rebound,mode);
                if(!Arrays.equals(first,second))throw new AssertionError("rebound registry changed light for "+mode);
                var old=SavedChunkFeed.readStored(one,new SavedChunkFeed.Dimension(0,1,true),CENTER,rebound).orElseThrow();
                eq(old.world().block(7,8,7),roof(rebound,mode));
                if(!Arrays.equals(first,lightBytes(old)))throw new AssertionError("cold light bytes differ "+mode);
                physical+=first.length*3;
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        for(String raw:List.of("{occlusion:63}","{skylight:true}","{shape_occludes:\"wrong\"}","{occludes:{}}",
                "{states:[{occlusion:0}]}")){
            try{GeneratedBlockDeclarations.bind(List.of(new GeneratedBlockDeclarations.Definition("probe:slab",snbt(raw))));
                throw new AssertionError("unsupported declaration accepted: "+raw);}
            catch(IllegalArgumentException|UnsupportedOperationException expected){}
        }
        System.out.println("declared native light flags: "+witnesses.size()+" states, "+compared+" paired native bytes, "+physical+
                " exact physical light bytes across two generated worlds/cold rebind, distinct roof passage, stock prefix retained");
    }
    private static CompoundTag snbt(String raw){
        var read=CommandSnbtPrefix.read(raw,0).orElseThrow();
        if(!(read.value() instanceof CompoundTag c)||read.end()!=raw.length())throw new AssertionError("invalid SNBT witness: "+raw);
        return c;
    }
    private static int roof(GeneratedBlockRegistry registry,String mode){
        return registry.names().decode(new CompoundTag(Map.of("id",new StringTag("probe:slab"),
                "properties",new CompoundTag(Map.of("type",new StringTag("bottom"),"mode",new StringTag(mode))))));
    }
    private static byte[] saveRead(Path dir,GeneratedBlockRegistry registry,String mode)throws Exception{
        int roof=roof(registry,mode),glow=registry.names().decode(new StringTag("minecraft:glowstone"));
        var neighbors=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        int width=48,height=16;int[] volume=new int[width*height*width];
        for(var pos:FeatureDependencyPlan.window(CENTER,1)){
            var properties=registry.properties();var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,properties.biomeCount(),properties.plainsBiome());
            for(var near:FeatureDependencyPlan.window(pos,1))quarts.put(near,List.of(plains));
            var terrain=TerrainHandoff.assembleFlat(pos,LEVEL,new int[]{},1,quarts,properties);
            var column=terrain.column();
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                column.setBlock(x,8,z,roof);
                volume[(8*width+(pos.z()-CENTER.z()+1)*16+z)*width+(pos.x()-CENTER.x()+1)*16+x]=roof;
            }
            if(pos.equals(CENTER)){column.setBlock(7,9,7,glow);volume[(9*width+23)*width+23]=glow;}
            neighbors.put(pos,new FreshStockDecoration.Column(terrain,EMPTY));
        }
        var saved=FreshStockLighting.finishStorage(CENTER,neighbors,true,TICKS,92,registry);
        try(var region=AnvilRegionFile.open(dir,CENTER.regionX(),CENTER.regionZ(),true)){
            saved.document().writeTo(region,AnvilCompression.DEFLATE,11);
        }
        var body=SavedChunkFeed.readStored(dir,new SavedChunkFeed.Dimension(0,1,true),CENTER,registry).orElseThrow();
        eq(body.world().block(7,8,7),roof);eq(body.world().block(7,9,7),glow);
        eq(body.document().tag().children().get("isLightOn"),new ByteTag((byte)1));
        eq(body.document().tag().children().get("LastUpdate"),new LongTag(92));
        boolean pass=mode.equals("no_occlude")||mode.equals("no_shape");
        eq(body.sky().get(1).get(8,7,7),pass?15:0);
        eq(body.block().get(1).get(7,7,7),pass?13:0);
        // Independent dense rectangular solver on the same actual 3x3 geometry.
        var dense=new LightVolume(width,height,width,volume,true,registry.lighting());
        if(!Arrays.equals(body.block().get(1).toBytes(),dense.blockSection(16,0,16).toBytes())||
                !Arrays.equals(body.sky().get(1).toBytes(),dense.skySection(16,0,16).toBytes()))
            throw new AssertionError("fresh physical center differs from dense light for "+mode);
        try {SavedChunkFeed.vanilla(dir,new SavedChunkFeed.Dimension(0,1,true),FreshStockLighting::project).read(CENTER);
            throw new AssertionError("stock projection accepted local custom state");}
        catch(IOException expected){}
        return lightBytes(body);
    }
    private static byte[] lightBytes(SavedChunkFeed.StoredColumn body)throws IOException{
        var out=new ByteArrayOutputStream();
        for(var family:List.of(body.sky(),body.block()))for(var layer:family){
            out.write(layer==null?0:1);if(layer!=null)out.write(layer.toBytes());
        }
        return out.toByteArray();
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
}
