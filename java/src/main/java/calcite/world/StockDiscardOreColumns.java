package calcite.world;

import java.util.List;
import java.util.Map;

/** Native generic ore interval owner for the exact seven named authored
 * discarded ores. These have an ordered, height-dependent third rule,
 * so they are deliberately NOT the native all-pure C kernel. */
final class StockDiscardOreColumns {
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final List<String> AUTHORED=List.of("minecraft:ore_coal_buried","minecraft:ore_diamond_buried",
            "minecraft:ore_diamond_large","minecraft:ore_diamond_medium","minecraft:ore_diamond_small",
            "minecraft:ore_gold_buried","minecraft:ore_lapis_buried");
    private final FeatureFacts facts;
    private final int[] within,outside;
    private final int min,max;

    private StockDiscardOreColumns(FeatureFacts facts,int[] within,int[] outside,int min,int max){
        this.facts=facts;this.within=within;this.outside=outside;this.min=min;this.max=max;
    }

    static StockDiscardOreColumns read(Map<?,?> raw,FeatureFacts facts,float discard){
        if(!(discard>0)||facts==null)return null;
        boolean authored=false;
        for(String name:AUTHORED)if(facts.findDefinition("feature",name)==raw){authored=true;break;}
        if(!authored)return null;
        var rows=ClimateRouter.list(raw.get("targets"));
        if(rows.size()!=4)return null;
        var a=SurfaceAssets.map(rows.get(0));var b=SurfaceAssets.map(rows.get(1));
        var c=SurfaceAssets.map(rows.get(2));var d=SurfaceAssets.map(rows.get(3));
        var at=SurfaceAssets.map(a.get("target"));var bt=SurfaceAssets.map(b.get("target"));
        var ct=SurfaceAssets.map(c.get("target"));var dt=SurfaceAssets.map(d.get("target"));
        if(!kind(at,"tag_match")||!kind(bt,"tag_match")||!kind(ct,"all_of")||!kind(dt,"tag_match"))return null;
        List<?> children=ClimateRouter.list(ct.get("rules"));
        if(children.size()!=2)return null;
        var height=SurfaceAssets.map(children.get(0));var tag=SurfaceAssets.map(children.get(1));
        if(!kind(height,"height_match")||!kind(tag,"tag_match")||!tag.equals(dt))return null;
        int min=SurfaceAssets.i(height.get("min_inclusive")),max=SurfaceAssets.i(height.get("max_inclusive"));
        if(min>max)return null;
        int[] states={SurfaceAssets.state(a.get("state")),SurfaceAssets.state(b.get("state")),
                SurfaceAssets.state(c.get("state")),SurfaceAssets.state(d.get("state"))};
        for(int state:states)if(state>65535||PROPERTIES.air(state))return null;
        long[] first=words(facts,at),second=words(facts,bt),last=words(facts,dt);
        int count=VanillaWorldRegistries.v26_4_1().blockTypeCount();
        int[] within=new int[count],outside=new int[count];
        for(int block=0;block<count;block++){
            int known=has(first,block)?states[0]:has(second,block)?states[1]:-1;
            if(known>=0){within[block]=outside[block]=known;continue;}
            boolean matches=has(last,block);
            within[block]=matches?states[2]:-1;
            outside[block]=matches?states[3]:-1;
        }
        var plan=new StockDiscardOreColumns(facts,within,outside,min,max);
        // Prove the native occupancy clamp legal even though the authored
        // combined rule is not classified as all-pure.
        for(int state:new int[]{FeatureRegion.AIR,SurfaceAssets.state("minecraft:cave_air"),FeatureRegion.VOID})
            if(plan.target(state,min)>=0||outside[FeatureFacts.blockId(state)]>=0)return null;
        return plan;
    }

    private static boolean kind(Map<?,?> rule,String name){return ClimateRouter.qualified(SurfaceAssets.text(rule.get("predicate_type"))).equals("minecraft:"+name);}
    private static long[] words(FeatureFacts f,Map<?,?> rule){return f.stockBlockWords("#"+SurfaceAssets.text(rule.get("tag")));}
    private static boolean has(long[] words,int block){return (words[block>>>6]&(1L<<(block&63)))!=0;}
    int target(int state,int y){return (y>=min&&y<=max?within:outside)[FeatureFacts.blockId(state)];}

    boolean eligible(FeatureRegion w,WorldgenRandom r,FeatureRegion.Pos origin,int bx,int bz,int side){
        // Require the complete expanded held stock rectangle. A missing
        // neighboring owner, non-stock state table or unusual level always
        // uses the existing per-cell path; no sparse read authority is added.
        return w.facts()==facts&&w.stockDetachedFeatureBodies()&&r.underlyingSource() instanceof WorldgenRandom.Xoroshiro
                &&w.level().height()<=1024&&w.level().minY()>=-1024&&w.level().topExclusive()<=1024
                &&Math.abs((long)origin.x())<=30_000_000&&Math.abs((long)origin.z())<=30_000_000&&Math.abs((long)origin.y())<=1024
                &&w.stockPredicateColumn(bx-1,bz-1)!=null&&w.stockPredicateColumn(bx+side,bz+side)!=null;
    }

    /** -1 leaves this column on the old per-cell owner (before any writes). */
    int placeColumn(FeatureRegion w,WorldgenRandom r,int x,int z,int lo,int hi,float discard){
        var body=w.directOreColumn(x,z,lo,hi);
        if(body==null)return -1;
        int xl=x&15,zl=z&15;
        var north=zl==0?w.stockPredicateColumn(x,z-1):body;
        var south=zl==15?w.stockPredicateColumn(x,z+1):body;
        var west=xl==0?w.stockPredicateColumn(x-1,z):body;
        var east=xl==15?w.stockPredicateColumn(x+1,z):body;
        if(north==null||south==null||west==null||east==null)return -1;
        int bottom=w.level().minY(),height=w.level().height(),offset=(zl<<4)|xl;
        int no=(((z-1)&15)<<4)|xl,so=(((z+1)&15)<<4)|xl,wo=(zl<<4)|((x-1)&15),eo=(zl<<4)|((x+1)&15);
        int placed=0,index=((lo-bottom)<<8)|offset;
        for(int y=lo;y<=hi;y++,index+=256){
            int before=body.rawBlock(index),target=target(before,y);
            if(target<0)continue;
            // Native generic first matching rule draws at most once, and
            // only that matched state checks raw faces in this exact order.
            if((discard>=1f||r.nextFloat()<discard)&&adjacentAir(body,north,south,west,east,index,y-bottom,height,no,so,wo,eo))continue;
            // Keep the existing section writer and every ownership/count check.
            w.direct(new FeatureRegion.Pos(x,y,z),target);
            placed++;
        }
        return placed;
    }

    private static boolean adjacentAir(FeatureRegion.Chunk body,FeatureRegion.Chunk north,FeatureRegion.Chunk south,
                                       FeatureRegion.Chunk west,FeatureRegion.Chunk east,int index,int ry,int height,
                                       int no,int so,int wo,int eo){
        int base=ry<<8;
        return ry<=0||PROPERTIES.air(body.rawBlock(index-256))
                ||ry+1>=height||PROPERTIES.air(body.rawBlock(index+256))
                ||PROPERTIES.air(north.rawBlock(base|no))||PROPERTIES.air(south.rawBlock(base|so))
                ||PROPERTIES.air(west.rawBlock(base|wo))||PROPERTIES.air(east.rawBlock(base|eo));
    }
}
