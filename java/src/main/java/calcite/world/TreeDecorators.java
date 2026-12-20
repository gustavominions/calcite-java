package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Decorations placed after a tree's trunks and foliage. */
final class TreeDecorators {
    private record Direction(String name,int x,int y,int z) {
        Pos move(Pos p,int n){return p.move(x*n,y*n,z*n);}
    }
    private static final Direction N=new Direction("north",0,0,-1),E=new Direction("east",1,0,0),
            S=new Direction("south",0,0,1),W=new Direction("west",-1,0,0),
            U=new Direction("up",0,1,0),D=new Direction("down",0,-1,0);
    private static final List<Direction> H=List.of(N,E,S,W),ALL=List.of(D,U,N,S,W,E);
    private static final List<Direction> VINE=List.of(W,E,N,S);
    private static final int FLAGS=19;
    private TreeDecorators() {}

    static void validate(Map<?,?> definition,FeatureProviders providers) {
        String kind=kind(definition);
        if(!Set.of("minecraft:beehive","minecraft:leave_vine","minecraft:trunk_vine","minecraft:cocoa",
                "minecraft:alter_ground","minecraft:attached_to_leaves","minecraft:attached_to_logs",
                "minecraft:creaking_heart","minecraft:pale_moss","minecraft:shelf_mushroom",
                "minecraft:place_on_ground").contains(kind))
            throw new IllegalArgumentException("unknown tree decorator "+kind);
        if(kind.equals("minecraft:place_on_ground")) {
            groundNumber(definition,"tries",1,128);
            groundNumber(definition,"radius",0,2);
            groundNumber(definition,"height",0,1);
            providers.read(definition.get("block_state_provider"));
        } else if(kind.equals("minecraft:alter_ground")) {
            providers.read(definition.get("provider"));
        } else if(kind.equals("minecraft:pale_moss")) {
            chance(definition,"leaves_probability");
            chance(definition,"trunk_probability");
            chance(definition,"ground_probability");
        } else if(!kind.equals("minecraft:trunk_vine")) {
            chance(definition,"probability");
            if(kind.equals("minecraft:attached_to_leaves")||kind.equals("minecraft:attached_to_logs")) {
                providers.read(definition.get("block_provider"));
                directions(definition);
                if(kind.equals("minecraft:attached_to_leaves")) {
                    CarverProviders.intField(definition,"exclusion_radius_xz",0,16);
                    CarverProviders.intField(definition,"exclusion_radius_y",0,16);
                    CarverProviders.intField(definition,"required_empty_blocks",1,16);
                }
            }
        }
    }
    static float chance(Map<?,?> m,String key) {
        float n=(float)SurfaceAssets.number(m.get(key));
        if(!Float.isFinite(n)||n<0||n>1)throw new IllegalArgumentException("invalid tree decorator probability");
        return n;
    }
    private static String kind(Map<?,?> m){return ClimateRouter.qualified(SurfaceAssets.text(m.get("type")));}
    private static int groundNumber(Map<?,?> m,String key,int min,int fallback) {
        return m.containsKey(key)?CarverProviders.intField(m,key,min,Integer.MAX_VALUE):fallback;
    }
    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static boolean air(FeatureRegion w,Pos p){return ChunkProperties.vanilla26_4_1().air(w.state(p));}
    private static void set(FeatureRegion w,Set<Pos> decorations,Pos p,int s) {
        if(s>=0){decorations.add(p);w.set(p,s,FLAGS);}
    }
    private static <T> ArrayList<T> shuffled(Iterable<T> input,WorldgenRandom r) {
        var out=new ArrayList<T>();input.forEach(out::add);
        for(int i=out.size();i>1;i--)Collections.swap(out,i-1,r.nextInt(i));
        return out;
    }
    private static Direction opposite(Direction d) {
        if(d==N)return S;if(d==S)return N;if(d==E)return W;if(d==W)return E;return d==U?D:U;
    }
    private static List<Direction> directions(Map<?,?> m) {
        var result=new ArrayList<Direction>();
        for(var raw:ClimateRouter.list(m.get("directions"))) {
            String name=SurfaceAssets.text(raw);
            result.add(ALL.stream().filter(d->d.name.equals(name)).findFirst().orElseThrow());
        }
        if(result.isEmpty())throw new IllegalArgumentException("empty decorator directions");
        return result;
    }
    static void place(Map<?,?> m,FeatureProviders providers,FeatureFacts facts,FeatureRegion w,WorldgenRandom r,
                      List<Pos> logs,List<Pos> leaves,List<Pos> roots,Set<Pos> decorations,PlacedBlockFeature.Builder mossPatch) {
        switch(kind(m)) {
            case "minecraft:leave_vine" -> {
                float chance=chance(m,"probability");
                for(Pos p:leaves)for(Direction d:VINE)if(r.nextFloat()<chance) {
                    Pos q=d.move(p,1);
                    if(air(w,q))vine(w,decorations,q,opposite(d),true);
                }
            }
            case "minecraft:trunk_vine" -> {
                for(Pos p:logs)for(Direction d:VINE)if(r.nextInt(3)>0) {
                    Pos q=d.move(p,1);
                    if(air(w,q))vine(w,decorations,q,opposite(d),false);
                }
            }
            case "minecraft:cocoa" -> {
                if(r.nextFloat()>=chance(m,"probability")||logs.isEmpty())return;
                int y=logs.getFirst().y();
                for(Pos p:logs)if(p.y()-y<=2)for(Direction d:H)if(r.nextFloat()<=.25f) {
                    Pos q=opposite(d).move(p,1);
                    if(air(w,q)) {
                        int cocoa=FeatureFacts.property(state("cocoa"),"age",Integer.toString(r.nextInt(3)));
                        set(w,decorations,q,FeatureFacts.property(cocoa,"facing",d.name));
                    }
                }
            }
            case "minecraft:alter_ground" -> {
                var base=lowest(logs,roots);if(base.isEmpty())return;
                var provider=providers.read(m.get("provider"));int y=base.getFirst().y();
                for(Pos p:base)if(p.y()==y) {
                    for(int z=-1;z<=2;z+=3)for(int x=-1;x<=2;x+=3)
                        circle(w,r,decorations,provider,p.move(x,0,z));
                    for(int i=0;i<5;i++) {
                        int n=r.nextInt(64),x=n%8,z=n/8;
                        if(x==0||x==7||z==0||z==7)circle(w,r,decorations,provider,p.move(-3+x,0,-3+z));
                    }
                }
            }
            case "minecraft:attached_to_leaves","minecraft:attached_to_logs" -> {
                boolean toLeaves=kind(m).equals("minecraft:attached_to_leaves");
                var dirs=directions(m);var provider=providers.read(m.get("block_provider"));
                var blacklist=new HashSet<Pos>();float chance=chance(m,"probability");
                int xz=toLeaves?CarverProviders.intField(m,"exclusion_radius_xz",0,16):0;
                int y=toLeaves?CarverProviders.intField(m,"exclusion_radius_y",0,16):0;
                int empty=toLeaves?CarverProviders.intField(m,"required_empty_blocks",1,16):1;
                for(Pos p:shuffled(toLeaves?leaves:logs,r)) {
                    Direction d=dirs.get(r.nextInt(dirs.size()));Pos q=d.move(p,1);
                    if(toLeaves&&blacklist.contains(q))continue;
                    if(toLeaves?r.nextFloat()>=chance:r.nextFloat()>chance)continue;
                    boolean clear=true;
                    for(int i=1;i<=empty;i++)if(!air(w,d.move(p,i))){clear=false;break;}
                    if(!clear)continue;
                    if(toLeaves)for(int dz=-xz;dz<=xz;dz++)for(int dy=-y;dy<=y;dy++)for(int dx=-xz;dx<=xz;dx++)
                        blacklist.add(q.move(dx,dy,dz));
                    set(w,decorations,q,provider.state(w,r,q));
                }
            }
            case "minecraft:creaking_heart" -> {
                if(logs.isEmpty()||r.nextFloat()>=chance(m,"probability"))return;
                for(Pos p:shuffled(logs,r)) {
                    boolean surrounded=true;
                    for(Direction d:ALL)if(!facts.resolve("block","#minecraft:logs").contains(FeatureFacts.block(w.state(d.move(p,1))))) {
                        surrounded=false;break;
                    }
                    if(surrounded) {
                        int heart=FeatureFacts.property(state("creaking_heart"),"creaking_heart_state","dormant");
                        set(w,decorations,p,FeatureFacts.property(heart,"natural","true"));return;
                    }
                }
            }
            case "minecraft:pale_moss" -> {
                var shuffled=shuffled(logs,r);if(shuffled.isEmpty())return;
                Pos origin=shuffled.stream().min(Comparator.comparingInt(Pos::y)).orElseThrow();
                if(r.nextFloat()<chance(m,"ground_probability")&&mossPatch!=null)
                    mossPatch.place(w,r,origin.move(0,1,0));
                float trunk=chance(m,"trunk_probability"),leaf=chance(m,"leaves_probability");
                for(Pos p:logs)if(r.nextFloat()<trunk&&air(w,p.move(0,-1,0)))hangingMoss(w,r,decorations,p.move(0,-1,0));
                for(Pos p:leaves)if(r.nextFloat()<leaf&&air(w,p.move(0,-1,0)))hangingMoss(w,r,decorations,p.move(0,-1,0));
            }
            case "minecraft:shelf_mushroom" -> shelves(m,w,r,logs,decorations);
            case "minecraft:place_on_ground" -> ground(m,providers,w,r,lowest(logs,roots),decorations);
            default -> throw new IllegalArgumentException("unexpected tree decorator");
        }
    }
    private static List<Pos> lowest(List<Pos> logs,List<Pos> roots) {
        if(roots.isEmpty())return logs;
        if(logs.isEmpty()||roots.getFirst().y()!=logs.getFirst().y())return roots;
        var both=new ArrayList<>(logs);both.addAll(roots);return both;
    }
    private static void vine(FeatureRegion w,Set<Pos> dec,Pos p,Direction face,boolean hanging) {
        int s=FeatureFacts.property(state("vine"),face.name,"true");
        set(w,dec,p,s);
        if(hanging)for(int i=1;i<=4&&air(w,p.move(0,-i,0));i++)set(w,dec,p.move(0,-i,0),s);
    }
    private static void circle(FeatureRegion w,WorldgenRandom r,Set<Pos> dec,FeatureProviders.Provider provider,Pos p) {
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)if(Math.abs(x)!=2||Math.abs(z)!=2) {
            for(int dy=2;dy>=-3;dy--) {
                Pos q=p.move(x,dy,z);int value=provider.get(w,r,q);
                if(value>=0){set(w,dec,q,value);break;}
                if(dy<0&&!air(w,q))break;
            }
        }
    }
    private static void hangingMoss(FeatureRegion w,WorldgenRandom r,Set<Pos> dec,Pos p) {
        int moss=state("pale_hanging_moss");
        while(air(w,p.move(0,-1,0))&&r.nextFloat()>=.5f) {
            set(w,dec,p,FeatureFacts.property(moss,"tip","false"));p=p.move(0,-1,0);
        }
        set(w,dec,p,FeatureFacts.property(moss,"tip","true"));
    }
    private static boolean shelfFree(FeatureRegion w,Pos p) {
        if(!w.facts().replaceable(w.state(p)))return false;
        for(Direction d:H)if(FeatureFacts.block(w.state(d.move(p,1))).equals("minecraft:water"))return false;
        return !FeatureFacts.block(w.state(p)).equals("minecraft:water");
    }
    private static boolean shelfBeside(FeatureRegion w,Pos p) {
        for(Direction d:H)if(FeatureFacts.block(w.state(d.move(p,1))).equals("minecraft:shelf_mushroom"))return true;
        return false;
    }
    private static void shelf(FeatureRegion w,WorldgenRandom r,Set<Pos> dec,Pos p,Direction d) {
        int s=FeatureFacts.property(state("shelf_mushroom"),"age",Integer.toString(r.nextInt(2)));
        set(w,dec,p,FeatureFacts.property(s,"facing",d.name));
    }
    private static void shelves(Map<?,?> m,FeatureRegion w,WorldgenRandom r,List<Pos> logs,Set<Pos> dec) {
        if(r.nextFloat()>=chance(m,"probability")||logs.isEmpty())return;
        Pos first=logs.getFirst(),last=logs.getLast();
        if(first.y()==last.y()) {
            List<Direction> across=first.x()!=last.x()?List.of(N,S):List.of(E,W);
            for(Pos p:logs)for(Direction d:across)if(r.nextFloat()<=.25f) {
                Pos q=d.move(p,1);
                if(shelfFree(w,q)&&!shelfBeside(w,q)&&!shelfBeside(w,p))shelf(w,r,dec,q,d);
            }
        } else {
            int index=r.nextInt(4);Direction a=H.get(index),b=H.get((index+1)%4);
            for(Pos p:logs)if(p.y()-first.y()>=1&&p.y()-first.y()<=4)for(Direction d:List.of(a,b))
                if(r.nextFloat()<=.25f) {
                    Pos q=d.move(p,1);
                    if(shelfFree(w,q)&&!FeatureFacts.block(w.state(q.move(0,-1,0))).equals("minecraft:shelf_mushroom")) {
                        shelf(w,r,dec,q,d);break;
                    }
                }
        }
    }
    private static void ground(Map<?,?> m,FeatureProviders providers,FeatureRegion w,WorldgenRandom r,List<Pos> logs,Set<Pos> dec) {
        if(logs.isEmpty())return;
        int y=logs.getFirst().y(),minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE;
        for(Pos p:logs)if(p.y()==y){minX=Math.min(minX,p.x());maxX=Math.max(maxX,p.x());minZ=Math.min(minZ,p.z());maxZ=Math.max(maxZ,p.z());}
        int tries=groundNumber(m,"tries",1,128),radius=groundNumber(m,"radius",0,2),height=groundNumber(m,"height",0,1);
        w.checkPlacementArea(tries,1);
        var xRange=groundRange(minX,maxX,radius);var yRange=groundRange(y,y,height);var zRange=groundRange(minZ,maxZ,radius);
        var provider=providers.read(m.get("block_state_provider"));
        for(int i=0;i<tries;i++) {
            w.placementStep();
            int x=xRange.draw(r),py=yRange.draw(r),z=zRange.draw(r);
            Pos p=new Pos(x,py,z),above=p.move(0,1,0);
            if((air(w,above)||FeatureFacts.block(w.state(above)).equals("minecraft:vine"))&&w.facts().solidRender(w.state(p))
                    &&w.height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x,z)<=py+1)
                set(w,dec,above,provider.state(w,r,above));
        }
    }
    private record Range(int start,int end) {
        int draw(WorldgenRandom r) { return r.nextIntBetween(start,end); }
    }
    private static Range groundRange(int first,int last,int padding) {
        long min=(long)first-padding,max=(long)last+padding;
        if(min<Integer.MIN_VALUE||max>=Integer.MAX_VALUE||max-min+1>Integer.MAX_VALUE)
            throw new IllegalArgumentException("ground decorator range exceeds world bounds");
        return new Range((int)min,(int)max);
    }

}
