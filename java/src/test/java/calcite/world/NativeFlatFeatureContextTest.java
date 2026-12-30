package calcite.world;

import calcite.game.ScheduledBlockTicks.Saved;
import calcite.test.StandaloneSkip;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual native rank-closed Region registered stock flat decoration and cold FULL storage. */
public final class NativeFlatFeatureContextTest {
    record Spec(String biome,String solid,String top,int low,int height,int thickness,long seed,int cx,int cz,
                boolean features,boolean lakes){}
    static final List<Spec> SPECS=List.of(
            new Spec("plains","stone","stone",64,128,112,42,0,0,true,false),
            new Spec("plains","stone","stone",-32,128,112,-873421,-3,5,true,false),
            new Spec("desert","stone","sand",96,64,50,548373029,2,-2,true,false),
            new Spec("nether_wastes","netherrack","netherrack",48,96,84,42,1,-4,true,false),
            new Spec("plains","stone","stone",64,128,112,548373029,17,-9,false,true),
            new Spec("desert","stone","sand",-64,384,60,548373029,0,0,true,false));
    static final List<WorldChunk.Heightmap> HEIGHTS=List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
            WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES);
    static void require(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    static List<Saved> ticks(ByteBuffer b){
        int count=b.getInt();var rows=new ArrayList<Saved>(count);
        for(int i=0;i<count;i++)rows.add(new Saved(b.getInt(),
                new calcite.game.BlockPos(b.getInt(),b.getInt(),b.getInt()),b.getInt(),b.getInt()));
        return rows;
    }
    static List<List<Integer>> marks(ByteBuffer b){
        int count=b.getInt();var rows=new ArrayList<List<Integer>>(count);
        for(int i=0;i<count;i++){
            int n=b.getInt();var list=new ArrayList<Integer>(n);for(int j=0;j<n;j++)list.add(b.getInt());
            rows.add(list);
        }
        return rows;
    }
    static int compare(WorldChunk body,int[] expected,int low,int h){
        int i=0,bad=0;
        for(int y=low;y<low+h;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            if(expected[i++]!=body.block(x,y,z))bad++;
        return bad;
    }
    static int compareHeights(WorldChunk body,int[] expected){
        int bad=0,i=0;for(var kind:HEIGHTS)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            if(expected[i++]!=body.height(kind,x,z))bad++;
        return bad;
    }
    static int countOf(int[] body,String item){
        int state=SurfaceAssets.state("minecraft:"+item),n=0;
        for(int v:body)if(v==state)n++;
        return n;
    }

    public static void main(String[] args)throws Exception{
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                facts=System.getenv("CALCITE_TEST_FEATURE_FACTS"),jar=System.getenv("CALCITE_TEST_VANILLA_BUNDLE");
        if(surface==null||facts==null||jar==null)StandaloneSkip.missing("verified flat feature facts and bundle");
        var assets=SurfaceAssets.open(Path.of(surface));
        var templates=StockStructureTemplates.open(Path.of(jar));
        byte[] raw;
        if(args.length>0)raw=Files.readAllBytes(Path.of(args[0]));
        else try(var zip=new GZIPInputStream(Objects.requireNonNull(NativeFlatFeatureContextTest.class.getResourceAsStream("/native-flat-feature-context/stock.bin.gz")))){
            raw=zip.readAllBytes();
        }
        boolean diagnostic=args.length>1&&args[1].equals("before");
        var b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        require(b.getInt()==SPECS.size(),"native case count");
        int wrong=0,wrongHeights=0,wrongTicks=0,wrongMarks=0,blocks=0,heights=0,tickCount=0,markCount=0,cold=0,ore=0;
        for(int ci=0;ci<SPECS.size();ci++){
            var s=SPECS.get(ci);
            require(b.getInt()==s.low&&b.getInt()==s.height&&b.getInt()==s.cx&&b.getInt()==s.cz,"native extent");
            int[] expected=new int[s.height*256],maps=new int[HEIGHTS.size()*256];
            for(int i=0;i<expected.length;i++)expected[i]=b.getInt();for(int i=0;i<maps.length;i++)maps[i]=b.getInt();
            var nativeTicks=new SavedChunkTicks.Queues(ticks(b),ticks(b));var nativeMarks=marks(b);
            int bes=b.getInt(),entities=b.getInt();
            if(diagnostic&&ci>=3)continue;
            var level=new NoiseTerrain.Level(s.low,s.height);
            var pos=new ChunkPos(s.cx,s.cz);
            var config=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
                    new FlatWorldSettings.Layer(s.thickness,"minecraft:"+s.solid),
                    new FlatWorldSettings.Layer(1,"minecraft:"+s.top)),
                    "minecraft:"+s.biome,List.of(),s.features,s.lakes);
            var cohort=FreshFlatDecoration.withoutStructures(pos,s.seed,level,config,assets,Path.of(facts),templates);
            while(cohort.advance()){}
            var columns=cohort.take().orElseThrow();
            require(columns.size()==9,"actual flat halo");
            var center=columns.get(pos);var world=center.terrain().column();
            int d=compare(world,expected,s.low,s.height),h=compareHeights(world,maps);
            boolean t=center.ticks().equals(nativeTicks),m=center.terrain().postProcessing().equals(nativeMarks);
            require(center.blockEntities().size()==bes&&center.entities().size()==entities,"native sidecar counts "+ci+" "+bes+"/"+entities);
            wrong+=d;wrongHeights+=h;wrongTicks+=t?0:1;wrongMarks+=m?0:1;
            blocks+=expected.length;heights+=maps.length;tickCount+=nativeTicks.blocks().size()+nativeTicks.fluids().size();
            markCount+=nativeMarks.stream().mapToInt(List::size).sum();
            int gravel=countOf(expected,"gravel"),diamond=countOf(expected,"diamond_ore"),
                    quartz=countOf(expected,"nether_quartz_ore"),lava=countOf(expected,"lava");
            ore+=gravel+diamond+quartz+lava;
            System.out.printf("flat native %d %s [%d,%d) (%d,%d): %d block / %d height differences, ticks=%s marks=%s, gravel=%d diamond=%d quartz=%d lava=%d BE=%d entities=%d%n",
                    ci+1,s.biome,s.low,s.low+s.height,s.cx,s.cz,d,h,t,m,gravel,diamond,quartz,lava,bes,entities);
            if(diagnostic)continue;
            require(d==0&&h==0&&t&&m,"native registered flat decoration mismatch case "+(ci+1));
            // These profiles are the existing detached stock owner; no
            // broader entity/BE authority is needed for cold publication.
            require(bes==0&&entities==0,"unexpected native data owner");
            var stored=FreshStockLighting.finishStorage(pos,columns,true,SavedChunkTicks.stockOwner(),42,GeneratedBlockRegistry.stock());
            var dim=new SavedChunkFeed.Dimension(s.low,s.height>>4,true);
            byte[] bytes=stored.document().bytes();
            var temp=Files.createTempDirectory("native-flat-context");
            try{
                try(var region=AnvilRegionFile.open(temp,pos.regionX(),pos.regionZ(),true)){
                    region.write(pos,bytes,AnvilCompression.DEFLATE,42);
                }
                try(var region=AnvilRegionFile.openReadOnly(temp,pos.regionX(),pos.regionZ())){
                    byte[] reopened=region.read(pos).orElseThrow();
                    require(Arrays.equals(bytes,reopened),"cold physical FULL bytes");
                    var document=ChunkNbtDocument.read(reopened);var decoded=SavedChunkFeed.decodeStock(document,dim);
                    require(compare(decoded.world(),expected,s.low,s.height)==0&&compareHeights(decoded.world(),maps)==0,
                            "cold native flat body");
                    require(SavedChunkTicks.WORLDGEN.read(pos,document.tag()).equals(nativeTicks),"cold native ticks");
                    require(SavedPostProcessing.offsets(document,s.low,s.height>>4).equals(nativeMarks),"cold native marks");
                    cold++;
                }
            }finally{try(var paths=Files.walk(temp)){for(var q:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(q);}}
        }
        require(!b.hasRemaining(),"native trailing bytes");
        System.out.printf("native flat aggregate: %d blocks (%d wrong), %d heights (%d wrong), %d ticks (%d wrong frames), %d marks (%d wrong frames), %d stock gravel/diamond/quartz/lava, %d physical cold FULL, source SHA %s%n",
                blocks,wrong,heights,wrongHeights,tickCount,wrongTicks,markCount,wrongMarks,ore,cold,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)));
        if(!diagnostic)require(wrong==0&&wrongHeights==0&&wrongTicks==0&&wrongMarks==0&&cold==SPECS.size()&&ore>0,"full native flat proof incomplete");
        else require(wrong>0,"baseline did not expose the claimed clamped context gap");
    }
}
