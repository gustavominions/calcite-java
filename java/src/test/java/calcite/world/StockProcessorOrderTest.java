package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** Actual detached jigsaw placement using two stock village elements and their stock processor list. */
public final class StockProcessorOrderTest {
    private static final String[] IDS={"minecraft:village/plains/houses/plains_meeting_point_4",
            "minecraft:village/plains/town_centers/plains_meeting_point_3"};
    private static final String[] ROTATIONS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};

    private static void word(ByteArrayOutputStream out,int n) {
        out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}

    public static void main(String[] args)throws Exception {
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE"),ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(bundle==null||ff==null)StandaloneSkip.missing("stock templates and feature facts");
        var ts=StockStructureTemplates.open(Path.of(bundle));
        var f=FeatureFacts.open(Path.of(ff));
        var pos=new FeatureRegion.Pos(-1824,64,2079);
        int cx=pos.x()>>4,cz=pos.z()>>4,cobble=SurfaceAssets.state("minecraft:cobblestone");
        var level=new NoiseTerrain.Level(0,96);
        var base=new NoiseTerrain.Chunk(level,new int[24576],new int[256],new int[256],
                List.of(List.of(),List.of(),List.of(),List.of(),List.of(),List.of()));
        var out=new ByteArrayOutputStream();
        var random=WorldgenRandom.legacy(WorldgenRandom.positionSeed(pos.x(),pos.y(),pos.z()));
        int draw=random.nextInt()>>>8;
        check(draw==11744051,"boundary draw differs");
        word(out,draw);
        // A stock rule that rejects its input must not read an unavailable location.
        // This is the read-order distinction used by native processed_read when
        // a capped processor runs over all palette rows before bounds filtering.
        var guardChunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        var guardRegion=new FeatureRegion(cx,cz,f,guardChunks,1L,null,null,63,96);
        var processing=new StockStructureProcessors(f,guardRegion);
        var far=new StockStructureProcessors.Block(pos.x()+160,pos.y(),pos.z(),FeatureRegion.AIR,null);
        var rule=SurfaceAssets.map(ClimateRouter.list(SurfaceAssets.map(ts.processors("minecraft:mossify_70_percent"))
                .get("processors")).getFirst());
        check(processing.apply(rule,far,0,0,0,0)==far,"unmatched rule read outside its region");
        try{
            processing.apply(Map.of("processor_type","minecraft:protected_blocks",
                    "value","#minecraft:features_cannot_replace"),far,0,0,0,0);
            throw new AssertionError("protected processor skipped its required location read");
        }catch(FeatureRegion.OutOfRegion expected){}
        int placed=0;
        for(String id:IDS){
            var t=ts.template(id);
            var row=t.placementPalette(0,f).stream().filter(b->b.state()==cobble).findFirst().orElseThrow();
            for(int turn=0;turn<4;turn++){
                var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
                var region=new FeatureRegion(cx,cz,f,chunks,1L,null,null,63,96);
                var rng=WorldgenRandom.xoroshiro(17);
                int[] delta=StructureStarts.transform(row.x(),row.z(),turn,0,0);
                int x=pos.x()-delta[0],y=pos.y()-row.y(),z=pos.z()-delta[1];
                var element=new CompoundTag(Map.of("element_type",new StringTag("minecraft:legacy_single_pool_element"),
                        "location",new StringTag(id),"processors",new StringTag("minecraft:mossify_70_percent"),
                        "projection",new StringTag("rigid")));
                var data=Map.<String,Tag>of("PosX",new IntTag(x),"PosY",new IntTag(y),"PosZ",new IntTag(z),
                        "rotation",new StringTag(ROTATIONS[turn]),"pool_element",element);
                var piece=new StructureStarts.Piece("minecraft:jigsaw",
                        new StructureStarts.Box(cx*16,1,cz*16,cx*16+15,95,cz*16+15),-1,0,data);
                new StructureTemplatePlacement(ts,f,region,cx,cz).place(piece,rng,new FeatureRegion.Pos(x,y,z));
                word(out,1);
                int state=region.state(pos);
                check(state==cobble,"f32 equality must not mossify the boundary block");
                word(out,state);word(out,rng.nextInt());
                for(int yy=1;yy<96;yy++)for(int zz=cz*16;zz<cz*16+16;zz++)for(int xx=cx*16;xx<cx*16+16;xx++){
                    int s=region.state(new FeatureRegion.Pos(xx,yy,zz));
                    if(s!=FeatureRegion.AIR){word(out,xx);word(out,yy);word(out,zz);word(out,s);placed++;}
                }
                word(out,Integer.MIN_VALUE);
            }
        }
        byte[] transcript=out.toByteArray();
        if(args.length!=0){
            byte[] nativeRows=Files.readAllBytes(Path.of(args[0]));
            check(Arrays.equals(nativeRows,transcript),"native differs at byte "+Arrays.mismatch(nativeRows,transcript));
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(transcript));
        check(placed==552&&transcript.length==8964
                &&hash.equals("bc021fdd1fdaeb85ff41d86295f64a95d3e76647a6f67744eb36bdc65482fe61"),
                "pinned Calx 0a957126 stock processor transcript changed: "+hash);
        System.out.printf("stock processor: %d final non-air cells, 8 village placements, %d bytes sha256 %s%n",
                placed,transcript.length,hash);
    }
}
