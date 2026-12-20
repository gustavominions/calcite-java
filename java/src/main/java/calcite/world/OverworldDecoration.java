package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.Map;
import java.util.Set;

/** Detached lake and underwater terrain features. */
final class OverworldDecoration {
    private static final int CAVE_AIR=SurfaceAssets.state("minecraft:cave_air"),ICE=SurfaceAssets.state("minecraft:ice"),
            MAGMA=SurfaceAssets.state("minecraft:magma_block"),WATER=FeatureFacts.blockId(SurfaceAssets.state("minecraft:water"));
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();

    private OverworldDecoration() {}

    record Magma(int search,int radius,float chance) {
        static Magma read(Map<?,?> raw) {
            return new Magma(bounded(raw,"floor_search_range",512),bounded(raw,"placement_radius_around_floor",64),
                    probability(raw,"placement_probability_per_valid_position"));
        }

        boolean place(FeatureRegion world,WorldgenRandom random,Pos p) {
            if(!water(world.state(p))) return false;
            var floor=p;
            for(int i=1;i<search&&water(world.state(floor));i++) floor=floor.move(0,-1,0);
            if(water(world.state(floor))) return false;
            boolean any=false;
            for(int z=-radius;z<=radius;z++) for(int y=-radius;y<=radius;y++) for(int x=-radius;x<=radius;x++) {
                world.placementStep();
                if(random.nextFloat()>=chance) continue;
                var at=floor.move(x,y,z);
                if(covered(world,at)) { world.set(at,MAGMA,2); any=true; }
            }
            return any;
        }

        private static boolean covered(FeatureRegion world,Pos p) {
            int current=world.state(p);
            if(water(current)||PROPERTIES.air(current)||!world.facts().occludes(world.state(p.move(0,-1,0)),1)) return false;
            for(int i=2;i<NetherDecoration.SIDES.length;i++)
                if(!world.facts().occludes(world.state(NetherDecoration.moved(p,NetherDecoration.SIDES[i])),i^1)) return false;
            return true;
        }
    }

