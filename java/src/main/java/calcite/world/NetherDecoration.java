package calcite.world;

import calcite.world.FeatureRegion.Pos;
import static calcite.world.CarverProviders.integer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Nether spread, lava deltas, netherrack replacement, and stepped terrain columns. */
final class NetherDecoration {
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    static final int[][] SIDES={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private static final Set<String> DELTA_PROTECTED=Set.of("minecraft:bedrock","minecraft:nether_bricks",
            "minecraft:nether_brick_fence","minecraft:nether_brick_stairs","minecraft:nether_wart","minecraft:chest","minecraft:spawner");

    private NetherDecoration() {}
    static Pos moved(Pos p,int[] d) { return p.move(d[0],d[1],d[2]); }
    static boolean air(FeatureRegion r,Pos p) { return PROPERTIES.air(r.state(p)); }

    record Spread(FeatureProviders.Provider block,Set<String> accepted,FeaturePredicates.Test replace,
                  CarverProviders.IntDraw attempts,CarverProviders.IntDraw horizontal,CarverProviders.IntDraw vertical) {
        static Spread read(Map<?,?> map,FeatureProviders providers,FeaturePredicates predicates,FeatureFacts facts) {
            return new Spread(providers.read(map.get("block")),Set.copyOf(facts.resolve("block",map.get("accepted_neighbors"))),
                    predicates.read(map.get("can_replace")),integer(map.get("attempts"),1,3000).sample(),
                    integer(map.get("xz_offset"),-16,16).sample(),integer(map.get("y_offset"),-16,16).sample());
        }

        boolean place(FeatureRegion world,WorldgenRandom random,Pos p) {
            world.set(p,block.get(world,random,p),2);
            for(int i=0,count=attempts.draw(random);i<count;i++) {
                world.placementStep();
                var at=p.move(horizontal.draw(random),vertical.draw(random),horizontal.draw(random));
                if(!replace.at(world,at)) continue;
                int neighbors=0;
                for(var d:SIDES) if(accepted.contains(FeatureFacts.block(world.state(moved(at,d))))&&++neighbors>1) break;
                if(neighbors==1) world.set(at,block.get(world,random,at),2);
            }
            return true;
        }
    }

    record Delta(int contents,int rim,CarverProviders.IntDraw extent,CarverProviders.IntDraw rimExtent) {
        static Delta read(Map<?,?> map) {
            return new Delta(SurfaceAssets.state(map.get("contents")),SurfaceAssets.state(map.get("rim")),
                    integer(map.get("size"),0,16).sample(),integer(map.get("rim_size"),0,16).sample());
        }

        boolean place(FeatureRegion world,WorldgenRandom random,Pos center) {
            boolean wantsRim=random.nextDouble()<.9;
            int rimX=wantsRim?rimExtent.draw(random):0,rimZ=wantsRim?rimExtent.draw(random):0;
            int x=extent.draw(random),z=extent.draw(random); boolean any=false;
            boolean hasRim=wantsRim&&rimX!=0&&rimZ!=0;
            for(var p:manhattan(center,x,0,z)) {
                world.placementStep();
                if(!clear(world,p)) continue;
                if(hasRim) { world.set(p,rim,3); any=true; }
                var next=p.move(rimX,0,rimZ);
                if(clear(world,next)) { world.set(next,contents,3); any=true; }
            }
            return any;
        }

        private boolean clear(FeatureRegion world,Pos at) {
            int s=world.state(at);
            if(FeatureFacts.blockId(s)==FeatureFacts.blockId(contents)||DELTA_PROTECTED.contains(FeatureFacts.block(s))) return false;
            for(int i=0;i<SIDES.length;i++) if(air(world,moved(at,SIDES[i]))!=(i==1)) return false;
            return true;
        }
    }

    record Blobs(int target,int replacement,CarverProviders.IntDraw radius) {
        static Blobs read(Map<?,?> map) {
            return new Blobs(FeatureFacts.blockId(SurfaceAssets.state(map.get("target"))),SurfaceAssets.state(map.get("state")),
                             integer(map.get("radius"),0,12).sample());
        }

        boolean place(FeatureRegion world,WorldgenRandom random,Pos p) {
            int bottom=world.level().minY()+1;
            int y=Math.clamp(p.y(),bottom,world.level().topExclusive()-1);
            Pos next=new Pos(p.x(),y,p.z());
            while(next.y()>bottom&&FeatureFacts.blockId(world.state(next))!=target) next=next.move(0,-1,0);
            if(next.y()<=bottom) return false;
            boolean any=false;
            for(var at:manhattan(next,radius.draw(random),radius.draw(random),radius.draw(random))) {
                world.placementStep();
                if(FeatureFacts.blockId(world.state(at))==target) {
                    world.set(at,replacement,3);
                    any=true;
                }
            }
            return any;
        }
    }

    record Columns(FeatureProviders.Provider provider,FeaturePredicates.Test through,FeaturePredicates.Test replace,
                   Set<String> blocked,CarverProviders.IntDraw reach,CarverProviders.IntDraw count,
                   CarverProviders.IntDraw columnReach,CarverProviders.IntDraw height) {
        static Columns read(Map<?,?> map,FeatureProviders providers,FeaturePredicates predicates,FeatureFacts facts) {
            return new Columns(providers.read(map.get("block")),predicates.read(map.get("continue_through")),predicates.read(map.get("can_replace")),
                    Set.copyOf(facts.resolve("block",map.get("cannot_place_on"))),integer(map.get("cluster_reach"),0,13).sample(),
                    integer(map.get("column_count"),1,150).sample(),integer(map.get("column_reach"),0,3).sample(),
                    integer(map.get("height"),1,10).sample());
        }

        boolean place(FeatureRegion world,WorldgenRandom random,Pos p) {
            if(!fits(world,p)) return false;
            int h=height.draw(random),r=Math.min(h,reach.draw(random)),width=r*2+1;
            boolean any=false;
            for(int i=0,n=count.draw(random);i<n;i++) {
                int x=random.nextInt(width)-r,y=random.nextInt(1),z=random.nextInt(width)-r;
                int place=h-Math.abs(x)-Math.abs(y)-Math.abs(z);
                if(place>=0) any|=columnsAt(world,random,p.move(x,y,z),place,columnReach.draw(random));
            }
            return any;
        }

        private boolean fits(FeatureRegion world,Pos p) {
            return replace.at(world,p)&&!air(world,p.move(0,-1,0))&&!blocked.contains(FeatureFacts.block(world.state(p.move(0,-1,0))));
        }

        private boolean columnsAt(FeatureRegion world,WorldgenRandom random,Pos start,int h,int r) {
            boolean any=false;
            for(int z=-r;z<=r;z++) for(int x=-r;x<=r;x++) {
                world.placementStep();
                int steps=Math.abs(x)+Math.abs(z);
                var origin=start.move(x,0,z);
                var p=origin; Pos column=null;
                if(replace.at(world,p)) {
                    for(int attempt=0;attempt<steps&&p.y()>world.level().minY()+1;attempt++,p=p.move(0,-1,0))
                        if(fits(world,p)) { column=p; break; }
                } else {
                    for(int attempt=0;attempt<steps&&p.y()<world.level().topExclusive();attempt++,p=p.move(0,1,0)) {
                        int s=world.state(p);
                        if(blocked.contains(FeatureFacts.block(s))) break;
                        if(PROPERTIES.air(s)) { column=p; break; }
                    }
                }
                if(column!=null) for(int remaining=h-steps/2;remaining>=0;remaining--,column=column.move(0,1,0)) {
                    if(replace.at(world,column)) { world.set(column,provider.get(world,random,column),3); any=true; }
                    else if(!through.at(world,column)) break;
                }
            }
            return any;
        }
    }

    record Fungus(int base,int stem,int hat,int decoration,FeaturePredicates.Test replace,boolean planted) {
        static Fungus read(Map<?,?> raw,FeaturePredicates predicates) {
            return new Fungus(FeatureFacts.blockId(SurfaceAssets.state(raw.get("valid_base_block"))),SurfaceAssets.state(raw.get("stem_state")),
                    SurfaceAssets.state(raw.get("hat_state")),SurfaceAssets.state(raw.get("decor_state")),
                    predicates.read(raw.get("replaceable_blocks")),raw.containsKey("planted")&&SurfaceAssets.bool(raw.get("planted")));
        }

        boolean place(FeatureRegion world,WorldgenRandom random,Pos p) {
            if(FeatureFacts.blockId(world.state(p.move(0,-1,0)))!=base) return false;
            int height=4+random.nextInt(10);
            if(random.nextInt(12)==0) height*=2;
            if(!planted&&p.y()+height+1>=world.genDepth()) return false;
            boolean giant=!planted&&random.nextFloat()<.06f;
            world.set(p,FeatureRegion.AIR,260);
            int stemWidth=giant?1:0;
            for(int x=-stemWidth;x<=stemWidth;x++) for(int z=-stemWidth;z<=stemWidth;z++) {
                boolean corner=giant&&Math.abs(x)==stemWidth&&Math.abs(z)==stemWidth;
                for(int y=0;y<height;y++) {
                    var at=p.move(x,y,z);
                    if(!world.facts().replaceable(world.state(at))&&!replace.at(world,at)) continue;
                    if(planted) {
                        if(!air(world,at)) world.set(at,FeatureRegion.AIR,3);
                        world.set(at,stem,3);
                    } else if(!corner||random.nextFloat()<.1f) world.set(at,stem,3);
                }
            }
            boolean vines=FeatureFacts.block(hat).equals("minecraft:nether_wart_block");
            int hatHeight=Math.min(height,random.nextInt(1+height/3)+5),start=height-hatHeight;
            for(int y=start;y<=height;y++) {
                int radius=y<height-random.nextInt(3)?2:1;
                if(hatHeight>8&&y<start+4) radius=3;
                if(giant) radius++;
                for(int x=-radius;x<=radius;x++) for(int z=-radius;z<=radius;z++) {
                    world.placementStep();
                    boolean edgeX=Math.abs(x)==radius,edgeZ=Math.abs(z)==radius;
                    boolean inside=!edgeX&&!edgeZ&&y!=height,corner=edgeX&&edgeZ;
                    var at=p.move(x,y,z);
                    if(!world.facts().replaceable(world.state(at))) continue;
                    if(planted&&!air(world,at.move(0,-1,0))&&!air(world,at)) world.set(at,FeatureRegion.AIR,3);
                    if(y<start+3) {
                        if(!inside) {
                            if(FeatureFacts.blockId(world.state(at.move(0,-1,0)))==FeatureFacts.blockId(hat)) world.set(at,hat,3);
                            else if((double)random.nextFloat()<.15) {
                                world.set(at,hat,3);
                                if(vines&&random.nextInt(11)==0) vines(world,random,at);
                            }
                        }
                    } else if(inside) hat(world,random,at,.1f,.2f,vines?.1f:0f);
                    else if(corner) hat(world,random,at,.01f,.7f,vines?.083f:0f);
                    else hat(world,random,at,.0005f,.98f,vines?.07f:0f);
                }
            }
            return true;
        }

        private void hat(FeatureRegion world,WorldgenRandom random,Pos at,float decor,float block,float vine) {
            if(random.nextFloat()<decor) world.set(at,decoration,3);
            else if(random.nextFloat()<block) {
                world.set(at,hat,3);
                if(random.nextFloat()<vine) vines(world,random,at);
            }
        }

        private static void vines(FeatureRegion world,WorldgenRandom random,Pos p) {
            var at=p.move(0,-1,0);
            if(!air(world,at)) return;
            int goal=random.nextInt(5)+1;
            if(random.nextInt(7)==0) goal*=2;
            int plant=SurfaceAssets.state("minecraft:weeping_vines_plant"),head=SurfaceAssets.state("minecraft:weeping_vines");
            for(int i=0;i<=goal;i++,at=at.move(0,-1,0)) if(air(world,at)) {
                if(i==goal||!air(world,at.move(0,-1,0))) {
                    world.set(at,FeatureFacts.property(head,"age",Integer.toString(random.nextInt(3)+23)),2);
                    break;
                }
                world.set(at,plant,2);
            }
        }
    }

    private static List<Pos> manhattan(Pos p,int rx,int ry,int rz) {
        int limit=Math.max(rx,Math.max(ry,rz)); var result=new ArrayList<Pos>();
        for(int distance=0;distance<=limit;distance++) {
            int maxX=Math.min(rx,distance);
            for(int x=-maxX;x<=maxX;x++) {
                int maxY=Math.min(ry,distance-Math.abs(x));
                for(int y=-maxY;y<=maxY;y++) {
                    int z=distance-Math.abs(x)-Math.abs(y);
                    if(z<=rz) {
                        result.add(p.move(x,y,z));
                        if(z!=0) result.add(p.move(x,y,-z));
                    }
                }
            }
        }
        return result;
    }
}
