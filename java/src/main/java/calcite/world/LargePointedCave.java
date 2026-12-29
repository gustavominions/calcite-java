package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.Map;
import java.util.Set;

/** Large dripstone columns with optional wind displacement. */
final class LargePointedCave {
    private final int base,search,windRadius;
    private final float ratio,windBluntness;
    private final Set<String> replaceable;
    private final CarverProviders.IntegerRange radius;
    private final CarverProviders.FloatDraw scale,stalactite,stalagmite,wind;
    private record Wind(boolean on,int y,double x,double z,int max) {
        int xAt(int py) { return offset(x,py); }
        int zAt(int py) { return offset(z,py); }
        private int offset(double v,int py) { return on?Math.clamp((int)Math.floor(v*(y-py)),-max,max):0; }
    }
    private static final class Drip {
        int x,y,z,radius;
        final boolean up;
        final double blunt,scale;
        Drip(Pos p,boolean up,int radius,double blunt,double scale) {
            x=p.x();y=p.y();z=p.z();this.up=up;this.radius=radius;this.blunt=blunt;this.scale=scale;
        }
        int height(float distance) {
            double rr=Math.max(distance,blunt)/radius*.384;
            double h=scale*(.75*Math.pow(rr,4.0/3.0)-Math.pow(rr,2.0/3.0)-(1.0/3.0)*Math.log(rr));
            return (int)(Math.max(0,h)/.384*radius);
        }
    }
    LargePointedCave(Map<?,?> m,FeatureFacts facts) {
        base=SurfaceAssets.state(m.get("base_block"));
        replaceable=Set.copyOf(facts.resolve("block",m.get("replaceable_blocks")));
        search=m.containsKey("floor_to_ceiling_search_range")
                ?CarverProviders.intField(m,"floor_to_ceiling_search_range",1,512):30;
        radius=CarverProviders.integer(m.get("column_radius"),1,16);
        scale=CarverProviders.floating(m.get("height_scale"),0,20).sample();
        ratio=CarverProviders.floatField(m,"max_column_radius_to_cave_height_ratio",.1f,1);
        stalactite=CarverProviders.floating(m.get("stalactite_bluntness"),.1f,10).sample();
        stalagmite=CarverProviders.floating(m.get("stalagmite_bluntness"),.1f,10).sample();
        wind=CarverProviders.floating(m.get("wind_speed"),0,2).sample();
        windRadius=CarverProviders.intField(m,"min_radius_for_wind",0,100);
        windBluntness=CarverProviders.floatField(m,"min_bluntness_for_wind",0,5);
    }
    private static boolean scanOpen(int s) {
        return ChunkProperties.vanilla26_4_1().air(s)||FeatureFacts.block(s).equals("minecraft:water");
    }
    private static boolean open(int s) {
        return scanOpen(s)||FeatureFacts.block(s).equals("minecraft:lava");
    }
    private Integer scan(FeatureRegion w,Pos p,int dy) {
        for(int i=1;i<search&&scanOpen(w.state(p));i++)p=p.move(0,dy,0);
        int s=w.state(p);
        return FeatureFacts.blockId(s)==FeatureFacts.blockId(base)||replaceable.contains(FeatureFacts.block(s))
                ||FeatureFacts.block(s).equals("minecraft:lava")?p.y():null;
    }
    boolean place(FeatureRegion w,WorldgenRandom r,Pos p) {
        if(!scanOpen(w.state(p)))return false;
        Integer top=scan(w,p,1),bottom=scan(w,p,-1);
        if(top==null||bottom==null||top-bottom-1<4)return false;
        int max=Math.clamp((int)((top-bottom-1)*ratio),radius.min(),radius.max());
        int rad=r.nextIntBetween(radius.min(),max);
        Drip down=new Drip(p.move(0,top-1-p.y(),0),false,rad,stalactite.draw(r),scale.draw(r));
        Drip up=new Drip(p.move(0,bottom+1-p.y(),0),true,rad,stalagmite.draw(r),scale.draw(r));
        Wind motion=new Wind(false,0,0,0,0);
        if(rad>=windRadius&&down.blunt>=windBluntness&&up.blunt>=windBluntness) {
            float speed=wind.draw(r),angle=r.nextFloat()*3.1415927f;
            motion=new Wind(true,p.y(),CarvingGeometry.cos(angle)*speed,CarvingGeometry.sin(angle)*speed,16-rad);
        }
        boolean downOk=back(w,down,motion),upOk=back(w,up,motion);
        if(downOk)drip(w,r,down,motion);
        if(upOk)drip(w,r,up,motion);
        return true;
    }
    private boolean back(FeatureRegion w,Drip d,Wind wind) {
        while(d.radius>1) {
            int y=d.y,tries=Math.min(10,d.height(0));
            for(int i=0;i<tries;i++,y+=d.up?-1:1) {
                if(FeatureFacts.block(w.state(new Pos(d.x,y,d.z))).equals("minecraft:lava"))return false;
                if(embedded(w,d.x+wind.xAt(y),y,d.z+wind.zAt(y),d.radius)) { d.y=y;return true; }
            }
            d.radius/=2;
        }
        return false;
    }
    private boolean embedded(FeatureRegion w,int x,int y,int z,int radius) {
        if(open(w.state(new Pos(x,y,z))))return false;
        for(float a=0;a<6.2831855f;a+=6f/radius) {
            int dx=(int)(CarvingGeometry.cos(a)*radius),dz=(int)(CarvingGeometry.sin(a)*radius);
            if(open(w.state(new Pos(x+dx,y,z+dz))))return false;
        }
        return true;
    }
    /** Native float_between(0.8f, 1.0f): preserve the subtraction in f32.
     * A rounded decimal .2f can leave a full block too many at a boundary. */
    static int shortenedHeight(int height,float draw) {
        return (int)(height*(draw*(1f-.8f)+.8f));
    }

    private void drip(FeatureRegion w,WorldgenRandom r,Drip d,Wind wind) {
        String stone="minecraft:base_stone_overworld";
        Set<String> stones=w.facts().hasTag("block",stone)?Set.copyOf(w.facts().resolve("block","#"+stone)):Set.of();
        for(int dx=-d.radius;dx<=d.radius;dx++)for(int dz=-d.radius;dz<=d.radius;dz++) {
            float distance=(float)Math.sqrt(dx*dx+dz*dz);
            if(distance>d.radius)continue;
            int height=d.height(distance);
            if(height<=0)continue;
            if(r.nextFloat()<.2)height=shortenedHeight(height,r.nextFloat());
            int x=d.x+dx,y=d.y,z=d.z+dz;
            int max=d.up?w.height(WorldChunk.Heightmap.WORLD_SURFACE_WG,x,z):Integer.MAX_VALUE;
            boolean out=false;
            for(int i=0;i<height&&y<max;i++,y+=d.up?1:-1) {
                Pos at=new Pos(x+wind.xAt(y),y,z+wind.zAt(y));int s=w.state(at);
                if(open(s)) { out=true;w.set(at,base,2); }
                else if(out&&stones.contains(FeatureFacts.block(s)))break;
            }
        }
    }
}