    record Lake(FeatureProviders.Provider liquid,FeatureProviders.Provider barrier,FeaturePredicates.Test mayPlace,
                FeaturePredicates.Test carve,FeaturePredicates.Test seal) {
        static Lake read(Map<?,?> raw,FeatureProviders providers,FeaturePredicates predicates) {
            return new Lake(providers.read(raw.get("fluid")),providers.read(raw.get("barrier")),
                    predicates.read(raw.get("can_place_feature")),predicates.read(raw.get("can_replace_with_air_or_fluid")),
                    predicates.read(raw.get("can_replace_with_barrier")));
        }

        boolean place(FeatureRegion world,WorldgenRandom random,Pos p) {
            if(p.y()<=world.level().minY()+4) return false;
            var origin=p.move(-8,-4,-8);
            var shape=new boolean[2048];
            for(int i=0,n=random.nextInt(4)+4;i<n;i++) {
                double rx=random.nextDouble()*6.0+3.0,ry=random.nextDouble()*4.0+2.0,rz=random.nextDouble()*6.0+3.0;
                double px=random.nextDouble()*(16.0-rx-2.0)+1.0+rx/2.0,
                       py=random.nextDouble()*(8.0-ry-4.0)+2.0+ry/2.0,
                       pz=random.nextDouble()*(16.0-rz-2.0)+1.0+rz/2.0;
                for(int x=1;x<15;x++) for(int z=1;z<15;z++) for(int y=1;y<7;y++) {
                    double dx=(x-px)/(rx/2.0),dy=(y-py)/(ry/2.0),dz=(z-pz)/(rz/2.0);
                    if(dx*dx+dy*dy+dz*dz<1.0) shape[index(x,y,z)]=true;
                }
            }
            int fluid=liquid.state(world,random,origin);
            FeatureFacts facts=world.facts();
            for(int x=0;x<16;x++) for(int z=0;z<16;z++) for(int y=0;y<8;y++) if(edge(shape,x,y,z)) {
                var at=origin.move(x,y,z); int old=world.state(at);
                if((y>=4?facts.liquid(old):!facts.solid(old)&&old!=fluid)||!mayPlace.at(world,at)) return false;
            }
            for(int x=0;x<16;x++) for(int z=0;z<16;z++) for(int y=0;y<8;y++) if(shape[index(x,y,z)]) {
                var at=origin.move(x,y,z);
                if(carve.at(world,at)) {
                    world.set(at,y>=4?CAVE_AIR:fluid,2);
                    if(y>=4) { world.schedule(false,FeatureFacts.blockId(CAVE_AIR),at,0); markAbove(world,at); }
                }
            }
            int stone=barrier.state(world,random,origin);
            if(!PROPERTIES.air(stone)) for(int x=0;x<16;x++) for(int z=0;z<16;z++) for(int y=0;y<8;y++)
                if(edge(shape,x,y,z)&&(y<4||random.nextInt(2)!=0)) {
                    var at=origin.move(x,y,z);
                    if(facts.solid(world.state(at))&&seal.at(world,at)) { world.set(at,stone,2); markAbove(world,at); }
                }
            if(facts.fluid(fluid)==1) for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
                var at=origin.move(x,4,z);
                String biome=world.biome(at);
                if(world.cold(biome,at)&&!world.outside(at.y())) {
                    int state=world.state(at);
                    if(water(state)&&facts.fluidSource(state)&&carve.at(world,at)) world.set(at,ICE,2);
                }
            }
            return true;
        }
    }

    record Multiface(int block,int kind,boolean floor,boolean ceiling,boolean walls,float chance,Set<String> supports,
                     Set<String> fire) {
        static Multiface read(Map<?,?> raw,FeatureFacts facts) {
            int block=SurfaceAssets.state(raw.get("block"));
            if(FeatureFacts.property(block,"down","true")<0||FeatureFacts.property(block,"south","true")<0)
                throw new IllegalArgumentException("Growth block should be a multiface spreadeable block");
            if(raw.containsKey("search_range")&&bounded(raw,"search_range",64)<1)
                throw new IllegalArgumentException("search_range below feature codec range");
            return new Multiface(block,FeatureFacts.blockId(block),bool(raw,"can_place_on_floor"),
                    bool(raw,"can_place_on_ceiling"),bool(raw,"can_place_on_wall"),
                    raw.containsKey("chance_of_spreading")?probability(raw,"chance_of_spreading"):.5f,
                    Set.copyOf(facts.resolve("block",raw.get("can_be_placed_on"))),Set.copyOf(facts.resolve("block","#minecraft:fire")));
        }

        private static boolean bool(Map<?,?> raw,String name) {
            return raw.containsKey(name)&&SurfaceAssets.bool(raw.get(name));
        }

        boolean place(FeatureRegion world,WorldgenRandom random,Pos origin) {
            int here=world.state(origin);
            if(!PROPERTIES.air(here)&&!water(here)) return false;
            var directions=directions(-1);
            shuffle(directions,random);
            if(grow(world,random,origin,here,directions)) return true;
            for(int direction:directions) {
                int[] sides=directions(direction^1);
                shuffle(sides,random);
                var at=move(origin,direction);
                int old=world.state(at);
                // The original implementation retries the origin's immediate neighbor,
                // so additional searchRange visits cannot change a failed attempt.
                if((PROPERTIES.air(old)||water(old)||FeatureFacts.blockId(old)==kind)&&grow(world,random,at,old,sides)) return true;
            }
            return false;
        }

        private boolean grow(FeatureRegion world,WorldgenRandom random,Pos p,int old,int[] directions) {
            for(int d:directions) {
                int support=world.state(move(p,d));
                if(!supports.contains(FeatureFacts.block(support))) continue;
                int state=addFace(world,p,old,d);
                if(state<0) return false;
                world.set(p,state,3);
                world.mark(p);
                if(random.nextFloat()<chance) spread(world,random,p,state,d);
                return true;
            }
            return false;
        }

        private int addFace(FeatureRegion world,Pos p,int old,int direction) {
            int state=block;
            if(FeatureFacts.blockId(old)==kind) {
                state=old;
                if(hasFace(old,direction)) return -1;
            } else if(world.facts().fluid(old)==1&&world.facts().fluidSource(old)) {
                int wet=FeatureFacts.property(block,"waterlogged","true");
                if(wet>=0) state=wet;
            }
            int support=world.state(move(p,direction)),face=direction^1;
            if(!world.facts().sturdy(support,face)&&!world.facts().collisionFace(support,face)) return -1;
            return FeatureFacts.property(state,FeaturePredicates.direction(direction),"true");
        }

        private boolean hasFace(int state,int d) {
            return FeatureFacts.property(state,FeaturePredicates.direction(d),"true")==state;
        }

        private void spread(FeatureRegion world,WorldgenRandom random,Pos origin,int state,int from) {
            int[] dirs={0,1,2,3,4,5}; shuffle(dirs,random);
            for(int direction:dirs) {
                if((direction>>1)==(from>>1)||!hasFace(state,from)||hasFace(state,direction)) continue;
                var side=move(origin,direction);
                if(putSpread(world,origin,origin,direction)||putSpread(world,origin,side,from)
                        ||putSpread(world,origin,move(side,from),direction^1)) return;
            }
        }

        private boolean putSpread(FeatureRegion world,Pos source,Pos target,int face) {
            int existing=world.state(target);
            boolean canReplace=PROPERTIES.air(existing)||FeatureFacts.blockId(existing)==kind||
                    (water(existing)&&world.facts().fluidSource(existing));
            if(FeatureFacts.block(block).equals("minecraft:sculk_vein")) {
                if(!canReplace&&!world.facts().replaceable(existing)) return false;
                int fluid=world.facts().fluid(existing);
                if(fluid!=0&&(fluid!=1||!world.facts().fluidSource(existing))) return false;
                if(fire.contains(FeatureFacts.block(existing))) return false;
                String against=FeatureFacts.block(world.state(move(target,face)));
                if(against.equals("minecraft:sculk")||against.equals("minecraft:sculk_catalyst")||against.equals("minecraft:moving_piston"))
                    return false;
                int distance=Math.abs(source.x()-target.x())+Math.abs(source.y()-target.y())+Math.abs(source.z()-target.z());
                if(distance==2&&world.facts().sturdy(world.state(move(source,face^1)),face)) return false;
            } else if(!canReplace) return false;
            int next=addFace(world,target,existing,face);
            if(next<0) return false;
            world.mark(target);
            return world.set(target,next,2);
        }

        private int[] directions(int except) {
            int[] temp=new int[6]; int n=0;
            if(ceiling&&except!=1) temp[n++]=1;
            if(floor&&except!=0) temp[n++]=0;
            if(walls) for(int d:new int[]{2,5,3,4}) if(d!=except) temp[n++]=d;
            return java.util.Arrays.copyOf(temp,n);
        }
        private static Pos move(Pos p,int d) { return NetherDecoration.moved(p,NetherDecoration.SIDES[d]); }
        private static void shuffle(int[] directions,WorldgenRandom random) {
            for(int i=directions.length;i>1;i--) {
                int j=random.nextInt(i),saved=directions[j]; directions[j]=directions[i-1]; directions[i-1]=saved;
            }
        }
    }

    private static void markAbove(FeatureRegion world,Pos p) {
        for(int i=1;i<=2;i++) {
            var above=p.move(0,i,0);
            if(PROPERTIES.air(world.state(above))) return;
            world.mark(above);
        }
    }

    private static int index(int x,int y,int z) { return (x*16+z)*8+y; }
    private static boolean edge(boolean[] shape,int x,int y,int z) {
        return !shape[index(x,y,z)]&&((x<15&&shape[index(x+1,y,z)])||(x>0&&shape[index(x-1,y,z)])
                ||(z<15&&shape[index(x,y,z+1)])||(z>0&&shape[index(x,y,z-1)])
                ||(y<7&&shape[index(x,y+1,z)])||(y>0&&shape[index(x,y-1,z)]));
    }
    private static boolean water(int state) { return FeatureFacts.blockId(state)==WATER; }
    private static int bounded(Map<?,?> raw,String name,int max) {
        int value=SurfaceAssets.i(raw.get(name));
        if(value<0||value>max) throw new IllegalArgumentException(name+" exceeds feature codec range");
        return value;
    }
    private static float probability(Map<?,?> raw,String name) {
        float value=(float)SurfaceAssets.number(raw.get(name));
        if(!Float.isFinite(value)||value<0f||value>1f) throw new IllegalArgumentException(name+" is not a feature probability");
        return value;
    }
}
